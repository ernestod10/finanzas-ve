package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.SplitDao
import dev.tubolsillo.app.core.db.dao.TagDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.DeletedTransaction

/**
 * Anula una compra BNPL completa: compra, inicial, pagos de cuotas y las cuotas.
 *
 * La inicial se identifica por la marca `cashea-inicial:<compraId>` que deja
 * [CreateCasheaPurchase] en `rawDescription` (sin agregar columnas). Para
 * compras viejas se cae a buscar la transferencia de la inicial por fecha y
 * descripción.
 */
class CancelCasheaPurchase(
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val transferPairDao: TransferPairDao,
    private val installmentDao: InstallmentDao,
    private val tagDao: TagDao,
    private val splitDao: SplitDao,
    private val database: TubolsilloDatabase,
) {

    suspend fun isPurchase(transactionId: Long): Boolean =
        installmentDao.getByTxId(transactionId).isNotEmpty()

    /** Revierte todo y devuelve el snapshot que usa el "Deshacer". */
    suspend fun cancel(purchaseId: Long): DeletedTransaction? {
        val row = transactionDao.getWithTagsById(purchaseId) ?: return null
        val purchase = row.transaction
        val installments = installmentDao.getByTxId(purchaseId)
        if (installments.isEmpty()) return null

        val all = transactionDao.getAllForExport()
        val initialTransactions = initialTransactions(purchase, all)
        val initialPairs = initialTransactions
            .mapNotNull { it.transferPairId }
            .distinct()
            .mapNotNull { transferPairDao.getById(it) }
        val paymentLegs = mutableListOf<TransactionEntity>()
        val paymentPairs = mutableListOf<TransferPairEntity>()
        installments.forEach { installment ->
            // Un pago capturado no lo generó la app: se conserva tal cual.
            if (InstallmentPaymentKind.fromKey(installment.paymentKind) ==
                InstallmentPaymentKind.CAPTURED
            ) {
                return@forEach
            }
            val inTx = installment.paymentTxId?.let { transactionDao.getById(it) } ?: return@forEach
            paymentLegs += inTx
            inTx.transferPairId?.let { transferPairDao.getById(it) }?.let { pair ->
                paymentPairs += pair
                if (InstallmentPaymentKind.fromKey(installment.paymentKind) ==
                    InstallmentPaymentKind.REGISTERED
                ) {
                    val otherId = if (pair.inTransactionId == inTx.id) {
                        pair.outTransactionId
                    } else {
                        pair.inTransactionId
                    }
                    transactionDao.getById(otherId)?.let { paymentLegs += it }
                }
            }
        }

        val snapshot = DeletedTransaction(
            transaction = purchase,
            tags = row.tags,
            splits = row.splits,
            installments = installments,
            relatedTransactions = (initialTransactions + paymentLegs)
                .distinctBy { it.id }
                .filter { it.id != purchaseId },
            relatedPairs = (initialPairs + paymentPairs).distinctBy { it.id },
        )

        inRoomTransaction {
            installments.forEach { installment ->
                undoPayment(installment)
            }
            initialTransactions.forEach { removeTransaction(it.id) }
            initialPairs.forEach { transferPairDao.delete(it.id) }
            removeTransaction(purchaseId)
            installments.forEach { installment ->
                installmentDao.updateStatus(installment.id, InstallmentStatus.SKIPPED.key)
            }
        }
        return snapshot
    }

    private suspend fun undoPayment(installment: InstallmentEntity) {
        val kind = InstallmentPaymentKind.fromKey(installment.paymentKind)
        // Un pago capturado es un movimiento real del banco: no se borra.
        if (kind == InstallmentPaymentKind.CAPTURED) return
        val inTxId = installment.paymentTxId ?: return
        val inTx = transactionDao.getById(inTxId) ?: return
        val pair = inTx.transferPairId?.let { transferPairDao.getById(it) }
        if (pair != null) {
            val otherId = if (pair.inTransactionId == inTx.id) {
                pair.outTransactionId
            } else {
                pair.inTransactionId
            }
            if (kind == InstallmentPaymentKind.LINKED) {
                transactionDao.setTransferPair(otherId, null)
                installment.linkedPrevCategory?.let {
                    transactionDao.updateCategory(otherId, it)
                }
            } else {
                removeTransaction(otherId)
            }
            transferPairDao.delete(pair.id)
        }
        removeTransaction(inTx.id)
    }

    private suspend fun initialTransactions(
        purchase: TransactionEntity,
        all: List<TransactionEntity>,
    ): List<TransactionEntity> {
        val marker = CreateCasheaPurchase.INITIAL_MARKER_PREFIX + purchase.id
        val marked = all.filter { it.rawDescription == marker }
        if (marked.isNotEmpty()) return marked
        val description = "Inicial · " + purchase.description
        return all.filter {
            it.id != purchase.id &&
                it.occurredAt == purchase.occurredAt &&
                it.category == TransactionCategory.TRANSFER.key &&
                it.description == description
        }
    }

    private suspend fun removeTransaction(transactionId: Long) {
        val tx = transactionDao.getById(transactionId) ?: return
        splitDao.deleteForTx(tx.id)
        tagDao.unlinkAll(tx.id)
        if (tx.source == SourceType.MANUAL.key) {
            accountRepository.applyTransactionDelta(tx.accountId, -tx.amountMinor, tx.currency)
        }
        transactionDao.deleteById(tx.id)
    }

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}
