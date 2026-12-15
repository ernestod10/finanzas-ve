@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstallmentCalendarTest {

    private fun day(year: Int, month: Int, day: Int): Long =
        LocalDate(year, month, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    private fun line(
        id: Long,
        dueAt: Long,
        amount: Long,
        currency: String = "USD",
        isPaid: Boolean = false,
        purchaseTxId: Long? = id,
        description: String = "Compra " + id,
        numberInGroup: Int = 1,
        groupSize: Int = 1,
    ) = InstallmentLine(
        id = id,
        dueAt = dueAt,
        amountMinor = amount,
        currency = currency,
        isPaid = isPaid,
        purchaseTxId = purchaseTxId,
        description = description,
        numberInGroup = numberInGroup,
        groupSize = groupSize,
    )

    private fun purchases(vararg lines: InstallmentLine): List<PurchaseGroup> =
        PurchasesBuilder.build(
            CreditItem(
                accountId = 1,
                institutionKey = "CASHEA",
                name = "Cashea",
                kind = AccountKind.BNPL,
                currency = "USD",
                debtMinor = lines.filter { !it.isPaid }.sumOf { it.amountMinor },
                installmentLines = lines.toList(),
            )
        )

    @Test
    fun `agrupa por dia y ordena por fecha ignorando las pagadas`() {
        val now = day(2026, 11, 20)
        val view = InstallmentCalendar.build(
            purchases(
                line(3, day(2026, 11, 21), 300, description = "B"),
                line(1, day(2026, 11, 22), 100, description = "A"),
                line(2, day(2026, 11, 21), 200, description = "C"),
                line(4, day(2026, 11, 20), 999, isPaid = true),
            ),
            now,
            TimeZone.UTC,
        )
        assertFalse(view.isEmpty)
        assertEquals(listOf(LocalDate(2026, 11, 21), LocalDate(2026, 11, 22)), view.days.map { it.date })
        assertEquals(listOf(2L, 3L), view.days.first().entries.map { it.line.id })
        assertEquals(mapOf("USD" to 500L), view.days.first().totals)
        assertEquals(LocalDate(2026, 11, 20), view.today)
    }

    @Test
    fun `marca vencidas con los dias de atraso`() {
        val now = day(2026, 11, 20)
        val view = InstallmentCalendar.build(
            purchases(
                line(1, day(2026, 11, 18), 100),
                line(2, day(2026, 11, 20), 200),
            ),
            now,
            TimeZone.UTC,
        )
        val overdue = view.days.first().entries.single()
        assertTrue(overdue.isOverdue)
        assertEquals(2, overdue.overdueDays)
        val today = view.days.last().entries.single()
        assertFalse(today.isOverdue)
        assertNull(today.overdueDays)
    }

    @Test
    fun `semana local de lunes a domingo y cambio de anio`() {
        val now = day(2026, 12, 30)
        val view = InstallmentCalendar.build(
            purchases(
                line(1, day(2026, 12, 28), 100),
                line(2, day(2027, 1, 1), 200),
                line(3, day(2027, 1, 4), 400),
                line(4, day(2027, 1, 11), 800),
                line(5, day(2027, 1, 25), 1600),
            ),
            now,
            TimeZone.UTC,
        )
        assertEquals(4, view.upcomingWeeks.size)
        assertEquals(
            listOf(
                LocalDate(2026, 12, 28),
                LocalDate(2027, 1, 4),
                LocalDate(2027, 1, 11),
                LocalDate(2027, 1, 18),
            ),
            view.upcomingWeeks.map { it.weekStart },
        )
        assertEquals(LocalDate(2027, 1, 3), view.upcomingWeeks.first().weekEnd)
        assertEquals(mapOf("USD" to 300L), view.thisWeek)
        assertEquals(mapOf("USD" to 400L), view.nextWeek)
        assertEquals(mapOf("USD" to 800L), view.upcomingWeeks[2].totals)
        assertEquals(emptyMap(), view.upcomingWeeks[3].totals)
        assertEquals(5, view.days.size)
    }

    @Test
    fun `separa los totales por moneda`() {
        val now = day(2026, 11, 20)
        val view = InstallmentCalendar.build(
            purchases(
                line(1, day(2026, 11, 21), 100, currency = "USD"),
                line(2, day(2026, 11, 21), 50, currency = "USD"),
                line(3, day(2026, 11, 21), 30_000, currency = "VES"),
                line(4, day(2026, 11, 23), 70_000, currency = "VES"),
            ),
            now,
            TimeZone.UTC,
        )
        assertEquals(mapOf("USD" to 150L, "VES" to 30_000L), view.days.first().totals)
        assertEquals(mapOf("USD" to 150L, "VES" to 30_000L), view.thisWeek)
        assertEquals(mapOf("VES" to 70_000L), view.nextWeek)
    }

    @Test
    fun `la proxima cuota pendiente es la de menor fecha entre todas las compras`() {
        val groups = purchases(
            line(1, day(2026, 11, 10), 100, isPaid = true, purchaseTxId = 10),
            line(2, day(2026, 11, 25), 200, purchaseTxId = 10),
            line(3, day(2026, 11, 21), 300, purchaseTxId = 20),
            line(4, day(2026, 11, 19), 400, isPaid = true, purchaseTxId = 20),
        )
        assertEquals(3L, PurchasesBuilder.nextPending(groups)?.id)
        assertNull(PurchasesBuilder.nextPending(emptyList()))
        assertNull(
            PurchasesBuilder.nextPending(
                purchases(line(1, day(2026, 11, 10), 100, isPaid = true))
            )
        )
    }

    @Test
    fun `el inicio de semana siempre es lunes`() {
        assertEquals(
            LocalDate(2026, 11, 16),
            InstallmentCalendar.startOfWeek(LocalDate(2026, 11, 16)),
        )
        assertEquals(
            LocalDate(2026, 11, 16),
            InstallmentCalendar.startOfWeek(LocalDate(2026, 11, 22)),
        )
        assertEquals(
            LocalDate(2026, 12, 28),
            InstallmentCalendar.startOfWeek(LocalDate(2026, 12, 31)),
        )
    }
}
