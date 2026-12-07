package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.TransactionCategory
import kotlin.math.abs

/**
 * Busca movimientos bancarios que puedan ser el pago de una cuota BNPL.
 *
 * La lógica de ranking es pura para poder probarla sin base de datos: [find]
 * filtra las transacciones y convierte los montos, y [rank] ordena por cercanía
 * de monto y fecha. Un candidato "coincide" si la diferencia es de hasta 2 %
 * o una unidad de la moneda de la cuota.
 */
object InstallmentPaymentMatcher {

    private const val DAY_MS = 86_400_000L
    private const val OVERDUE_AFTER_DAYS = 10

    /** Movimiento ya filtrado y convertido a la moneda de la cuota. */
    data class Source(
        val transactionId: Long,
        val accountId: Long,
        val accountName: String,
        val occurredAt: Long,
        val description: String,
        val amountMinor: Long,
        val currency: String,
        val amountInInstallmentCurrencyMinor: Long,
    )

    data class Candidate(
        val transactionId: Long,
        val accountId: Long,
        val accountName: String,
        val occurredAt: Long,
        val description: String,
        val amountMinor: Long,
        val currency: String,
        val amountInInstallmentCurrencyMinor: Long,
        val differenceMinor: Long,
        val matches: Boolean,
    )

    fun amountMatches(
        amountInInstallmentCurrencyMinor: Long,
        installmentAmountMinor: Long,
        installmentCurrency: String,
    ): Boolean {
        val difference = abs(amountInInstallmentCurrencyMinor - installmentAmountMinor)
        val oneUnitMinor = Money.pow10Long(Currency.of(installmentCurrency).decimals)
        return difference * 100L <= installmentAmountMinor * 2L || difference <= oneUnitMinor
    }

    fun rank(
        installmentAmountMinor: Long,
        installmentCurrency: String,
        dueAt: Long,
        todayMs: Long,
        sources: List<Source>,
        windowDays: Int = 20,
        afterDays: Int = OVERDUE_AFTER_DAYS,
        limit: Int = 8,
    ): List<Candidate> {
        val dueStart = MonthBuckets.startOfDay(dueAt)
        val todayStart = MonthBuckets.startOfDay(todayMs)
        val overdue = dueStart < todayStart
        val from = dueStart - windowDays * DAY_MS
        val to = if (overdue) dueStart + afterDays * DAY_MS else todayMs

        return sources
            .asSequence()
            .filter { it.amountInInstallmentCurrencyMinor > 0L }
            .filter { it.occurredAt in from..to }
            .map { source ->
                val difference = abs(source.amountInInstallmentCurrencyMinor - installmentAmountMinor)
                Candidate(
                    transactionId = source.transactionId,
                    accountId = source.accountId,
                    accountName = source.accountName,
                    occurredAt = source.occurredAt,
                    description = source.description,
                    amountMinor = source.amountMinor,
                    currency = source.currency,
                    amountInInstallmentCurrencyMinor = source.amountInInstallmentCurrencyMinor,
                    differenceMinor = difference,
                    matches = amountMatches(
                        source.amountInInstallmentCurrencyMinor,
                        installmentAmountMinor,
                        installmentCurrency,
                    ),
                )
            }
            .sortedWith(compareBy({ it.differenceMinor }, { -it.occurredAt }))
            .take(limit)
            .toList()
    }

    suspend fun find(
        installmentAmountMinor: Long,
        installmentCurrency: String,
        dueAt: Long,
        todayMs: Long,
        transactions: List<TransactionEntity>,
        accountsById: Map<Long, AccountEntity>,
        converter: CurrencyConverter,
        linkedTxIds: Set<Long> = emptySet(),
        windowDays: Int = 20,
        afterDays: Int = OVERDUE_AFTER_DAYS,
        limit: Int = 8,
    ): List<Candidate> {
        val sources = transactions.mapNotNull { tx ->
            if (tx.amountMinor >= 0L) return@mapNotNull null
            if (tx.transferPairId != null) return@mapNotNull null
            if (tx.id in linkedTxIds) return@mapNotNull null
            val category = TransactionCategory.fromKey(tx.category)
            if (category == TransactionCategory.TRANSFER || category == TransactionCategory.LOAN) {
                return@mapNotNull null
            }
            val account = accountsById[tx.accountId] ?: return@mapNotNull null
            if (AccountKind.fromKey(account.kind).isDebt) return@mapNotNull null
            val converted = if (tx.currency.equals(installmentCurrency, ignoreCase = true)) {
                -tx.amountMinor
            } else {
                converter.convertMinor(-tx.amountMinor, tx.currency, installmentCurrency, tx.occurredAt)
                    ?: return@mapNotNull null
            }
            Source(
                transactionId = tx.id,
                accountId = tx.accountId,
                accountName = account.name,
                occurredAt = tx.occurredAt,
                description = tx.description,
                amountMinor = tx.amountMinor,
                currency = tx.currency,
                amountInInstallmentCurrencyMinor = converted,
            )
        }
        return rank(
            installmentAmountMinor = installmentAmountMinor,
            installmentCurrency = installmentCurrency,
            dueAt = dueAt,
            todayMs = todayMs,
            sources = sources,
            windowDays = windowDays,
            afterDays = afterDays,
            limit = limit,
        )
    }
}
