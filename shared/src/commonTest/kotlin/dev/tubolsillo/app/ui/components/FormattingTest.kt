package dev.tubolsillo.app.ui.components

import kotlin.test.Test
import dev.tubolsillo.app.core.money.MoneyFormatter
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FormattingTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `limites de tiempo relativo`() {
        assertEquals("hace menos de un minuto", relativeTime(now - 30_000, now))
        assertEquals("hace menos de un minuto", relativeTime(now + 10_000, now))
        assertEquals("hace 1 minuto", relativeTime(now - 60_000, now))
        assertEquals("hace 2 minutos", relativeTime(now - 120_000, now))
        assertEquals("hace 1 hora", relativeTime(now - 3_600_000, now))
        assertEquals("hace 2 horas", relativeTime(now - 7_200_000, now))
        assertEquals("hace 1 día", relativeTime(now - 86_400_000, now))
        assertEquals("hace 2 días", relativeTime(now - 2 * 86_400_000, now))
        assertEquals("hace 29 días", relativeTime(now - 29L * 86_400_000, now))
        val old = now - 30L * 86_400_000
        assertEquals("el " + formatDate(old), relativeTime(old, now))
    }

    @Test
    fun `tasas en bolivares de cuatro cifras se formatean completas`() {
        val first = MoneyFormatter.formatMinor(101_358L, "VES")
        val second = MoneyFormatter.formatMinor(106_021L, "VES")
        assertEquals("Bs. 1.013,58", first)
        assertEquals("Bs. 1.060,21", second)
        assertTrue(first.isNotBlank() && second.isNotBlank())
    }
}
