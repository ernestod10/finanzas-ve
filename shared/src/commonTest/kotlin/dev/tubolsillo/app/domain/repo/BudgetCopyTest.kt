package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.entity.BudgetEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BudgetCopyTest {

    @Test
    fun `copia los limites del mes anterior que faltan en el actual`() {
        val all = listOf(
            BudgetEntity(id = 1, month = "2026-12", tagName = "Comida", limitMinor = 15_000, currency = "USD"),
            BudgetEntity(id = 2, month = "2026-12", tagName = "Transporte", limitMinor = 5_000, currency = "USD"),
            BudgetEntity(id = 3, month = "2027-01", tagName = "Comida", limitMinor = 20_000, currency = "USD"),
            BudgetEntity(id = 4, month = "2026-11", tagName = "Ocio", limitMinor = 3_000, currency = "VES"),
        )
        val copies = budgetsToCopy(all, "2027-01")
        assertEquals(1, copies.size)
        assertEquals("Transporte", copies.single().tagName)
        assertEquals("2027-01", copies.single().month)
        assertEquals(0L, copies.single().id)
        assertEquals(5_000L, copies.single().limitMinor)
    }

    @Test
    fun `sin presupuestos del mes anterior no copia nada`() {
        val all = listOf(
            BudgetEntity(id = 1, month = "2026-11", tagName = "Comida", limitMinor = 15_000, currency = "USD"),
        )
        assertTrue(budgetsToCopy(all, "2027-01").isEmpty())
    }

    @Test
    fun `el silencio de una categoria se limpia al cambiar de mes`() {
        val before = updateBudgetMutedKeys(emptySet(), "2026-12", "Comida", muted = true)
        assertEquals(setOf("2026-12:mute:Comida"), before)
        val sameMonth = updateBudgetMutedKeys(before, "2026-12", "Transporte", muted = true)
        assertEquals(setOf("2026-12:mute:Comida", "2026-12:mute:Transporte"), sameMonth)
        val nextMonth = updateBudgetMutedKeys(sameMonth, "2027-01", "Ocio", muted = true)
        assertEquals(setOf("2027-01:mute:Ocio"), nextMonth)
        assertTrue(updateBudgetMutedKeys(nextMonth, "2027-01", "Ocio", muted = false).isEmpty())
    }
}
