package dev.tubolsillo.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/** El monto se muestra siempre con el formato de la moneda. */
class AmountDisplayTest {

    @Test
    fun `punto decimal escrito por el modelo se lee como coma`() {
        assertEquals("12,50", amountDisplayText("12.5", "USD"))
        assertEquals("12,50", amountDisplayText("12.5", "VES"))
    }

    @Test
    fun `miles y decimales con punto`() {
        assertEquals("1.234,50", amountDisplayText("1234.5", "USD"))
        assertEquals("1.234,50", amountDisplayText("1234.5", "VES"))
    }

    @Test
    fun `miles y decimales con coma`() {
        assertEquals("1.234,50", amountDisplayText("1.234,5", "VES"))
        assertEquals("1.234,50", amountDisplayText("1.234,5", "USD"))
    }

    @Test
    fun `entero sin decimales visibles se completa con ceros`() {
        assertEquals("109.243,00", amountDisplayText("109243", "VES"))
    }

    @Test
    fun `texto vacio se muestra como cero`() {
        assertEquals("0", amountDisplayText("", "USD"))
    }
}
