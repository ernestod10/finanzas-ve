@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Una compra a cuotas vista como unidad: sus líneas y el resumen que necesita
 * la pantalla de compras.
 */
data class PurchaseGroup(
    val purchaseTxId: Long?,
    val merchant: String,
    val purchaseAt: Long?,
    val currency: String,
    val totalMinor: Long,
    val paidCount: Int,
    val totalCount: Int,
    val paidMinor: Long,
    val remainingMinor: Long,
    val lines: List<InstallmentLine>,
    val nextDueAt: Long?,
    val overdueDays: Int?,
    val allPaid: Boolean,
)

/**
 * Agrupa las cuotas de una línea BNPL por compra. El total de la compra sale
 * del movimiento original (incluye la inicial); si no hay transacción, se cae a
 * la suma de las cuotas.
 */
object PurchasesBuilder {

    fun build(item: CreditItem): List<PurchaseGroup> =
        item.installmentLines
            .groupBy { it.groupKey }
            .map { (_, lines) -> groupOf(lines) }
            // Más recientes primero; las compras sin fecha van al final.
            .sortedByDescending { it.purchaseAt ?: Long.MIN_VALUE }

    /** La cuota pendiente más próxima de todas las compras. */
    fun nextPending(purchases: List<PurchaseGroup>): InstallmentLine? =
        purchases.asSequence()
            .flatMap { it.lines.asSequence() }
            .filter { !it.isPaid }
            .minWithOrNull(compareBy<InstallmentLine> { it.dueAt }.thenBy { it.id })

    private fun groupOf(lines: List<InstallmentLine>): PurchaseGroup {
        val first = lines.first()
        val pending = lines.filter { !it.isPaid }.sortedBy { it.dueAt }
        val paid = lines.filter { it.isPaid }
            .sortedByDescending { it.paymentAt ?: it.dueAt }
        val next = pending.firstOrNull()
        return PurchaseGroup(
            purchaseTxId = first.purchaseTxId,
            merchant = first.description,
            purchaseAt = first.purchaseAt,
            currency = first.currency,
            totalMinor = lines.firstNotNullOfOrNull { it.purchaseTotalMinor }
                ?: lines.sumOf { it.amountMinor },
            paidCount = paid.size,
            totalCount = lines.size,
            paidMinor = paid.sumOf { it.amountMinor },
            remainingMinor = pending.sumOf { it.amountMinor },
            lines = pending + paid,
            nextDueAt = next?.dueAt,
            overdueDays = next?.overdueDays,
            allPaid = lines.isNotEmpty() && paid.size == lines.size,
        )
    }
}

/** Una cuota pendiente ubicada en el calendario. */
data class CalendarEntry(
    val line: InstallmentLine,
    val merchant: String,
    val date: LocalDate,
    val dayStartMs: Long,
    val overdueDays: Int?,
) {
    val isOverdue: Boolean get() = overdueDays != null
}

/** Las cuotas pendientes de un día con su total por moneda. */
data class CalendarDay(
    val date: LocalDate,
    val dayStartMs: Long,
    val entries: List<CalendarEntry>,
    val totals: Map<String, Long>,
)

/** Total de una semana local (lunes a domingo) por moneda. */
data class CalendarWeek(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val startMs: Long,
    val totals: Map<String, Long>,
)

/** Vista del calendario de cuotas pendientes: días y totales por semana. */
data class CalendarView(
    val today: LocalDate,
    val days: List<CalendarDay>,
    val thisWeek: Map<String, Long>,
    val nextWeek: Map<String, Long>,
    val upcomingWeeks: List<CalendarWeek>,
) {
    val isEmpty: Boolean get() = days.isEmpty()
}

/**
 * Arma el calendario de cuotas pendientes de todas las compras, agrupado por
 * día de vencimiento y con totales por moneda y por semana (lunes a domingo).
 */
object InstallmentCalendar {

    fun build(
        purchases: List<PurchaseGroup>,
        nowMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): CalendarView {
        val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
        val entries = purchases.asSequence()
            .flatMap { it.lines.asSequence() }
            .filter { !it.isPaid }
            .sortedWith(compareBy<InstallmentLine> { it.dueAt }.thenBy { it.id })
            .map { line ->
                val date = Instant.fromEpochMilliseconds(line.dueAt).toLocalDateTime(zone).date
                val overdue = if (date < today) {
                    (today.toEpochDays() - date.toEpochDays()).toInt()
                } else {
                    null
                }
                CalendarEntry(
                    line = line,
                    merchant = line.description,
                    date = date,
                    dayStartMs = date.atStartOfDayIn(zone).toEpochMilliseconds(),
                    overdueDays = overdue,
                )
            }
            .toList()

        val days = entries
            .groupBy { it.date }
            .map { (date, list) ->
                CalendarDay(
                    date = date,
                    dayStartMs = date.atStartOfDayIn(zone).toEpochMilliseconds(),
                    entries = list,
                    totals = totalsOf(list),
                )
            }
            .sortedBy { it.date }

        val currentWeekStart = startOfWeek(today)
        val weeks = (0 until 4).map { offset ->
            val start = currentWeekStart.plus(offset * 7, DateTimeUnit.DAY)
            val end = start.plus(6, DateTimeUnit.DAY)
            val weekEntries = entries.filter { it.date >= start && it.date <= end }
            CalendarWeek(
                weekStart = start,
                weekEnd = end,
                startMs = start.atStartOfDayIn(zone).toEpochMilliseconds(),
                totals = totalsOf(weekEntries),
            )
        }

        return CalendarView(
            today = today,
            days = days,
            thisWeek = weeks.firstOrNull()?.totals ?: emptyMap(),
            nextWeek = weeks.getOrNull(1)?.totals ?: emptyMap(),
            upcomingWeeks = weeks,
        )
    }

    fun startOfWeek(date: LocalDate): LocalDate {
        val offset = when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> 0
            DayOfWeek.TUESDAY -> 1
            DayOfWeek.WEDNESDAY -> 2
            DayOfWeek.THURSDAY -> 3
            DayOfWeek.FRIDAY -> 4
            DayOfWeek.SATURDAY -> 5
            DayOfWeek.SUNDAY -> 6
        }
        return date.minus(offset, DateTimeUnit.DAY)
    }

    private fun totalsOf(entries: List<CalendarEntry>): Map<String, Long> =
        entries
            .groupBy { it.line.currency.uppercase() }
            .mapValues { (_, list) -> list.sumOf { it.line.amountMinor } }
            .entries
            .sortedBy { it.key }
            .associate { it.key to it.value }
}
