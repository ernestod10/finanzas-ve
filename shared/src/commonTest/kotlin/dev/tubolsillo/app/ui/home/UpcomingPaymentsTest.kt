@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.ui.home

import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.CreditsOverview
import dev.tubolsillo.app.domain.model.InstallmentLine
import dev.tubolsillo.app.domain.model.Institution
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpcomingPaymentsTest {

    private fun day(year: Int, month: Int, day: Int): Long =
        LocalDate(year, month, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    private fun line(
        id: Long,
        dueAt: Long,
        amountMinor: Long = 1_000L,
        currency: String = "USD",
        isPaid: Boolean = false,
        description: String = "Zara",
        number: Int = 1,
    ) = InstallmentLine(
        id = id,
        dueAt = dueAt,
        amountMinor = amountMinor,
        currency = currency,
        isPaid = isPaid,
        description = description,
        numberInGroup = number,
    )

    private fun card(
        id: Long,
        dueAt: Long?,
        minPaymentMinor: Long? = 2_000L,
        currency: String = "USD",
        kind: AccountKind = AccountKind.CREDIT_CARD,
        institutionKey: String = Institution.BANESCO.key,
        lines: List<InstallmentLine> = emptyList(),
    ) = CreditItem(
        accountId = id,
        institutionKey = institutionKey,
        name = "Visa",
        kind = kind,
        currency = currency,
        debtMinor = 10_000L,
        minPaymentMinor = minPaymentMinor,
        dueAt = dueAt,
        installmentLines = lines,
    )

    @Test
    fun `solo entran vencimientos desde hoy hasta siete dias despues`() {
        val now = day(2026, 11, 10)
        val overview = CreditsOverview(
            items = listOf(
                card(1, dueAt = day(2026, 11, 12)),
                card(2, dueAt = day(2026, 11, 20)),
                card(3, dueAt = day(2026, 11, 9)),
                card(
                    4,
                    dueAt = null,
                    kind = AccountKind.BNPL,
                    institutionKey = Institution.CASHEA.key,
                    lines = listOf(
                        line(10, dueAt = day(2026, 11, 11), number = 2),
                        line(11, dueAt = day(2026, 11, 18)),
                        line(12, dueAt = day(2026, 11, 12), isPaid = true),
                    ),
                ),
            ),
        )
        val result = upcomingPayments(overview, now, zone = TimeZone.UTC)
        assertEquals(listOf("Zara · Cuota 2", "Visa"), result.map { it.title })
        assertEquals(listOf(true, false), result.map { it.isInstallment })
        assertEquals(listOf("inst:10", "card:1"), result.map { it.key })
        assertEquals(Institution.CASHEA.key, result.first().institutionKey)
    }

    @Test
    fun `el total se muestra solo cuando comparten moneda`() {
        val now = day(2026, 11, 10)
        val same = upcomingPayments(
            CreditsOverview(
                items = listOf(
                    card(1, dueAt = day(2026, 11, 12), minPaymentMinor = 2_000L),
                    card(2, dueAt = day(2026, 11, 13), minPaymentMinor = 3_000L),
                ),
            ),
            now,
            zone = TimeZone.UTC,
        )
        assertEquals(5_000L, upcomingPaymentsTotalMinor(same))

        val mixed = upcomingPayments(
            CreditsOverview(
                items = listOf(
                    card(1, dueAt = day(2026, 11, 12), minPaymentMinor = 2_000L, currency = "USD"),
                    card(2, dueAt = day(2026, 11, 13), minPaymentMinor = 3_000L, currency = "VES"),
                ),
            ),
            now,
            zone = TimeZone.UTC,
        )
        assertNull(upcomingPaymentsTotalMinor(mixed))
        assertNull(upcomingPaymentsTotalMinor(emptyList()))
    }
}
