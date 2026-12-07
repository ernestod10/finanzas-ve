package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.InstallmentStatus
import kotlin.math.abs

/**
 * Un pago de Cashea capturado por notificación ya es la pata de entrada en la
 * línea BNPL: no hay que crear otra. Si coincide con una cuota pendiente, se
 * marca PAID y se guarda el vínculo con esa transacción.
 */
class LinkCapturedCasheaPayment(
    private val installmentDao: InstallmentDao,
    private val transactionDao: TransactionDao,
) {

    suspend fun link(transactionId: Long): Boolean {
        val transaction = transactionDao.getById(transactionId) ?: return false
        if (transaction.amountMinor <= 0L) return false

        val installment = installmentDao.getAllForExport()
            .asSequence()
            .filter {
                it.accountId == transaction.accountId &&
                    InstallmentStatus.fromKey(it.status) == InstallmentStatus.PENDING &&
                    InstallmentPaymentMatcher.amountMatches(
                        transaction.amountMinor,
                        it.amountMinor,
                        it.currency,
                    )
            }
            .minByOrNull { abs(it.dueAt - transaction.occurredAt) }
            ?: return false

        installmentDao.updatePayment(
            id = installment.id,
            status = InstallmentStatus.PAID.key,
            paymentTxId = transaction.id,
            paymentKind = InstallmentPaymentKind.CAPTURED.key,
            linkedPrevCategory = null,
        )
        return true
    }
}
