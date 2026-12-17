package dev.tubolsillo.app.ui.home

import dev.tubolsillo.app.core.money.MoneyFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RateTileFormatTest {

    @Test
    fun `el numero de la tasa se separa del simbolo`() {
        val cases = listOf(
            93_955L to "939,55",
            101_358L to "1.013,58",
            106_021L to "1.060,21",
            1_234_567L to "12.345,67",
        )
        cases.forEach { (minor, expected) ->
            val parts = rateTileParts(MoneyFormatter.formatMinor(minor, "VES"))
            assertEquals("Bs.", parts.symbol)
            assertEquals(expected, parts.number)
        }
    }

    @Test
    fun `un guion queda como numero sin simbolo`() {
        val parts = rateTileParts("—")
        assertNull(parts.symbol)
        assertEquals("—", parts.number)
    }
}
