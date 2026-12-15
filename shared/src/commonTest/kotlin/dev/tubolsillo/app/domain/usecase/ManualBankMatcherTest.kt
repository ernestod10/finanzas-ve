package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.entity.TransactionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManualBankMatcherTest {

    private fun tx(
        id: Long = 1,
        amountMinor: Long = -1_533_845L,
        occurredAt: Long = BASE,
        currency: String = "USD",
    ) = TransactionEntity(
        id = id,
        accountId = 1,
        occurredAt = occurredAt,
        amountMinor = amountMinor,
        currency = currency,
        description = "Movimiento",
        category = "MERCHANT",
        status = "CONFIRMED",
        source = "PORTAL",
    )

    @Test
    fun `monto bancario 15_338_45 y manual 15_340_00 matchea`() {
        val manual = tx(amountMinor = -1_534_000L)
        val bank = tx(amountMinor = -1_533_845L)
        assertTrue(ManualBankMatcher.isMatch(manual, bank))
        val ratio = ManualBankMatcher.ratio(manual.amountMinor, bank.amountMinor)!!
        assertTrue(ratio <= ManualBankMatcher.TOLERANCE)
    }

    @Test
    fun `montos muy distintos no matchean`() {
        val manual = tx(amountMinor = -10_000L)
        val bank = tx(amountMinor = -20_000L)
        assertFalse(ManualBankMatcher.isMatch(manual, bank))
    }

    @Test
    fun `signos opuestos no matchean`() {
        val manual = tx(amountMinor = -10_000L)
        val bank = tx(amountMinor = 10_000L)
        assertFalse(ManualBankMatcher.isMatch(manual, bank))
    }

    @Test
    fun `ventana de 24h acepta 23h y rechaza 25h`() {
        val manual = tx(occurredAt = BASE)
        val bank23 = tx(occurredAt = BASE + 23 * HOUR)
        val bank25 = tx(occurredAt = BASE + 25 * HOUR)
        assertTrue(ManualBankMatcher.isMatch(manual, bank23))
        assertFalse(ManualBankMatcher.isMatch(manual, bank25))
    }

    @Test
    fun `monedas distintas no matchean`() {
        val manual = tx(currency = "USD")
        val bank = tx(currency = "VES")
        assertFalse(ManualBankMatcher.isMatch(manual, bank))
    }

    @Test
    fun `monto cero no matchea ni produce ratio`() {
        val manual = tx(amountMinor = 0L)
        val bank = tx(amountMinor = -10_000L)
        assertFalse(ManualBankMatcher.isMatch(manual, bank))
        assertFalse(ManualBankMatcher.isMatch(bank, manual))
        assertNull(ManualBankMatcher.ratio(0L, -10_000L))
        assertNull(ManualBankMatcher.ratio(-10_000L, 0L))
        assertTrue(ManualBankMatcher.rank(manual, listOf(bank)).isEmpty())
    }

    @Test
    fun `rank ordena por cercania de monto y luego de tiempo`() {
        val manual = tx(id = 10, amountMinor = -100_000L, occurredAt = BASE)
        val closeAmount = tx(id = 1, amountMinor = -100_100L, occurredAt = BASE + 5 * HOUR)
        val farAmount = tx(id = 2, amountMinor = -101_500L, occurredAt = BASE)
        val sameAmountLater = tx(id = 3, amountMinor = -100_000L, occurredAt = BASE + 2 * HOUR)
        val sameAmountNear = tx(id = 4, amountMinor = -100_000L, occurredAt = BASE + HOUR)
        val outside = tx(id = 5, amountMinor = -120_000L, occurredAt = BASE)

        val ranked = ManualBankMatcher.rank(
            manual,
            listOf(farAmount, closeAmount, sameAmountLater, sameAmountNear, outside),
        )

        assertEquals(listOf(4L, 3L, 1L, 2L), ranked.map { it.transaction.id })
        assertEquals(0.0, ranked.first().amountDiffRatio, 1e-9)
        assertEquals(HOUR, ranked.first().timeDiffMs)
    }

    private companion object {
        const val BASE = 1_700_000_000_000L
        const val HOUR = 3_600_000L
    }
}
