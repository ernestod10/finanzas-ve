package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import kotlin.math.abs

/** Movimiento bancario que podría ser el pago de una cuota pendiente. */
data class SuggestedPayment(
    val transactionId: Long,
    val accountName: String,
    val occurredAt: Long,
    val amountMinor: Long,
    val currency: String,
    val amountInInstallmentCurrencyMinor: Long,
)

/** Una cuota concreta de una compra a cuotas, ya lista para la pantalla. */
data class InstallmentLine(
    val id: Long,
    val dueAt: Long,
    val amountMinor: Long,
    val currency: String,
    val isPaid: Boolean,
    val purchaseTxId: Long? = null,
    val purchaseAt: Long? = null,
    val description: String = "Compra a cuotas",
    /** Días de atraso si está pendiente y ya venció; null si no. */
    val overdueDays: Int? = null,
    /** Posición de la cuota dentro de su compra (1 de N). */
    val numberInGroup: Int = 0,
    val groupSize: Int = 0,
    /** LINKED, REGISTERED o MARKED cuando la cuota está pagada. */
    val paymentKind: String? = null,
    val paymentTxId: Long? = null,
    val paymentAccountName: String? = null,
    val paymentAt: Long? = null,
    val suggestedPayment: SuggestedPayment? = null,
    /** Total de la compra; incluye la inicial si la hubo. */
    val purchaseTotalMinor: Long? = null,
) {
    val groupKey: String get() = purchaseTxId?.toString() ?: "sin-compra"
    val isOverdue: Boolean get() = overdueDays != null
    val isMarkedOnly: Boolean get() = paymentKind == InstallmentPaymentKind.MARKED.key
    val isCaptured: Boolean get() = paymentKind == InstallmentPaymentKind.CAPTURED.key
}

/**
 * Una deuda vista desde la pantalla de Créditos: tarjeta, Cashea o cualquier
 * producto con saldo deudor y una fecha en la que hay que pagar.
 */
data class CreditItem(
    val accountId: Long,
    val institutionKey: String,
    val name: String,
    val kind: AccountKind,
    val currency: String,
    /** Deuda total, siempre positiva. */
    val debtMinor: Long,
    val limitMinor: Long? = null,
    /** Crédito disponible (lo publica el banco o se deduce del límite). */
    val availableMinor: Long? = null,
    val minPaymentMinor: Long? = null,
    /** Vencimiento de la tarjeta o fecha de la próxima cuota. */
    val dueAt: Long? = null,
    /** Cuotas pendientes y pagadas (Cashea y compras a cuotas). */
    val pendingInstallments: Int = 0,
    val paidInstallments: Int = 0,
    val nextInstallmentMinor: Long? = null,
    /** true cuando el banco no publica la deuda ni se puede deducir del límite. */
    val debtUnknown: Boolean = false,
    /** Saldo a favor cuando la cuenta de deuda quedó en positivo. */
    val advanceMinor: Long? = null,
    /** Suma de las cuotas pendientes: desglose de la deuda de la línea. */
    val pendingInstallmentsMinor: Long = 0,
    val installmentLines: List<InstallmentLine> = emptyList(),
    /** Días de atraso de la próxima cuota pendiente, si ya venció. */
    val overdueDays: Int? = null,
) {
    val isCard: Boolean get() = kind == AccountKind.CREDIT_CARD
    val isBnpl: Boolean get() = kind == AccountKind.BNPL
    val isOverdue: Boolean get() = overdueDays != null

    /** Deuda de la línea que no corresponde a ninguna cuota asignada. */
    val unassignedMinor: Long?
        get() = if (isBnpl && debtMinor > pendingInstallmentsMinor) {
            debtMinor - pendingInstallmentsMinor
        } else {
            null
        }

    /** Lo que hay que pagar en la próxima fecha. */
    val dueAmountMinor: Long? get() = nextInstallmentMinor ?: minPaymentMinor

    val usedPct: Float?
        get() = limitMinor?.takeIf { it > 0 }?.let { (debtMinor.toFloat() / it).coerceIn(0f, 1f) }
}

/** Lo que muestra la pantalla de Créditos. */
data class CreditsOverview(
    val items: List<CreditItem> = emptyList(),
) {
    val isEmpty: Boolean get() = items.isEmpty()

    val cards: List<CreditItem> get() = items.filter { it.kind == AccountKind.CREDIT_CARD }

    /** Cashea y cualquier otro BNPL o compra a cuotas. */
    val installments: List<CreditItem>
        get() = items.filter { it.kind == AccountKind.BNPL || it.pendingInstallments > 0 }

    val otherDebts: List<CreditItem>
        get() = items.filter { it.kind != AccountKind.CREDIT_CARD && it !in installments }

    /** Deuda agrupada por moneda: no se mezclan bolívares con dólares. */
    val debtByCurrency: Map<String, Long>
        get() = items.groupBy { it.currency }
            .mapValues { (_, list) -> list.sumOf { it.debtMinor } }

    /** El pago más cercano de todas las deudas. */
    val nextPayment: CreditItem?
        get() = items.filter { it.dueAt != null }.minByOrNull { it.dueAt!! }
}

/**
 * Arma la vista de créditos a partir de las cuentas de deuda y sus cuotas.
 *
 * La deuda de una línea es el saldo deudor de la cuenta (|lastBalance|), que
 * mantienen las compras y los pagos. Las cuotas pendientes son el desglose de
 * esa deuda; si el saldo trae más deuda que cuotas, la diferencia se muestra
 * como "sin cuotas asignadas".
 */
object CreditsBuilder {

    fun build(
        accounts: List<AccountEntity>,
        installmentsByAccount: Map<Long, List<InstallmentEntity>>,
        transactionsById: Map<Long, TransactionEntity> = emptyMap(),
        todayMs: Long = nowMillis(),
        suggestionsByInstallment: Map<Long, SuggestedPayment> = emptyMap(),
    ): CreditsOverview {
        val accountsById = accounts.associateBy { it.id }
        val transactionsByPairId = transactionsById.values
            .filter { it.transferPairId != null }
            .groupBy { it.transferPairId!! }
        val items = accounts
            .filter { AccountKind.fromKey(it.kind).isDebt && it.isActive }
            .mapNotNull { account ->
                itemOf(
                    account = account,
                    installments = installmentsByAccount[account.id].orEmpty(),
                    transactionsById = transactionsById,
                    transactionsByPairId = transactionsByPairId,
                    accountsById = accountsById,
                    suggestionsByInstallment = suggestionsByInstallment,
                    todayMs = todayMs,
                )
            }
            .sortedWith(compareBy({ it.dueAt == null }, { it.dueAt ?: Long.MAX_VALUE }))
        return CreditsOverview(items)
    }

    private fun itemOf(
        account: AccountEntity,
        installments: List<InstallmentEntity>,
        transactionsById: Map<Long, TransactionEntity>,
        transactionsByPairId: Map<Long, List<TransactionEntity>>,
        accountsById: Map<Long, AccountEntity>,
        suggestionsByInstallment: Map<Long, SuggestedPayment>,
        todayMs: Long,
    ): CreditItem? {
        val kind = AccountKind.fromKey(account.kind)
        val active = installments.filter { InstallmentStatus.fromKey(it.status) != InstallmentStatus.SKIPPED }
        val pending = active.filter { InstallmentStatus.fromKey(it.status) == InstallmentStatus.PENDING }
        val paid = active.count { InstallmentStatus.fromKey(it.status) == InstallmentStatus.PAID }
        val next = pending.minByOrNull { it.dueAt }
        val balance = account.lastBalanceMinor
        val advance = balance?.takeIf { it > 0L }
        val balanceDebt = balance?.takeIf { it < 0L }?.let { -it }
        // BNC (y otros) solo publican el disponible: si se conoce el límite,
        // la deuda sale de ahí en vez de quedarse sin dato.
        val derivedDebt = if (account.creditLimitMinor != null && account.creditAvailableMinor != null) {
            (account.creditLimitMinor - account.creditAvailableMinor).coerceAtLeast(0L)
        } else null
        val pendingTotal = pending.sumOf { it.amountMinor }

        val debt = when {
            account.currency.isBlank() -> null
            // La deuda de la línea manda: un saldo positivo es saldo a favor,
            // nunca deuda.
            balanceDebt != null && balanceDebt > 0L -> balanceDebt
            balance != null && balance > 0L -> 0L
            derivedDebt != null -> derivedDebt
            // Sin saldo guardado (datos viejos) las cuotas son la mejor pista.
            pending.isNotEmpty() -> pendingTotal
            else -> null
        }
        // BNC publica solo el disponible: la tarjeta se muestra igual en Deudas,
        // con la deuda en blanco y el botón para poner el límite.
        val debtUnknown = debt == null
        val shownDebt = debt ?: 0L
        if (debtUnknown) {
            val hasAvailable = account.creditAvailableMinor != null ||
                account.creditLimitMinor != null
            if (kind != AccountKind.CREDIT_CARD || !hasAvailable) return null
        }
        if (debt == 0L && next == null && advance == null) return null

        val available = account.creditAvailableMinor
            ?: account.creditLimitMinor?.let { limit -> (limit - shownDebt).coerceAtLeast(0L) }

        val todayStart = MonthBuckets.startOfDay(todayMs)
        val lines = active.map { installment ->
            val tx = installment.txId?.let { transactionsById[it] }
            val dueStart = MonthBuckets.startOfDay(installment.dueAt)
            val overdue = if (InstallmentStatus.fromKey(installment.status) == InstallmentStatus.PENDING &&
                dueStart < todayStart
            ) {
                ((todayStart - dueStart) / DAY_MS).toInt()
            } else null
            val group = active.filter { it.txId == installment.txId }.sortedBy { it.dueAt }
            val inLeg = installment.paymentTxId?.let { transactionsById[it] }
            val bankLeg = inLeg?.transferPairId?.let { pairId ->
                transactionsByPairId[pairId]?.firstOrNull { it.id != inLeg.id }
            }
            InstallmentLine(
                id = installment.id,
                dueAt = installment.dueAt,
                amountMinor = installment.amountMinor,
                currency = installment.currency,
                isPaid = InstallmentStatus.fromKey(installment.status) == InstallmentStatus.PAID,
                purchaseTxId = installment.txId,
                purchaseAt = tx?.occurredAt,
                description = tx?.description?.takeIf { it.isNotBlank() } ?: "Compra a cuotas",
                overdueDays = overdue,
                numberInGroup = group.indexOfFirst { it.id == installment.id } + 1,
                groupSize = group.size,
                paymentKind = installment.paymentKind,
                paymentTxId = installment.paymentTxId,
                paymentAccountName = bankLeg?.accountId?.let { accountsById[it]?.name },
                paymentAt = bankLeg?.occurredAt
                    ?: if (installment.paymentKind == InstallmentPaymentKind.CAPTURED.key) {
                        inLeg?.occurredAt
                    } else {
                        null
                    },
                suggestedPayment = suggestionsByInstallment[installment.id],
                purchaseTotalMinor = tx?.amountMinor?.let { abs(it) },
            )
        }

        return CreditItem(
            accountId = account.id,
            institutionKey = account.institution,
            name = account.name,
            kind = kind,
            currency = account.currency,
            debtMinor = shownDebt,
            debtUnknown = debtUnknown,
            advanceMinor = advance,
            limitMinor = account.creditLimitMinor,
            availableMinor = available,
            minPaymentMinor = account.minPaymentMinor,
            dueAt = account.creditDueAt ?: next?.dueAt,
            pendingInstallments = pending.size,
            paidInstallments = paid,
            nextInstallmentMinor = next?.amountMinor,
            pendingInstallmentsMinor = pendingTotal,
            installmentLines = lines,
            overdueDays = lines.firstOrNull { it.isOverdue }?.overdueDays,
        )
    }

    private const val DAY_MS = 86_400_000L
}
