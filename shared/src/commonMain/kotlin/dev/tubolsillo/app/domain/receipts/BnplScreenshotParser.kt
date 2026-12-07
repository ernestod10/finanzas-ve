@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.receipts

import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.time.nowMillis
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToLong
import kotlin.time.Instant

/** Aplicación de compras en cuotas cuyo detalle se puede leer de una captura. */
enum class BnplProvider { CASHEA, UBII }

/** Una cuota pendiente con su vencimiento y monto en la moneda del crédito. */
data class PendingInstallment(
    val dueAtMillis: Long,
    val amountMinor: Long,
)

/**
 * Compra o crédito BNPL leído de una captura. [needsDetail] marca las filas de
 * historial que no traen plan ni pendiente: se muestran pero no se importan.
 */
data class ParsedBnplDebt(
    val provider: BnplProvider,
    val merchant: String,
    val totalMinor: Long,
    val currencyCode: String,
    val occurredAt: Long,
    val pendingInstallments: List<PendingInstallment>,
    val needsDetail: Boolean,
)

/**
 * Resultado del parser. [message] explica por qué no se pudo leer o qué hacer
 * cuando la captura es un historial. Nunca se lanza una excepción.
 */
data class ParseResult(
    val debts: List<ParsedBnplDebt> = emptyList(),
    val message: String? = null,
)

/**
 * Lectura determinista de capturas de Cashea y Ubii, sin IA.
 *
 * Los montos aceptan "$1.234,56", "$105.38" o "Bs 5,40": el último `.` o `,`
 * seguido de dos dígitos es el separador decimal; sin símbolo se usa la moneda
 * del contexto (Cashea USD; Ubii `$` = USD, `Bs` = VES).
 *
 * Las fechas de la captura no traen año. Para la compra se toma el año más
 * reciente que no quede en el futuro; para una próxima cuota, si el día ya
 * pasó, se usa el año siguiente. Todo a medianoche local.
 *
 * El OCR parte títulos, deja iconos pegados al texto ("2» Supermercado") y
 * pone el monto antes o después de su etiqueta. El parser tolera esas
 * variantes: nunca lanza y devuelve un motivo legible cuando no reconoce nada.
 */
object BnplScreenshotParser {

    private const val DAY_MS = 86_400_000L
    private const val CASHEA_CURRENCY = "USD"
    private const val UBII_CURRENCY = "USD"

    private const val NUM = "(?:\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)"
    private val AMOUNT_AFTER_DOLLAR = Regex("\\$\\s*($NUM)")
    private val AMOUNT_BEFORE_CURRENCY = Regex("($NUM)\\s*(?:Bs\\.?|USD|VES)\\b", RegexOption.IGNORE_CASE)
    private val DECIMAL_AMOUNT = Regex("(\\d{1,3}(?:[.,]\\d{3})*[.,]\\d{2})\\b")
    private val DOLLAR_SYMBOL = Regex("\\$|\\bUSD\\b", RegexOption.IGNORE_CASE)
    private val BS_SYMBOL = Regex("(?i)(\\bbs\\.?|\\bves\\b)")

    private val MONTHS = mapOf(
        "enero" to 1, "febrero" to 2, "marzo" to 3, "abril" to 4, "mayo" to 5, "junio" to 6,
        "julio" to 7, "agosto" to 8, "septiembre" to 9, "setiembre" to 9, "octubre" to 10,
        "noviembre" to 11, "diciembre" to 12,
        "ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "ago" to 8, "sep" to 9, "set" to 9, "oct" to 10, "nov" to 11, "dic" to 12,
    )
    private val DAY_MONTH = Regex(
        "\\b(\\d{1,2})\\s*(?:de\\s+)?(" +
            MONTHS.keys.sortedByDescending { it.length }.joinToString("|") +
            ")\\b",
        RegexOption.IGNORE_CASE,
    )

    private val PLAN = Regex("plan\\s+(\\d+)\\s+cuotas?", RegexOption.IGNORE_CASE)
    private val NEXT_INSTALLMENT = Regex("pr[oó]xima\\s+cuota", RegexOption.IGNORE_CASE)
    private val INSTALLMENT_ROW = Regex("\\bcuota\\s*\\d+", RegexOption.IGNORE_CASE)
    private val PAID = Regex("\\bpagad[oa]\\b", RegexOption.IGNORE_CASE)
    private val APPROVED = Regex("\\baprobad[oa]\\b", RegexOption.IGNORE_CASE)

    fun parse(
        rawText: String,
        provider: BnplProvider,
        nowMillis: Long = nowMillis(),
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): ParseResult {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return ParseResult(message = "La captura no tiene texto legible.")
        return when (provider) {
            BnplProvider.CASHEA -> parseCashea(lines, nowMillis, zone)
            BnplProvider.UBII -> parseUbii(lines, nowMillis, zone)
        }
    }

    // --- Cashea -----------------------------------------------------------

    private fun parseCashea(lines: List<String>, nowMillis: Long, zone: TimeZone): ParseResult {
        val isHistory = lines.any { it.contains("historial de compras", ignoreCase = true) }
        val isDetail = lines.any { it.contains("tu compra en", ignoreCase = true) } ||
            lines.any { it.contains("precio total", ignoreCase = true) } ||
            lines.any { PLAN.containsMatchIn(it) }
        if (isHistory || !isDetail) return casheaNeedsDetail()

        val merchant = casheaMerchant(lines)
        val total = casheaTotal(lines)
        val pending = casheaPending(lines)
        val initial = casheaInitial(lines)
        val plan = lines.firstNotNullOfOrNull { PLAN.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val occurredAt = casheaPurchaseDate(lines, nowMillis, zone) ?: todayStart(nowMillis, zone)

        if (total == null || total <= 0L || pending == null || pending <= 0L) {
            return ParseResult(
                message = "No reconocí el total y lo pendiente de esta compra en Cashea. " +
                    "Abre el detalle de la compra y sube esa captura.",
            )
        }

        val count = plan?.takeIf { it >= 1 } ?: 1
        val visible = visibleInstallments(lines, count, nowMillis, zone)
        val installments = visible ?: deriveInstallments(total, initial, pending, count, occurredAt)

        return ParseResult(
            debts = listOf(
                ParsedBnplDebt(
                    provider = BnplProvider.CASHEA,
                    merchant = merchant ?: "Compra en Cashea",
                    totalMinor = total,
                    currencyCode = CASHEA_CURRENCY,
                    occurredAt = occurredAt,
                    pendingInstallments = installments,
                    needsDetail = false,
                )
            )
        )
    }

    private fun casheaNeedsDetail(): ParseResult = ParseResult(
        debts = emptyList(),
        message = "Abre el detalle de cada compra y sube esa captura.",
    )

    /**
     * Comercio del detalle. El OCR puede partir el título en dos líneas
     * ("Hacienda" / "Santa Teresa"); se unen mientras sean texto sin dígitos,
     * sin moneda, sin fecha y no sea ruido de la app.
     */
    private fun casheaMerchant(lines: List<String>): String? {
        val index = lines.indexOfFirst { it.contains("tu compra en", ignoreCase = true) }
        if (index < 0) return null
        val line = lines[index]
        val marker = line.indexOf("tu compra en", ignoreCase = true)
        var result = line.substring(marker + "tu compra en".length).trim().trim(':', '-').trim()
        var cursor = index + 1
        while (cursor < lines.size) {
            val next = lines[cursor]
            if (!isCasheaTitleContinuation(next)) break
            result = (result + " " + next.trim()).trim()
            cursor++
        }
        return result.ifBlank { null }
    }

    private fun isCasheaTitleContinuation(line: String): Boolean {
        if (line.isBlank()) return false
        if (line.any { it.isDigit() }) return false
        if (moneyMinor(line, CASHEA_CURRENCY) != null) return false
        if (DAY_MONTH.containsMatchIn(line)) return false
        if (isCasheaNoiseLine(line)) return false
        return line.any { it.isLetter() }
    }

    private fun isCasheaNoiseLine(line: String): Boolean {
        val lower = line.lowercase()
        return lower.contains("tu compra en") ||
            lower.contains("compra con qr") ||
            lower.contains("orden") ||
            lower.contains("comprado el") ||
            lower.contains("precio total") ||
            lower.contains("cargar factura") ||
            lower.contains("tu plan de pagos") ||
            lower.contains("para terminar") ||
            lower.contains("inicial") ||
            lower.contains("adelantar") ||
            lower.contains("necesito ayuda") ||
            lower.contains("plan ") ||
            lower.contains("cuotas")
    }

    private fun casheaTotal(lines: List<String>): Long? {
        val index = lines.indexOfFirst { it.contains("precio total", ignoreCase = true) }
        if (index >= 0) {
            // ML Kit lee la columna derecha al final del texto: el monto puede
            // estar varias líneas después de "Precio total". Nunca hacia
            // arriba, porque allí está el pendiente.
            for (offset in 0..2) {
                lines.getOrNull(index + offset)?.let { moneyMinor(it, CASHEA_CURRENCY) }?.let { return it }
            }
        }
        val totalLine = lines.indexOfFirst {
            it.contains("total", ignoreCase = true) &&
                !it.contains("para terminar", ignoreCase = true) &&
                !it.contains("plan", ignoreCase = true)
        }
        if (totalLine >= 0) {
            for (offset in 0..2) {
                lines.getOrNull(totalLine + offset)?.let { moneyMinor(it, CASHEA_CURRENCY) }?.let { return it }
            }
        }
        // Último recurso: en el detalle el total es el monto decimal mayor
        // (siempre >= pendiente e inicial). Se excluyen el pendiente y el plan.
        return lines.mapNotNull { line ->
            if (line.contains("para terminar", ignoreCase = true)) return@mapNotNull null
            if (line.contains("cuotas cada", ignoreCase = true)) return@mapNotNull null
            moneyMinor(line, CASHEA_CURRENCY)
        }.maxOrNull()
    }

    private fun casheaPending(lines: List<String>): Long? {
        val index = lines.indexOfFirst { it.contains("para terminar de pagar", ignoreCase = true) }
        if (index >= 0) {
            moneyMinor(lines[index], CASHEA_CURRENCY)?.let { return it }
            for (offset in 1..2) {
                lines.getOrNull(index - offset)?.let { line ->
                    if (!line.contains("precio total", ignoreCase = true)) {
                        moneyMinor(line, CASHEA_CURRENCY)?.let { return it }
                    }
                }
                lines.getOrNull(index + offset)?.let { line ->
                    if (!line.contains("precio total", ignoreCase = true)) {
                        moneyMinor(line, CASHEA_CURRENCY)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    private fun casheaPurchaseDate(lines: List<String>, nowMillis: Long, zone: TimeZone): Long? {
        val index = lines.indexOfFirst { it.contains("comprado el", ignoreCase = true) }
        if (index >= 0) {
            parseDayMonth(lines[index], nowMillis, zone, preferFuture = false)?.let { return it }
        }
        return lines.firstNotNullOfOrNull { parseDayMonth(it, nowMillis, zone, preferFuture = false) }
    }

    /**
     * Inicial de la compra. El monto puede compartir línea con "Inicial" o
     * estar en la línea anterior/siguiente; se ignoran la fila de plan
     * ("Inicial + N cuotas..."), el total y el pendiente.
     */
    private fun casheaInitial(lines: List<String>): Long {
        lines.forEachIndexed { index, line ->
            if (!line.contains("inicial", ignoreCase = true)) return@forEachIndexed
            if (isInitialPlanSummary(line)) return@forEachIndexed

            moneyMinor(line, CASHEA_CURRENCY)?.let { return it }

            for (offset in 1..2) {
                val before = lines.getOrNull(index - offset)
                if (before != null && isInitialAmountSource(before)) {
                    moneyMinor(before, CASHEA_CURRENCY)?.let { return it }
                }
                val after = lines.getOrNull(index + offset)
                if (after != null && isInitialAmountSource(after)) {
                    moneyMinor(after, CASHEA_CURRENCY)?.let { return it }
                }
            }
        }
        return 0L
    }

    private fun isInitialPlanSummary(line: String): Boolean {
        val lower = line.lowercase()
        return lower.contains("inicial +") || lower.contains("cuotas") || lower.contains("cada ")
    }

    private fun isInitialAmountSource(line: String): Boolean {
        if (isInitialPlanSummary(line)) return false
        if (line.contains("para terminar", ignoreCase = true)) return false
        if (line.contains("precio total", ignoreCase = true)) return false
        if (line.contains("plan", ignoreCase = true)) return false
        return moneyMinor(line, CASHEA_CURRENCY) != null
    }

    /**
     * Índices de las filas de la inicial (la palabra "Inicial" y las líneas
     * con fecha y monto a sus lados), para que no cuenten como cuotas.
     */
    private fun initialRowIndexes(lines: List<String>): Set<Int> {
        val result = mutableSetOf<Int>()
        lines.forEachIndexed { index, line ->
            if (!line.contains("inicial", ignoreCase = true)) return@forEachIndexed
            if (isInitialPlanSummary(line)) return@forEachIndexed
            listOf(index - 1, index, index + 1).forEach { candidate ->
                if (candidate in lines.indices && looksLikeDatedAmountRow(lines[candidate])) {
                    result += candidate
                }
            }
        }
        return result
    }

    private fun looksLikeDatedAmountRow(line: String): Boolean {
        if (!DAY_MONTH.containsMatchIn(line)) return false
        return moneyMinor(line, CASHEA_CURRENCY) != null
    }

    /**
     * Filas de cuotas visibles con fecha y monto. Solo se usan si están
     * completas (una por cuota del plan); si no, se derivan del pendiente.
     * Una fila pagada no es cuota pendiente y la inicial nunca cuenta.
     */
    private fun visibleInstallments(
        lines: List<String>,
        count: Int,
        nowMillis: Long,
        zone: TimeZone,
    ): List<PendingInstallment>? {
        if (count <= 0) return null
        val initialIndexes = initialRowIndexes(lines)
        val allRows = mutableListOf<PendingInstallment>()
        val pending = mutableListOf<PendingInstallment>()
        lines.forEachIndexed { index, line ->
            if (index in initialIndexes) return@forEachIndexed
            if (line.contains("inicial", ignoreCase = true)) return@forEachIndexed
            if (isCasheaNoiseLine(line)) return@forEachIndexed
            val due = parseDayMonth(line, nowMillis, zone, preferFuture = true) ?: return@forEachIndexed
            val amount = moneyMinor(line, CASHEA_CURRENCY) ?: return@forEachIndexed
            if (amount <= 0L) return@forEachIndexed
            allRows += PendingInstallment(due, amount)
            if (!PAID.containsMatchIn(line) && !APPROVED.containsMatchIn(line)) {
                pending += PendingInstallment(due, amount)
            }
        }
        return pending.takeIf { allRows.size == count && it.isNotEmpty() }
    }

    /**
     * Reparte el pendiente entre las cuotas que faltan. Con la inicial pagada
     * y alguna cuota ya cubierta, las restantes empiezan después de las
     * pagadas: compra + (pagadas + 1) * 14 días.
     */
    private fun deriveInstallments(
        totalMinor: Long,
        initialMinor: Long,
        pendingMinor: Long,
        plan: Int,
        occurredAt: Long,
    ): List<PendingInstallment> {
        if (plan <= 1) {
            return listOf(PendingInstallment(occurredAt + 14L * DAY_MS, pendingMinor))
        }
        val financed = (totalMinor - initialMinor).coerceAtLeast(0L)
        val installment = financed / plan
        val paidRaw = if (installment > 0L) {
            ((totalMinor - pendingMinor).toDouble() / installment.toDouble()).roundToLong()
        } else {
            0L
        }
        val paid = paidRaw.coerceIn(0L, (plan - 1).toLong())
        val remaining = (plan - paid).coerceAtLeast(1L)
        val per = pendingMinor / remaining
        val remainder = pendingMinor - per * remaining
        return (0 until remaining.toInt()).map { step ->
            PendingInstallment(
                dueAtMillis = occurredAt + (paid + 1L + step) * 14L * DAY_MS,
                amountMinor = per + if (step == remaining.toInt() - 1) remainder else 0L,
            )
        }
    }

    // --- Ubii -------------------------------------------------------------

    private fun parseUbii(lines: List<String>, nowMillis: Long, zone: TimeZone): ParseResult {
        val nextIndexes = lines.indices.filter { NEXT_INSTALLMENT.containsMatchIn(lines[it]) }
        if (nextIndexes.isEmpty()) {
            return ParseResult(message = "No reconocí créditos pendientes de Ubii en la captura.")
        }

        val debts = mutableListOf<ParsedBnplDebt>()
        nextIndexes.forEachIndexed { position, index ->
            val due = parseDayMonth(lines[index], nowMillis, zone, preferFuture = true)
                ?: return@forEachIndexed
            val end = nextIndexes.getOrNull(position + 1) ?: lines.size
            val lowerBound = if (position > 0) nextIndexes[position - 1] + 1 else 0

            val total = ubiiTotal(lines, index, end, lowerBound) ?: return@forEachIndexed
            val merchant = ubiiMerchant(lines, total.index, lowerBound) ?: "Crédito en Ubii"

            val rowLines = (index + 1 until end)
                .map { lines[it] }
                .filter { INSTALLMENT_ROW.containsMatchIn(it) }
            val hasRows = rowLines.isNotEmpty()
            val pendingRows = rowLines.filter { !PAID.containsMatchIn(it) }
            val pendingWithAmount = pendingRows.mapNotNull { line ->
                val amount = moneyMinor(line, total.currency) ?: return@mapNotNull null
                if (amount <= 0L) return@mapNotNull null
                val rowDue = parseDayMonth(line, nowMillis, zone, preferFuture = true) ?: due
                PendingInstallment(rowDue, amount)
            }

            val installments = when {
                pendingWithAmount.isNotEmpty() -> pendingWithAmount
                hasRows && pendingRows.isEmpty() -> emptyList()
                else -> listOf(PendingInstallment(due, total.amountMinor))
            }
            if (installments.isEmpty()) return@forEachIndexed

            debts += ParsedBnplDebt(
                provider = BnplProvider.UBII,
                merchant = merchant,
                totalMinor = total.amountMinor,
                currencyCode = total.currency,
                occurredAt = todayStart(nowMillis, zone),
                pendingInstallments = installments,
                needsDetail = false,
            )
        }

        if (debts.isEmpty()) {
            return ParseResult(message = "No reconocí cuotas pendientes de Ubii en la captura.")
        }
        return ParseResult(debts = debts)
    }

    private data class UbiiTotal(val amountMinor: Long, val currency: String, val index: Int)

    /**
     * Monto total del crédito. En el OCR real aparece ARRIBA de "Próxima
     * cuota"; en otras variantes, abajo. Se busca arriba hasta el crédito
     * anterior y, si no está, abajo hasta la siguiente "Próxima cuota".
     */
    private fun ubiiTotal(
        lines: List<String>,
        installmentIndex: Int,
        end: Int,
        lowerBound: Int,
    ): UbiiTotal? {
        var cursor = installmentIndex - 1
        while (cursor >= lowerBound) {
            val line = lines[cursor]
            // La primera línea de comercio marca el inicio del crédito: si el
            // total no estaba debajo, está después de "Próxima cuota".
            if (isUbiiMerchantCandidate(line)) break
            totalAt(line, cursor)?.let { return it }
            cursor--
        }
        cursor = installmentIndex + 1
        while (cursor < end) {
            totalAt(lines[cursor], cursor)?.let { return it }
            cursor++
        }
        return null
    }

    private fun totalAt(line: String, index: Int): UbiiTotal? {
        if (line.isBlank()) return null
        if (isUbiiNoise(line)) return null
        if (INSTALLMENT_ROW.containsMatchIn(line)) return null
        if (NEXT_INSTALLMENT.containsMatchIn(line)) return null
        val amount = moneyMinor(line, UBII_CURRENCY) ?: return null
        if (amount <= 0L) return null
        return UbiiTotal(amount, currencyOf(line, UBII_CURRENCY), index)
    }

    private fun ubiiMerchant(lines: List<String>, totalIndex: Int, lowerBound: Int): String? {
        var cursor = totalIndex - 1
        while (cursor >= lowerBound) {
            val line = lines[cursor]
            if (isUbiiMerchantCandidate(line)) return cleanMerchant(line)
            cursor--
        }
        return null
    }

    private fun isUbiiMerchantCandidate(line: String): Boolean {
        if (line.isBlank()) return false
        if (isUbiiNoise(line)) return false
        if (INSTALLMENT_ROW.containsMatchIn(line)) return false
        if (NEXT_INSTALLMENT.containsMatchIn(line)) return false
        if (moneyMinor(line, UBII_CURRENCY) != null) return false
        if (DAY_MONTH.containsMatchIn(line)) return false
        return cleanMerchant(line).any { it.isLetter() }
    }

    /** Quita los iconos que el OCR pega al nombre: "2» ", "O ", "% ", "e ". */
    private fun cleanMerchant(line: String): String {
        var text = line.trim().dropWhile { !it.isLetter() }.trim()
        if (text.isEmpty()) return ""
        val space = text.indexOf(' ')
        if (space in 1..3) {
            val token = text.substring(0, space)
            if (token.length == 1 &&
                (token[0].isDigit() || token[0].equals('o', ignoreCase = true) ||
                    token[0].equals('e', ignoreCase = true))
            ) {
                text = text.substring(space + 1).trim()
            }
        }
        return text.trim()
    }

    private fun isUbiiNoise(line: String): Boolean {
        val lower = line.lowercase()
        return lower.contains("saldo disponible") ||
            lower.contains("pagar todas") ||
            lower.contains("créditos pendientes") ||
            lower.contains("creditos pendientes") ||
            lower.contains("créditos finalizados") ||
            lower.contains("creditos finalizados") ||
            lower.contains("abonar") ||
            lower.contains("pagos parciales") ||
            lower.contains("ubi crédito") ||
            lower.contains("ubi credito")
    }

    // --- Montos y fechas --------------------------------------------------

    private fun moneyMinor(line: String, fallbackCurrency: String): Long? {
        val currency = currencyOf(line, fallbackCurrency)
        AMOUNT_AFTER_DOLLAR.find(line)?.groupValues?.get(1)?.let { text ->
            AmountNormalizer.parseMinor(text, currency)?.let { return it }
        }
        AMOUNT_BEFORE_CURRENCY.find(line)?.groupValues?.get(1)?.let { text ->
            AmountNormalizer.parseMinor(text, currency)?.let { return it }
        }
        DECIMAL_AMOUNT.find(line)?.groupValues?.get(1)?.let { text ->
            AmountNormalizer.parseMinor(text, currency)?.let { return it }
        }
        return null
    }

    private fun currencyOf(line: String, fallback: String): String = when {
        DOLLAR_SYMBOL.containsMatchIn(line) -> "USD"
        BS_SYMBOL.containsMatchIn(line) -> "VES"
        else -> fallback
    }

    private fun parseDayMonth(
        text: String,
        nowMillis: Long,
        zone: TimeZone,
        preferFuture: Boolean,
    ): Long? {
        val match = DAY_MONTH.find(text) ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = MONTHS[match.groupValues[2].lowercase()] ?: return null
        if (day !in 1..31) return null

        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        var year = today.year
        val candidate = runCatching { LocalDate(year, month, day) }.getOrNull() ?: return null
        if (preferFuture) {
            if (candidate < today) year += 1
        } else {
            if (candidate > today) year -= 1
        }
        val resolved = runCatching { LocalDate(year, month, day) }.getOrNull() ?: return null
        return resolved.atStartOfDayIn(zone).toEpochMilliseconds()
    }

    private fun todayStart(nowMillis: Long, zone: TimeZone): Long =
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
            .atStartOfDayIn(zone)
            .toEpochMilliseconds()
}
