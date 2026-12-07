package dev.tubolsillo.app.core.money

import kotlin.test.Test
import kotlin.test.assertEquals

/** Ida y vuelta entre minor units y el texto editable de los repartos. */
class MinorTextTest {

    @Test
    fun `ida y vuelta con dos decimales`() {
        val cases = listOf(0L, 1L, 99L, 100L, 123456L, 123456789L)
        for (minor in cases) {
            val text = MinorText.of(minor, Currency.USD)
            assertEquals(minor, AmountNormalizer.parseMinor(text, Currency.USD), "texto=$text")
        }
    }

    @Test
    fun `ida y vuelta con ocho decimales`() {
        val cases = listOf(0L, 1L, 999L, 1234L, 100_000_000L, 123_456_789_012L)
        for (minor in cases) {
            val text = MinorText.of(minor, Currency.BTC)
            assertEquals(minor, AmountNormalizer.parseMinor(text, Currency.BTC), "texto=$text")
        }
    }
}
