@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SafeToSpendBreakdownTest {

    private fun day(year: Int, month: Int, day: Int): Long =
        LocalDate(year, month, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    @Test
    fun `el desglose separa plan, tarjetas y cuotas`() {
        val now = day(2026, 11, 10)
        val card = AccountEntity(
            id = 1,
            institution = "BANESCO",
            name = "Visa",
            currency = "USD",
            kind = AccountKind.CREDIT_CARD.key,
            minPaymentMinor = 2_500L,
            creditDueAt = day(2026, 11, 15),
        )
        val plan = PlanMonthData(
            month = "2026-11",
            income = emptyList(),
            expenses = listOf(
                PlanLineView(
                    itemId = 1,
                    kind = PlanKind.EXPENSE,
                    label = "Internet",
                    categoryId = null,
                    currencyCode = "USD",
                    amountMinor = 1_000L,
                    amountUsd = 10.0,
                    occursAt = day(2026, 11, 20),
                    isRecurring = false,
                    status = PlanStatus.PENDING,
                    txId = null,
                    stateId = null,
                    isOverdue = false,
                ),
            ),
            actualIncomeUsd = 0.0,
            actualExpenseUsd = 0.0,
        )
        val result = assertNotNull(
            SafeToSpendCalculator.compute(
                liquidUsd = 100.0,
                plan = plan,
                accounts = listOf(card),
                vesPerDollar = 100.0,
                nowMs = now,
                installments = listOf(
                    InstallmentEntity(
                        accountId = 1,
                        dueAt = day(2026, 11, 15),
                        amountMinor = 500L,
                        currency = "USD",
                        status = "PENDING",
                    ),
                ),
                usdPerUnit = mapOf("USD" to 1.0),
                zone = TimeZone.UTC,
            )
        )
        assertEquals(10.0, result.planPendingUsd)
        assertEquals(25.0, result.cardDueUsd)
        assertEquals(5.0, result.installmentDueUsd)
        assertEquals(40.0, result.committedUsd)
        assertEquals(60.0, result.freeUsd)
        assertEquals(60.0 / 21, result.perDayUsd)
        assertEquals(21, result.daysLeft)
    }
}
