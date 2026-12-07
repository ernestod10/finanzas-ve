package dev.tubolsillo.app.ui.widget

import dev.tubolsillo.app.domain.model.SafeToSpend
import dev.tubolsillo.app.domain.repo.RatesSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetUiTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60L * 1000L

    @Test
    fun `tasas frescas muestran brecha y actualizacion`() {
        val model = WidgetUi.rates(snapshot(p2pFetchedAt = now), now)

        assertTrue(model.hasData)
        assertFalse(model.stale)
        assertEquals("BCV 36,50 · P2P 40,00", model.ratesText)
        assertTrue(model.statusText.contains("Brecha 9,6 %"))
        assertTrue(model.statusText.contains("actualizada"))
        assertFalse(model.statusText.contains("desactualizada"))
    }

    @Test
    fun `tasas viejas se marcan como desactualizadas`() {
        val model = WidgetUi.rates(
            snapshot(p2pFetchedAt = now - 48 * hour),
            now,
        )

        assertTrue(model.stale)
        assertTrue(model.statusText.contains("desactualizada"))
        assertTrue(model.statusText.contains("última conocida"))
    }

    @Test
    fun `sin snapshot el widget de tasas no inventa datos`() {
        val model = WidgetUi.rates(null, now)

        assertFalse(model.hasData)
        assertEquals("BCV — · P2P —", model.ratesText)
        assertEquals("Sin tasas guardadas", model.statusText)
    }

    @Test
    fun `disponible visible muestra monto diario y presupuesto`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = 0.42f,
            budgetLimitUsd = 1_000.0,
            budgetSpentUsd = 420.0,
            showAmounts = true,
            databaseBlocked = false,
        )

        assertFalse(model.hidden)
        assertFalse(model.blocked)
        assertEquals("$ 1.234,50", model.availableText)
        assertEquals("$ 77,15 por día · quedan 16 días", model.detailText)
        assertEquals(42, model.budgetProgressPercent)
        assertEquals("Presupuesto del mes: 42 %", model.budgetText)
    }

    @Test
    fun `disponible rotula el mes en curso`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = 0.42f,
            budgetLimitUsd = 1_000.0,
            budgetSpentUsd = 420.0,
            showAmounts = true,
            databaseBlocked = false,
            monthKey = "2026-07",
        )

        assertEquals("julio 2026", model.monthText)
    }

    @Test
    fun `disponible oculto no revela montos ni progreso`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = 0.42f,
            budgetLimitUsd = 1_000.0,
            budgetSpentUsd = 420.0,
            showAmounts = false,
            databaseBlocked = false,
        )

        assertTrue(model.hidden)
        assertEquals("Oculto", model.availableText)
        assertNull(model.budgetProgressPercent)
        assertFalse(model.hasSafeAmount)
    }

    @Test
    fun `base bloqueada pide abrir la app`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = 0.42f,
            budgetLimitUsd = 1_000.0,
            budgetSpentUsd = 420.0,
            showAmounts = false,
            databaseBlocked = true,
        )

        assertTrue(model.blocked)
        assertEquals("Abre la app", model.availableText)
        assertNull(model.budgetProgressPercent)
    }

    @Test
    fun `presupuesto superado no pasa del cien por ciento`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = 1.2f,
            budgetLimitUsd = 1_000.0,
            budgetSpentUsd = 1_200.0,
            showAmounts = true,
            databaseBlocked = false,
        )

        assertEquals(100, model.budgetProgressPercent)
        assertEquals("Presupuesto superado", model.budgetText)
    }

    @Test
    fun `sin presupuesto no muestra barra`() {
        val model = WidgetUi.safeToSpend(
            safe = safe(),
            budgetProgress = null,
            budgetLimitUsd = null,
            budgetSpentUsd = 0.0,
            showAmounts = true,
            databaseBlocked = false,
        )

        assertNull(model.budgetProgressPercent)
        assertEquals("Sin presupuesto del mes", model.budgetText)
    }

    @Test
    fun `mostrar montos depende del bloqueo salvo eleccion explicita`() {
        assertFalse(WidgetUi.showAmounts(explicit = null, appLockEnabled = true))
        assertTrue(WidgetUi.showAmounts(explicit = null, appLockEnabled = false))
        assertTrue(WidgetUi.showAmounts(explicit = true, appLockEnabled = true))
        assertFalse(WidgetUi.showAmounts(explicit = false, appLockEnabled = false))
    }

    private fun snapshot(p2pFetchedAt: Long): RatesSnapshot = RatesSnapshot(
        bcvUsdBs = 36.5,
        bcvEurBs = 40.0,
        p2pUsdtVes = 40.0,
        fetchedAt = now,
        bcvFetchedAt = now,
        p2pFetchedAt = p2pFetchedAt,
    )

    private fun safe(): SafeToSpend = SafeToSpend(
        freeUsd = 1_234.5,
        perDayUsd = 77.15,
        daysLeft = 16,
        liquidUsd = 2_000.0,
        committedUsd = 765.5,
    )
}
