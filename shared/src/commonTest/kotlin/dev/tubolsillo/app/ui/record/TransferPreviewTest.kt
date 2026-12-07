package dev.tubolsillo.app.ui.record

import dev.tubolsillo.app.core.money.Currency
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class TransferPreviewTest {

    // USD por unidad: 1 USD = 100 Bs.
    private val rates = mapOf("USD" to 1.0, "VES" to 0.01)

    @Test
    fun `convierte de dolares a bolivares`() {
        val converted = TransferPreview.convertMinor(1_000L, Currency.USD, Currency.VES, rates)
        assertEquals(100_000L, converted)
    }

    @Test
    fun `la tasa implicita sale de los dos montos`() {
        val rate = TransferPreview.implicitRate(1_000L, Currency.USD, 100_000L, Currency.VES)
        assertNotNull(rate)
        assertEquals("100,00", TransferPreview.formatRate(rate))
    }

    @Test
    fun `la equivalencia en bolivares usa la tasa configurada`() {
        assertEquals(
            "≈ Bs. 1.234,00",
            TransferPreview.equivalentLine(1_234L, Currency.USD, rates),
        )
    }

    @Test
    fun `la equivalencia en dolares de un monto en bolivares`() {
        assertEquals(
            "≈ $ 12,34",
            TransferPreview.equivalentLine(123_456L, Currency.VES, rates),
        )
    }
}
