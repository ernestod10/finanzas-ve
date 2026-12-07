package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.repo.AccountRepository

/**
 * Pago de una cuota BNPL con devengo: es una transferencia desde una cuenta
 * líquida hacia la línea Cashea (categoría TRANSFER, no gasto), que baja la
 * deuda y marca la cuota PAID. Todo en una transacción de base de datos.
 */
class PayInstallment(
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val transferPairDao: TransferPairDao,
    private val installmentDao: InstallmentDao,
    private val personalLoanDao: PersonalLoanDao,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
    private val widgetUpdater: WidgetUpdater = NoOpWidgetUpdater,
) {

    /**
     * [amountMinor] está en la moneda de la cuenta de origen. El equivalente en
     * la moneda de la línea se calcula con la tasa de [occurredAt].
     *
     * Si el equivalente no coincide con la cuota, [allowMismatch] decide si se
     * registra igual (la pantalla lo confirma antes).
     */
    suspend fun execute(
        installmentId: Long,
        fromAccountId: Long,
        amountMinor: Long,
        occurredAt: Long,
        allowMismatch: Boolean = false,
    ) {
        require(amountMinor > 0L) { "El monto debe ser mayor que cero." }
        val installment = requireNotNull(installmentDao.getById(installmentId)) {
            "La cuota no existe."
        }
        require(InstallmentStatus.fromKey(installment.status) == InstallmentStatus.PENDING) {
            "La cuota ya está pagada."
        }
        val from = requireNotNull(accountRepository.getById(fromAccountId)) {
            "La cuenta de origen no existe."
        }
        require(!AccountKind.fromKey(from.kind).isDebt) {
            "Solo se puede pagar desde una cuenta líquida."
        }
        val bnpl = requireNotNull(accountRepository.getById(installment.accountId)) {
            "La línea de cuotas no existe."
        }
        val bnplAmount = if (from.currency.equals(installment.currency, ignoreCase = true)) {
            amountMinor
        } else {
            requireNotNull(
                converter.convertMinor(amountMinor, from.currency, installment.currency, occurredAt)
            ) { "No hay tasa para convertir ${from.currency} a ${installment.currency}." }
        }
        require(
            allowMismatch || InstallmentPaymentMatcher.amountMatches(
                bnplAmount,
                installment.amountMinor,
                installment.currency,
            )
        ) {
            "El monto no coincide con la cuota."
        }

        inRoomTransaction {
            val description = "Pago cuota · " + bnpl.name
            val outTxId = insertTransaction(
                accountId = from.id,
                occurredAt = occurredAt,
                amountMinor = -amountMinor,
                currencyCode = from.currency,
                description = description,
            )
            val inTxId = insertTransaction(
                accountId = bnpl.id,
                occurredAt = occurredAt,
                amountMinor = bnplAmount,
                currencyCode = installment.currency,
                description = description,
            )
            val pairId = transferPairDao.insert(
                TransferPairEntity(
                    outTransactionId = outTxId,
                    inTransactionId = inTxId,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            transactionDao.setTransferPair(outTxId, pairId)
            transactionDao.setTransferPair(inTxId, pairId)
            accountRepository.applyTransactionDelta(from.id, -amountMinor, from.currency)
            accountRepository.applyTransactionDelta(bnpl.id, bnplAmount, installment.currency)
            installmentDao.updatePayment(
                id = installment.id,
                status = InstallmentStatus.PAID.key,
                paymentTxId = inTxId,
                paymentKind = InstallmentPaymentKind.REGISTERED.key,
                linkedPrevCategory = null,
            )
        }
        notifyWidgets()
    }

    /**
     * Vincula la cuota a un pago que ya existe en una cuenta líquida. El
     * movimiento bancario no cambia de monto ni de saldo: solo pasa a TRANSFER
     * y se crea la pata de entrada en la línea BNPL para bajar su deuda.
     */
    suspend fun linkExisting(
        installmentId: Long,
        transactionId: Long,
        allowMismatch: Boolean = false,
    ): Long {
        val installment = requireNotNull(installmentDao.getById(installmentId)) {
            "La cuota no existe."
        }
        require(InstallmentStatus.fromKey(installment.status) == InstallmentStatus.PENDING) {
            "La cuota ya está pagada."
        }
        val transaction = requireNotNull(transactionDao.getById(transactionId)) {
            "El movimiento no existe."
        }
        require(transaction.amountMinor < 0L) { "El movimiento debe ser un pago." }
        require(transaction.transferPairId == null) {
            "El movimiento ya es parte de una transferencia."
        }
        val category = TransactionCategory.fromKey(transaction.category)
        require(category != TransactionCategory.TRANSFER && category != TransactionCategory.LOAN) {
            if (category == TransactionCategory.LOAN) {
                "El movimiento es parte de un préstamo."
            } else {
                "El movimiento ya es una transferencia."
            }
        }
        require(personalLoanDao.getLoanByTxId(transactionId) == null &&
            personalLoanDao.getPaymentByTxId(transactionId) == null
        ) {
            "El movimiento es parte de un préstamo."
        }
        require(!isPaymentOfAnotherInstallment(transactionId)) {
            "El movimiento ya está vinculado a otra cuota."
        }
        val from = requireNotNull(accountRepository.getById(transaction.accountId)) {
            "La cuenta del movimiento no existe."
        }
        require(!AccountKind.fromKey(from.kind).isDebt) {
            "El pago debe venir de una cuenta líquida."
        }
        val bnpl = requireNotNull(accountRepository.getById(installment.accountId)) {
            "La línea de cuotas no existe."
        }
        val bnplAmount = if (transaction.currency.equals(installment.currency, ignoreCase = true)) {
            -transaction.amountMinor
        } else {
            requireNotNull(
                converter.convertMinor(
                    -transaction.amountMinor,
                    transaction.currency,
                    installment.currency,
                    transaction.occurredAt,
                )
            ) { "No hay tasa para convertir ${transaction.currency} a ${installment.currency}." }
        }
        require(
            allowMismatch || InstallmentPaymentMatcher.amountMatches(
                bnplAmount,
                installment.amountMinor,
                installment.currency,
            )
        ) {
            "El monto no coincide con la cuota."
        }

        val linkedTxId = inRoomTransaction {
            val previousCategory = transaction.category
            transactionDao.updateCategory(transaction.id, TransactionCategory.TRANSFER.key)
            val description = "Pago cuota · " + bnpl.name
            val inTxId = insertTransaction(
                accountId = bnpl.id,
                occurredAt = transaction.occurredAt,
                amountMinor = bnplAmount,
                currencyCode = installment.currency,
                description = description,
            )
            val pairId = transferPairDao.insert(
                TransferPairEntity(
                    outTransactionId = transaction.id,
                    inTransactionId = inTxId,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            transactionDao.setTransferPair(transaction.id, pairId)
            transactionDao.setTransferPair(inTxId, pairId)
            accountRepository.applyTransactionDelta(bnpl.id, bnplAmount, installment.currency)
            installmentDao.updatePayment(
                id = installment.id,
                status = InstallmentStatus.PAID.key,
                paymentTxId = inTxId,
                paymentKind = InstallmentPaymentKind.LINKED.key,
                linkedPrevCategory = previousCategory,
            )
            inTxId
        }
        notifyWidgets()
        return linkedTxId
    }

    /**
     * Revierte lo que se guardó en la cuota: no depende de datos en memoria, así
     * que funciona igual desde la snackbar, "Desmarcar" o tras reiniciar.
     */
    suspend fun undoByInstallment(installmentId: Long): Boolean {
        val installment = installmentDao.getById(installmentId) ?: return false
        if (InstallmentStatus.fromKey(installment.status) != InstallmentStatus.PAID) return false
        val undone = inRoomTransaction {
            when (InstallmentPaymentKind.fromKey(installment.paymentKind)) {
                InstallmentPaymentKind.LINKED -> undoLinked(installment)
                InstallmentPaymentKind.REGISTERED -> undoRegistered(installment)
                InstallmentPaymentKind.MARKED -> Unit
                InstallmentPaymentKind.CAPTURED -> Unit
                null -> if (installment.paymentTxId != null) undoRegistered(installment)
            }
            installmentDao.clearPayment(installment.id)
            true
        }
        notifyWidgets()
        return undone
    }

    private suspend fun undoLinked(installment: InstallmentEntity) {
        val inTx = installment.paymentTxId?.let { transactionDao.getById(it) }
        if (inTx != null) {
            val pair = inTx.transferPairId?.let { transferPairDao.getById(it) }
            if (pair != null) {
                val bankId = if (pair.inTransactionId == inTx.id) {
                    pair.outTransactionId
                } else {
                    pair.inTransactionId
                }
                transactionDao.setTransferPair(bankId, null)
                installment.linkedPrevCategory?.let { transactionDao.updateCategory(bankId, it) }
                transferPairDao.delete(pair.id)
            }
            deleteLeg(inTx.id)
        }
    }

    private suspend fun undoRegistered(installment: InstallmentEntity) {
        val inTx = installment.paymentTxId?.let { transactionDao.getById(it) }
        if (inTx != null) {
            val pair = inTx.transferPairId?.let { transferPairDao.getById(it) }
            if (pair != null) {
                val otherId = if (pair.inTransactionId == inTx.id) {
                    pair.outTransactionId
                } else {
                    pair.inTransactionId
                }
                deleteLeg(otherId)
                transferPairDao.delete(pair.id)
            }
            deleteLeg(inTx.id)
        }
    }

    private suspend fun deleteLeg(transactionId: Long) {
        val tx = transactionDao.getById(transactionId) ?: return
        if (tx.source == SourceType.MANUAL.key) {
            accountRepository.applyTransactionDelta(tx.accountId, -tx.amountMinor, tx.currency)
        }
        transactionDao.deleteById(tx.id)
    }

    /** Marca la cuota sin registrar movimiento (el banco ya lo trajo). */
    suspend fun markPaid(installmentId: Long): Boolean {
        val installment = installmentDao.getById(installmentId) ?: return false
        if (InstallmentStatus.fromKey(installment.status) != InstallmentStatus.PENDING) return false
        installmentDao.updatePayment(
            id = installmentId,
            status = InstallmentStatus.PAID.key,
            paymentTxId = null,
            paymentKind = InstallmentPaymentKind.MARKED.key,
            linkedPrevCategory = null,
        )
        notifyWidgets()
        return true
    }

    private suspend fun notifyWidgets() {
        runCatching { widgetUpdater.refresh() }
    }

    /**
     * Un movimiento bancario ya está tomado si alguna cuota tiene una pata de
     * pago en el mismo par de transferencia.
     */
    private suspend fun isPaymentOfAnotherInstallment(transactionId: Long): Boolean =
        installmentDao.getAllForExport().any { installment ->
            val inTxId = installment.paymentTxId ?: return@any false
            val pairId = transactionDao.getById(inTxId)?.transferPairId ?: return@any false
            val pair = transferPairDao.getById(pairId) ?: return@any false
            pair.outTransactionId == transactionId || pair.inTransactionId == transactionId
        }

    private suspend fun insertTransaction(
        accountId: Long,
        occurredAt: Long,
        amountMinor: Long,
        currencyCode: String,
        description: String,
    ): Long = transactionDao.insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currencyCode,
            description = description,
            rawDescription = description,
            category = TransactionCategory.TRANSFER.key,
            status = TxStatus.CONFIRMED.key,
            source = SourceType.MANUAL.key,
            usdEquivalentMinor = converter.usdMinor(amountMinor, currencyCode, occurredAt),
        )
    )

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}
