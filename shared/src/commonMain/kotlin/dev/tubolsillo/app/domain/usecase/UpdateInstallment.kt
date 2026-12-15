package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlin.math.abs

/**
 * Edita el monto (y opcionalmente el vencimiento) de una cuota, pendiente o
 * pagada, de forma coordinada con la compra, el pago y el saldo de la línea.
 */
class UpdateInstallment(
    private val accountRepository: AccountRepository,
    private val installmentDao: InstallmentDao,
    private val transactionDao: TransactionDao,
    private val transferPairDao: TransferPairDao,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
    private val usdEquivalence: UsdEquivalence,
) {

    suspend fun execute(
        installmentId: Long,
        amountMinor: Long,
        dueAt: Long? = null,
    ): InstallmentEntity {
        return inRoomTransaction {
            require(amountMinor > 0L) { "El monto debe ser mayor que cero." }
            val installment = requireNotNull(installmentDao.getById(installmentId)) {
                "La cuota no existe."
            }
            val newDueAt = dueAt ?: installment.dueAt
            when (InstallmentStatus.fromKey(installment.status)) {
                InstallmentStatus.PENDING -> updatePending(installment, amountMinor, newDueAt)
                InstallmentStatus.PAID -> updatePaid(installment, amountMinor, newDueAt)
                else -> throw IllegalArgumentException("No se puede editar esta cuota.")
            }
            requireNotNull(installmentDao.getById(installment.id))
        }
    }

    private suspend fun updatePending(
        installment: InstallmentEntity,
        newAmount: Long,
        newDueAt: Long,
    ) {
        val delta = newAmount - installment.amountMinor
        installmentDao.updateAmountAndDue(installment.id, newAmount, newDueAt)
        if (delta != 0L) {
            accountRepository.applyTransactionDelta(
                accountId = installment.accountId,
                deltaMinor = -delta,
                currencyCode = installment.currency,
            )
            installment.txId?.let { txId ->
                val purchase = transactionDao.getById(txId) ?: return@let
                if (purchase.currency.equals(installment.currency, ignoreCase = true)) {
                    val newPurchaseAmount = purchase.amountMinor - delta
                    transactionDao.update(
                        purchase.copy(
                            amountMinor = newPurchaseAmount,
                            usdEquivalentMinor = usdFor(newPurchaseAmount, purchase),
                            updatedAt = nowMillis(),
                        )
                    )
                }
            }
        }
    }

    private suspend fun updatePaid(
        installment: InstallmentEntity,
        newAmount: Long,
        newDueAt: Long,
    ) {
        val kind = InstallmentPaymentKind.fromKey(installment.paymentKind)
        if (kind == InstallmentPaymentKind.CAPTURED) {
            throw IllegalArgumentException(
                "Este pago lo avisó el banco y no se puede editar desde aquí."
            )
        }
        if (kind == InstallmentPaymentKind.MARKED ||
            (kind == null && installment.paymentTxId == null)
        ) {
            installmentDao.updateAmountAndDue(installment.id, newAmount, newDueAt)
            return
        }
        val paymentTxId = requireNotNull(installment.paymentTxId) {
            "La cuota no tiene un movimiento de pago."
        }
        val inTx = requireNotNull(transactionDao.getById(paymentTxId)) {
            "El movimiento del pago no existe."
        }
        val pair = requireNotNull(inTx.transferPairId?.let { transferPairDao.getById(it) }) {
            "El pago no tiene su transferencia."
        }
        val outTxId = if (pair.inTransactionId == inTx.id) {
            pair.outTransactionId
        } else {
            pair.inTransactionId
        }
        val outTx = requireNotNull(transactionDao.getById(outTxId)) {
            "La otra pata del pago no existe."
        }
        val oldIn = inTx.amountMinor
        val oldOut = outTx.amountMinor
        val newOutAbs = if (outTx.currency.equals(installment.currency, ignoreCase = true)) {
            newAmount
        } else {
            requireNotNull(
                converter.convertMinor(
                    newAmount,
                    installment.currency,
                    outTx.currency,
                    outTx.occurredAt,
                )
            ) { "No hay tasa para convertir ${installment.currency} a ${outTx.currency}." }
        }
        val newOut = -abs(newOutAbs)
        transactionDao.update(
            inTx.copy(
                amountMinor = newAmount,
                usdEquivalentMinor = usdFor(newAmount, inTx),
                updatedAt = nowMillis(),
            )
        )
        transactionDao.update(
            outTx.copy(
                amountMinor = newOut,
                usdEquivalentMinor = usdFor(newOut, outTx),
                updatedAt = nowMillis(),
            )
        )
        accountRepository.applyTransactionDelta(
            accountId = installment.accountId,
            deltaMinor = newAmount - oldIn,
            currencyCode = installment.currency,
        )
        if (outTx.source == SourceType.MANUAL.key) {
            accountRepository.applyTransactionDelta(
                accountId = outTx.accountId,
                deltaMinor = newOut - oldOut,
                currencyCode = outTx.currency,
            )
        }
        installmentDao.updateAmountAndDue(installment.id, newAmount, newDueAt)
    }

    private suspend fun usdFor(amountMinor: Long, tx: TransactionEntity): Long? =
        runCatching { usdEquivalence.usdMinor(amountMinor, tx.currency, tx.occurredAt) }
            .getOrNull() ?: tx.usdEquivalentMinor

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}
