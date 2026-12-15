package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.TransactionEntity

/** Tipo de movimiento que se quiere ver en el feed de Registros. */
enum class TransactionKindFilter(val label: String) {
    ALL("Todos"),
    EXPENSE("Gastos"),
    INCOME("Ingresos"),
    TRANSFER("Transferencias"),
}

/** Id centinela del filtro "Sin categoría" en la pantalla de Registros. */
const val UNCATEGORIZED_CATEGORY_ID = -1L

/**
 * Criterios del feed de Registros. El rango de fechas es [fromMs, toMs):
 * incluye [fromMs] y excluye [toMs], igual que los límites de mes.
 */
data class TransactionFilter(
    val query: String = "",
    val kind: TransactionKindFilter = TransactionKindFilter.ALL,
    val accountId: Long? = null,
    /** null = todas; [UNCATEGORIZED_CATEGORY_ID] = sin categoría de usuario. */
    val categoryId: Long? = null,
    val fromMs: Long? = null,
    val toMs: Long? = null,
) {
    val hasAnyFilter: Boolean
        get() = query.isNotBlank() ||
            kind != TransactionKindFilter.ALL ||
            accountId != null ||
            categoryId != null ||
            fromMs != null ||
            toMs != null
}

/**
 * Totales del listado filtrado. Si todos los movimientos comparten moneda se
 * suman en esa moneda; si hay varias se usa el equivalente USD congelado de
 * cada fila (`usdEquivalentMinor`). Las transferencias internas no suman como
 * ingreso ni como gasto.
 */
data class TransactionFilterTotals(
    val count: Int,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val netMinor: Long,
    val currency: String,
    val inUsd: Boolean,
)

object TransactionFilters {

    /** Minúsculas y sin acentos básicos para comparar búsquedas. */
    fun normalizeText(value: String): String = buildString(value.length) {
        val lower = value.lowercase()
        for (ch in lower) {
            append(
                when (ch) {
                    'á', 'à', 'ä', 'â', 'ã' -> 'a'
                    'é', 'è', 'ë', 'ê' -> 'e'
                    'í', 'ì', 'ï', 'î' -> 'i'
                    'ó', 'ò', 'ö', 'ô', 'õ' -> 'o'
                    'ú', 'ù', 'ü', 'û' -> 'u'
                    'ñ' -> 'n'
                    'ç' -> 'c'
                    else -> ch
                }
            )
        }
    }

    fun isTransfer(tx: TransactionEntity): Boolean =
        tx.category == TransactionCategory.TRANSFER.key || tx.transferPairId != null

    fun matches(
        item: TransactionWithTags,
        filter: TransactionFilter,
        categoryNames: Map<Long, String>,
    ): Boolean {
        val tx = item.transaction
        if (filter.accountId != null && tx.accountId != filter.accountId) return false
        filter.fromMs?.let { if (tx.occurredAt < it) return false }
        filter.toMs?.let { if (tx.occurredAt >= it) return false }
        val categoryId = filter.categoryId
        if (categoryId != null) {
            if (categoryId == UNCATEGORIZED_CATEGORY_ID) {
                if (tx.categoryId != null && categoryNames.containsKey(tx.categoryId)) return false
            } else if (tx.categoryId != categoryId) {
                return false
            }
        }
        if (!matchesKind(tx, filter.kind)) return false
        val needle = normalizeText(filter.query.trim())
        if (needle.isNotEmpty()) {
            val matchesDesc = normalizeText(tx.description).contains(needle)
            val matchesRaw = tx.rawDescription?.let { normalizeText(it).contains(needle) } == true
            val matchesTag = item.tags.any { normalizeText(it.name).contains(needle) }
            val matchesCat = tx.categoryId?.let { id ->
                categoryNames[id]?.let { normalizeText(it).contains(needle) } == true
            } == true
            if (!matchesDesc && !matchesRaw && !matchesTag && !matchesCat) return false
        }
        return true
    }

    private fun matchesKind(tx: TransactionEntity, kind: TransactionKindFilter): Boolean =
        when (kind) {
            TransactionKindFilter.ALL -> true
            TransactionKindFilter.TRANSFER -> isTransfer(tx)
            TransactionKindFilter.EXPENSE -> !isTransfer(tx) && tx.amountMinor < 0
            TransactionKindFilter.INCOME -> !isTransfer(tx) && tx.amountMinor > 0
        }

    fun apply(
        transactions: List<TransactionWithTags>,
        filter: TransactionFilter,
        categoryNames: Map<Long, String>,
    ): List<TransactionWithTags> = transactions.filter { matches(it, filter, categoryNames) }

    fun totals(transactions: List<TransactionWithTags>): TransactionFilterTotals {
        val counted = transactions.map { it.transaction }.filter { !isTransfer(it) }
        val forCurrency = if (counted.isNotEmpty()) {
            counted
        } else {
            transactions.map { it.transaction }
        }
        val currencies = forCurrency.map { it.currency.uppercase() }.distinct()
        val inUsd = currencies.size > 1
        val currency = if (inUsd) "USD" else currencies.firstOrNull() ?: "USD"
        var income = 0L
        var expense = 0L
        for (tx in counted) {
            val amount = if (inUsd) tx.usdEquivalentMinor ?: 0L else tx.amountMinor
            if (amount >= 0L) income += amount else expense += -amount
        }
        return TransactionFilterTotals(
            count = transactions.size,
            incomeMinor = income,
            expenseMinor = expense,
            netMinor = income - expense,
            currency = currency,
            inUsd = inUsd,
        )
    }
}
