package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.time.MonthBuckets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SavingsTest {

    private val dayMs = 86_400_000L

    private fun goal(id: Long, target: Long, deadline: Long? = null, active: Boolean = true) =
        SavingsGoalEntity(
            id = id,
            name = "Meta $id",
            targetMinor = target,
            currency = "USD",
            deadlineAt = deadline,
            isActive = active,
            createdAt = 0,
        )

    private fun contribution(goalId: Long, amount: Long) = SavingsContributionEntity(
        goalId = goalId,
        amountMinor = amount,
        contributedAt = 0,
    )

    @Test
    fun `el avance es la suma de los aportes`() {
        val views = SavingsBuilder.build(
            listOf(goal(1, 100_000)),
            listOf(contribution(1, 30_000), contribution(1, 20_000)),
        )
        val view = views.single()
        assertEquals(50_000, view.savedMinor)
        assertEquals(50_000, view.remainingMinor)
        assertEquals(0.5f, view.progress)
    }

    @Test
    fun `cuanto apartar por mes segun la fecha limite`() {
        val now = 1_000_000_000_000L
        // Faltan 120.000 en 4 meses (120 días)
        val view = SavingsBuilder.build(
            listOf(goal(1, 200_000, deadline = now + 120 * dayMs)),
            listOf(contribution(1, 80_000)),
        ).single()
        assertEquals(30_000L, view.perMonthNeeded(now))
    }

    @Test
    fun `sin fecha no hay cuota mensual y una meta cumplida no pide nada`() {
        val now = 1_000_000_000_000L
        val sinFecha = SavingsBuilder.build(listOf(goal(1, 100_000)), emptyList()).single()
        assertEquals(null, sinFecha.perMonthNeeded(now))

        val cumplida = SavingsBuilder.build(
            listOf(goal(2, 100_000, deadline = now + 30 * dayMs)),
            listOf(contribution(2, 120_000)),
        ).single()
        assertTrue(cumplida.isComplete)
        assertEquals(0L, cumplida.perMonthNeeded(now))
        assertEquals(0L, cumplida.remainingMinor)
    }

    @Test
    fun `los objetivos archivados no se muestran`() {
        val views = SavingsBuilder.build(
            listOf(goal(1, 100_000, active = false), goal(2, 100_000)),
            emptyList(),
        )
        assertEquals(1, views.size)
        assertEquals(2L, views.single().id)
    }

    @Test
    fun `la sugerencia mensual redondea hacia arriba con fecha limite`() {
        val now = 1_000_000_000_000L
        val view = SavingsBuilder.build(
            listOf(goal(1, 200_000, deadline = now + 90 * dayMs)),
            listOf(contribution(1, 100_000)),
        ).single()
        // Faltan 100.000 en 3 meses: 33.333,34 → 33.334 minor (centavos).
        assertEquals(33_334L, view.suggestedPerMonth(now))
    }

    @Test
    fun `sin fecha la sugerencia reparte en seis meses`() {
        val now = 1_000_000_000_000L
        val view = SavingsBuilder.build(
            listOf(goal(1, 60_000)),
            emptyList(),
        ).single()
        assertEquals(10_000L, view.suggestedPerMonth(now))
    }

    @Test
    fun `meta completa y fecha vencida tienen estado propio`() {
        val now = 1_000_000_000_000L
        val complete = SavingsBuilder.build(
            listOf(goal(1, 100_000, deadline = now + 30 * dayMs)),
            listOf(contribution(1, 100_000)),
        ).single()
        assertTrue(complete.isComplete)
        assertEquals(0L, complete.suggestedPerMonth(now))

        val overdue = SavingsBuilder.build(
            listOf(goal(2, 100_000, deadline = now - dayMs)),
            listOf(contribution(2, 40_000)),
        ).single()
        assertTrue(overdue.isOverdue(now))
        assertEquals(null, overdue.suggestedPerMonth(now))
    }

    @Test
    fun `el aporte automatico solo vence el dia configurado y una vez por mes`() {
        val dueDay = MonthBuckets.dateIn("2026-12", 15)
        val before = MonthBuckets.dateIn("2026-12", 10)
        val after = MonthBuckets.dateIn("2026-12", 20)
        val config = SavingsAutoContribution(
            goalId = 1,
            amountMinor = 10_000,
            currency = "USD",
            dayOfMonth = 15,
            accountId = 3,
        )
        assertFalse(config.isDue(before))
        assertTrue(config.isDue(after))
        assertFalse(config.copy(lastAppliedMonth = "2026-12").isDue(after))
        // Próximo aporte: este mes si aún no llega el día, hoy si ya toca,
        // y el mes siguiente si este mes ya se aplicó.
        assertEquals(dueDay, config.nextContributionAt(before))
        assertEquals(MonthBuckets.startOfDay(after), config.nextContributionAt(after))
        assertEquals(
            MonthBuckets.dateIn("2027-01", 15),
            config.copy(lastAppliedMonth = "2026-12").nextContributionAt(after),
        )
    }
}
