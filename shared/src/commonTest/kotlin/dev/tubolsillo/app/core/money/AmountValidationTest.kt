package dev.tubolsillo.app.core.money

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class AmountValidationTest {

    @Test
    fun `parsea monto es-VE positivo`() {
        assertEquals(123456L, AmountValidation.parsePositive("1.234,56", "VES"))
    }

    @Test
    fun `rechaza cero y negativos`() {
        assertNull(AmountValidation.parsePositive("0", "VES"))
        assertNull(AmountValidation.parsePositive("-25,00", "VES"))
    }

    @Test
    fun `rechaza texto sin numero`() {
        assertNull(AmountValidation.parsePositive("Netflix", "VES"))
    }

    @Test
    fun `dia del mes valido solo entre 1 y 31`() {
        assertTrue(AmountValidation.isValidDayOfMonth("1"))
        assertTrue(AmountValidation.isValidDayOfMonth("31"))
        assertFalse(AmountValidation.isValidDayOfMonth("0"))
        assertFalse(AmountValidation.isValidDayOfMonth("32"))
        assertFalse(AmountValidation.isValidDayOfMonth(""))
    }

    @Test
    fun `mensaje del dia vacio y fuera de rango`() {
        assertEquals("Indica el día del cobro.", AmountValidation.dayOfMonthError(""))
        assertEquals("El día debe estar entre 1 y 31.", AmountValidation.dayOfMonthError("32"))
        assertNull(AmountValidation.dayOfMonthError("15"))
    }
}
