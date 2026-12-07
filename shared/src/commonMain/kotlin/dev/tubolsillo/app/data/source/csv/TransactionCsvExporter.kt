package dev.tubolsillo.app.data.source.csv

import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Exporta los movimientos que el usuario está viendo a CSV RFC-4180.
 * Separador ';' (Excel en locale es-VE), comillas dobles para los campos que
 * contienen ';', '"' o saltos, comillas internas duplicadas y fin de línea
 * CRLF. El BOM UTF-8 al inicio hace que Excel lea bien los acentos.
 *
 * Se emite una fila por transacción, igual que la lista de Registros. Si la
 * transacción tiene splits, la columna Categoría los resume como
 * "Repartido: Comida 12.50; Mascotas 3.00" en la moneda del movimiento.
 */
object TransactionCsvExporter {

    private const val DELIMITER = ';'
    private const val LINE_END = "\r\n"
    private const val BOM = '\uFEFF'

    private val FORMULA_PREFIXES = setOf('=', '+', '-', '@', '\t', '\r')

    private val HEADERS = listOf(
        "Fecha",
        "Cuenta",
        "Descripción",
        "Categoría",
        "Etiquetas",
        "Moneda",
        "Monto",
        "Monto USD",
        "Fuente",
    )

    fun export(
        transactions: List<TransactionWithTags>,
        accountNames: Map<Long, String>,
        categoryNames: Map<Long, String>,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        val out = StringBuilder()
        out.append(BOM)
        appendRow(out, HEADERS)
        transactions.forEach { item ->
            val tx = item.transaction
            val currency = Currency.of(tx.currency)
            appendRow(
                out,
                listOf(
                    formatDateTime(tx.occurredAt, zone),
                    sanitizeText(accountNames[tx.accountId].orEmpty()),
                    sanitizeText(tx.description),
                    sanitizeText(categoryField(item, categoryNames, currency)),
                    sanitizeText(item.tags.joinToString(", ") { it.name }),
                    tx.currency,
                    formatMinor(tx.amountMinor, currency.decimals),
                    tx.usdEquivalentMinor
                        ?.let { formatMinor(it, Currency.USD.decimals) }
                        .orEmpty(),
                    SourceType.fromKey(tx.source).displayName,
                ),
            )
        }
        return out.toString()
    }

    private fun appendRow(out: StringBuilder, fields: List<String>) {
        fields.forEachIndexed { index, value ->
            if (index > 0) out.append(DELIMITER)
            out.append(escape(value))
        }
        out.append(LINE_END)
    }

    private fun categoryField(
        item: TransactionWithTags,
        categoryNames: Map<Long, String>,
        currency: Currency,
    ): String {
        if (item.splits.isNotEmpty()) {
            val parts = item.splits.joinToString("; ") { split ->
                val name = split.categoryId?.let { categoryNames[it] } ?: "Sin categoría"
                name + " " + formatMinor(split.amountMinor, currency.decimals)
            }
            return "Repartido: $parts"
        }
        return item.transaction.categoryId?.let { categoryNames[it] }
            ?: TransactionCategory.fromKey(item.transaction.category).displayName
    }

    /** Evita que Excel interprete texto como fórmula (CSV injection). */
    private fun sanitizeText(value: String): String =
        if (value.isNotEmpty() && value[0] in FORMULA_PREFIXES) "'$value" else value

    private fun escape(value: String): String {
        val needsQuotes = value.any {
            it == DELIMITER || it == '"' || it == '\n' || it == '\r'
        }
        if (!needsQuotes) return value
        return buildString(value.length + 2) {
            append('"')
            value.forEach { c ->
                if (c == '"') append("\"\"") else append(c)
            }
            append('"')
        }
    }

    private fun formatDateTime(epochMs: Long, zone: TimeZone): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
        return buildString {
            append(dt.year)
            append('-')
            appendPad2(dt.monthNumber)
            append('-')
            appendPad2(dt.dayOfMonth)
            append(' ')
            appendPad2(dt.hour)
            append(':')
            appendPad2(dt.minute)
        }
    }

    private fun StringBuilder.appendPad2(value: Int) {
        if (value < 10) append('0')
        append(value)
    }

    /** Minor units a decimal usando división entera, sin pasar por Double. */
    private fun formatMinor(minor: Long, decimals: Int): String {
        if (decimals <= 0) return minor.toString()
        val scale = Money.pow10Long(decimals)
        val whole = minor / scale
        val remainder = minor % scale
        val negative = minor < 0
        val absWhole = if (whole < 0) -whole else whole
        val absRemainder = if (remainder < 0) -remainder else remainder
        return buildString {
            if (negative) append('-')
            append(absWhole)
            append('.')
            val fraction = absRemainder.toString()
            repeat(decimals - fraction.length) { append('0') }
            append(fraction)
        }
    }
}
