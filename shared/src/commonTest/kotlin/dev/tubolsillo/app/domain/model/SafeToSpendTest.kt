@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SafeToSpendTest {

    private fun day(year: Int, month: Int, day: Int): Long =
        LocalDate(year, month, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    private fun installment(dueAt: Long, amount: Long, currency: String = "USD") =
        InstallmentEntity(
            accountId = 1,
            dueAt = dueAt,
            amountMinor = amount,
            currency = currency,
            status = "PENDING",
        )

    @Test
    fun `las cuotas pendientes del mes suman a lo comprometido`() {
        val now = day(2026, 11, 10)
        val result = assertNotNull(
            SafeToSpendCalculator.compute(
                liquidUsd = 50.0,
                plan = null,
                accounts = emptyList(),
                vesPerDollar = 100.0,
                nowMs = now,
                installments = listOf(
                    installment(day(2026, 11, 15), 500L),
                    // Vencida: igual hay que pagarla.
                    installment(day(2026, 10, 31), 300L),
                    // Del mes que viene: no compromete este mes.
                    installment(day(2026, 12, 1), 900L),
                    InstallmentEntity(
                        accountId = 1,
                        dueAt = day(2026, 11, 20),
                        amountMinor = 700L,
                        currency = "USD",
                        status = "PAID",
                    ),
                ),
                usdPerUnit = mapOf("USD" to 1.0),
                zone = TimeZone.UTC,
            )
        )
        assertEquals(8.0, result.committedUsd)
        assertEquals(42.0, result.freeUsd)
    }

    @Test
    fun `una moneda sin tasa no se suma como si valiera uno`() {
        val now = day(2026, 11, 10)
        val result = assertNotNull(
            SafeToSpendCalculator.compute(
                liquidUsd = 10.0,
                plan = null,
                accounts = emptyList(),
                vesPerDollar = 100.0,
                nowMs = now,
                installments = listOf(
                    installment(day(2026, 11, 15), 1_000L, currency = "EUR"),
                ),
                zone = TimeZone.UTC,
            )
        )
        assertEquals(0.0, result.committedUsd)
    }

    @Test
    fun `una cuota de una cuenta archivada no compromete`() {
        val now = day(2026, 11, 10)
        val archived = dev.tubolsillo.app.core.db.entity.AccountEntity(
            id = 1,
            institution = "CASHEA",
            name = "Cashea",
            currency = "USD",
            kind = AccountKind.BNPL.key,
            isActive = false,
        )
        val result = assertNotNull(
            SafeToSpendCalculator.compute(
                liquidUsd = 10.0,
                plan = null,
                accounts = listOf(archived),
                vesPerDollar = 100.0,
                nowMs = now,
                installments = listOf(installment(day(2026, 11, 15), 500L)),
                usdPerUnit = mapOf("USD" to 1.0),
                zone = TimeZone.UTC,
            )
        )
        assertEquals(0.0, result.committedUsd)
    }

    @Test
    fun `una cuota en bolivares se convierte a dolares`() {
        val now = day(2026, 11, 10)
        val result = assertNotNull(
            SafeToSpendCalculator.compute(
                liquidUsd = 10.0,
                plan = null,
                accounts = emptyList(),
                vesPerDollar = 100.0,
                nowMs = now,
                installments = listOf(installment(day(2026, 11, 15), 1_000L, currency = "VES")),
                zone = TimeZone.UTC,
            )
        )
        // 1.000 Bs. minor = 10 Bs. = 0,10 USD.
        assertEquals(0.1, result.committedUsd)
    }
}
