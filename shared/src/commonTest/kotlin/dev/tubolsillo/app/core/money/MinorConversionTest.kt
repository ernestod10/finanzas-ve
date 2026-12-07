package dev.tubolsillo.app.core.money

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

class MinorConversionTest {

    private val rates = mapOf("VES" to 0.025, "EUR" to 1.1)

    @Test
    fun `misma moneda no cambia`() {
        assertEquals(1234L, MinorConversion.convert(1234L, "USD", "USD", rates))
    }

    @Test
    fun `USD a bolivares usa la tasa del dia`() {
        // 10,00 USD a 40 Bs por dólar = 400,00 Bs
        assertEquals(40000L, MinorConversion.convert(1000L, "USD", "VES", rates))
    }

    @Test
    fun `bolivares a USD`() {
        // 400,00 Bs a 40 Bs por dólar = 10,00 USD
        assertEquals(1000L, MinorConversion.convert(40000L, "VES", "USD", rates))
    }

    @Test
    fun `Euro usa su propia tasa`() {
        assertEquals(11000L, MinorConversion.convert(10000L, "EUR", "USD", rates))
    }

    @Test
    fun `sin tasa devuelve null`() {
        assertNull(MinorConversion.convert(1000L, "USD", "GBP", rates))
    }
}
