package dev.tubolsillo.app.domain.reminders

import dev.tubolsillo.app.domain.model.BudgetLevel
import dev.tubolsillo.app.domain.model.TagBudgetView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BudgetAlertsTest {

    private fun row(
        tag: String = "Comida",
        spent: Double,
        limit: Double?,
        limitMinor: Long? = (limit?.times(100))?.toLong(),
        currency: String? = "USD",
    ) = TagBudgetView(
        tagName = tag,
        limitUsd = limit,
        spentUsd = spent,
        limitMinor = limitMinor,
        limitCurrency = currency,
    )

    @Test
    fun `avisa WARN una sola vez por categoria y mes`() {
        val rows = listOf(row(spent = 1234.0, limit = 1500.0, currency = "VES", limitMinor = 150_000))
        val first = BudgetAlerts.decide("2026-12", rows, mapOf("Comida" to 7L), emptySet())
        assertEquals(1, first.size)
        assertEquals(BudgetLevel.WARN, first.first().level)
        assertEquals("2026-12:7:WARN", first.first().key)

        val second = BudgetAlerts.decide(
            "2026-12", rows, mapOf("Comida" to 7L), setOf(first.first().key),
        )
        assertTrue(second.isEmpty())
    }

    @Test
    fun `pasar de WARN a OVER avisa de nuevo`() {
        val over = row(spent = 1512.30, limit = 1500.0)
        val alerts = BudgetAlerts.decide(
            "2026-12", listOf(over), mapOf("Comida" to 7L), setOf("2026-12:7:WARN"),
        )
        assertEquals(1, alerts.size)
        assertEquals(BudgetLevel.OVER, alerts.first().level)
        assertEquals("2026-12:7:OVER", alerts.first().key)
    }

    @Test
    fun `OVER no se repite`() {
        val over = row(spent = 1600.0, limit = 1500.0)
        val alerts = BudgetAlerts.decide(
            "2026-12", listOf(over), mapOf("Comida" to 7L), setOf("2026-12:7:OVER"),
        )
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `bajar de nivel no avisa`() {
        val warn = row(spent = 1200.0, limit = 1500.0)
        val alerts = BudgetAlerts.decide(
            "2026-12", listOf(warn), mapOf("Comida" to 7L), setOf("2026-12:7:OVER"),
        )
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `el cambio de mes no lo silencia el mes anterior`() {
        val rows = listOf(row(spent = 1234.0, limit = 1500.0))
        val alerts = BudgetAlerts.decide(
            "2027-01", rows, mapOf("Comida" to 7L), setOf("2026-12:7:WARN"),
        )
        assertEquals(1, alerts.size)
        assertEquals("2027-01:7:WARN", alerts.first().key)
    }

    @Test
    fun `sin limite no hay aviso`() {
        val rows = listOf(row(spent = 900.0, limit = null, limitMinor = null, currency = null))
        assertTrue(BudgetAlerts.decide("2026-12", rows, emptyMap(), emptySet()).isEmpty())
    }

    @Test
    fun `la etiqueta sin categoria usa su nombre en la clave`() {
        val rows = listOf(row(tag = "Mascotas", spent = 90.0, limit = 100.0))
        val alerts = BudgetAlerts.decide("2026-12", rows, emptyMap(), emptySet())
        assertEquals("2026-12:tag:Mascotas:WARN", alerts.first().key)
    }

    @Test
    fun `el aviso WARN usa la moneda con que se cargo el limite`() {
        val rows = listOf(
            row(spent = 1234.0, limit = 1500.0, currency = "VES", limitMinor = 150_000),
        )
        val alert = BudgetAlerts.decide("2026-12", rows, mapOf("Comida" to 7L), emptySet()).first()
        assertEquals(
            "Comida: llevas el 82 % del presupuesto (Bs. 1.234 de 1.500)",
            alert.message,
        )
    }

    @Test
    fun `el aviso OVER muestra cuanto se paso`() {
        val rows = listOf(row(spent = 1512.30, limit = 1500.0, currency = "USD"))
        val alert = BudgetAlerts.decide("2026-12", rows, mapOf("Comida" to 7L), emptySet()).first()
        assertEquals(
            "Comida: te pasaste del presupuesto por $ 12,30",
            alert.message,
        )
    }

    @Test
    fun `silenciar una categoria omite sus avisos solo por ese mes`() {
        val rows = listOf(row(spent = 1234.0, limit = 1500.0))
        val muted = setOf(BudgetAlerts.muteKey("2026-12", "Comida"))
        assertEquals("2026-12:mute:Comida", muted.first())
        assertTrue(
            BudgetAlerts.decide("2026-12", rows, mapOf("Comida" to 7L), emptySet(), muted).isEmpty(),
        )
        val nextMonth = BudgetAlerts.decide(
            "2027-01", rows, mapOf("Comida" to 7L), emptySet(), muted,
        )
        assertEquals(1, nextMonth.size)
        assertEquals("2027-01:7:WARN", nextMonth.first().key)
    }

    @Test
    fun `una categoria silenciada no entra en las claves actuales`() {
        val rows = listOf(row(spent = 1600.0, limit = 1500.0))
        val muted = setOf(BudgetAlerts.muteKey("2026-12", "Comida"))
        assertTrue(
            BudgetAlerts.currentKeys("2026-12", rows, mapOf("Comida" to 7L), muted).isEmpty(),
        )
        assertEquals(
            setOf("2026-12:7:OVER"),
            BudgetAlerts.currentKeys("2026-12", rows, mapOf("Comida" to 7L)),
        )
    }
}
