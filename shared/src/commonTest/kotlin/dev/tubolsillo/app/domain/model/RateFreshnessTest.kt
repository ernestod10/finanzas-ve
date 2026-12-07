@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RateFreshnessTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int = 9): Long =
        LocalDateTime(year, month, day, hour, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()

    @Test
    fun `la tasa BCV del viernes sigue vigente el lunes`() {
        val friday = at(2026, 12, 4)
        assertFalse(
            RateFreshness.isStale(at(2026, 12, 6, 12), friday, RateSource.BCV, zone = TimeZone.UTC),
            "el domingo no debe marcarse desactualizada",
        )
        assertFalse(
            RateFreshness.isStale(at(2026, 12, 7, 10), friday, RateSource.BCV, zone = TimeZone.UTC),
            "el lunes todavía vale la del viernes",
        )
        assertTrue(
            RateFreshness.isStale(at(2026, 12, 8, 10), friday, RateSource.BCV, zone = TimeZone.UTC),
            "el martes ya está desactualizada",
        )
    }

    @Test
    fun `la tasa BCV de un dia habil vence al segundo dia habil`() {
        val monday = at(2026, 12, 7)
        assertFalse(
            RateFreshness.isStale(at(2026, 12, 8, 10), monday, RateSource.BCV, zone = TimeZone.UTC),
        )
        assertTrue(
            RateFreshness.isStale(at(2026, 12, 9, 10), monday, RateSource.BCV, zone = TimeZone.UTC),
        )
    }

    @Test
    fun `un feriado fijo no cuenta como dia habil`() {
        // 2026-05-01 (viernes) es feriado; del 30 de abril al lunes 4 de mayo
        // queda un solo día hábil (el lunes), así que la tasa sigue vigente.
        val thursday = at(2026, 4, 30)
        val monday = at(2026, 5, 4, 12)
        assertFalse(
            RateFreshness.isStale(monday, thursday, RateSource.BCV, zone = TimeZone.UTC),
        )
        assertTrue(
            RateFreshness.isStale(
                monday, thursday, RateSource.BCV, zone = TimeZone.UTC, holidays = emptySet(),
            ),
        )
    }

    @Test
    fun `el paralelo usa la regla simple de veinticuatro horas`() {
        val now = at(2026, 12, 7, 12)
        assertFalse(
            RateFreshness.isStale(now, at(2026, 12, 6, 13), RateSource.PARALLEL, zone = TimeZone.UTC),
        )
        assertTrue(
            RateFreshness.isStale(now, at(2026, 12, 6, 11), RateSource.PARALLEL, zone = TimeZone.UTC),
        )
    }

    @Test
    fun `sin fecha no hay tasa vigente`() {
        assertTrue(RateFreshness.isStale(at(2026, 12, 7), 0L, RateSource.BCV, zone = TimeZone.UTC))
    }

    @Test
    fun `una fecha valor futura no marca la tasa como desactualizada`() {
        assertFalse(
            RateFreshness.isStale(
                nowMs = at(2026, 12, 7, 10),
                updatedAt = at(2026, 12, 4, 9),
                source = RateSource.BCV,
                effectiveDate = LocalDate(2026, 12, 8),
                zone = TimeZone.UTC,
            ),
        )
    }

    @Test
    fun `cuenta dias habiles salteando fin de semana`() {
        val friday = LocalDate(2026, 12, 4)
        val monday = LocalDate(2026, 12, 7)
        assertEquals(1, RateFreshness.businessDaysBetween(friday, monday, emptySet()))
        assertEquals(
            0,
            RateFreshness.businessDaysBetween(friday, LocalDate(2026, 12, 6), emptySet()),
        )
    }

    @Test
    fun `los feriados del 19 de abril y 24 de junio no son dias habiles`() {
        assertFalse(RateFreshness.isBusinessDay(LocalDate(2027, 4, 19)))
        assertFalse(RateFreshness.isBusinessDay(LocalDate(2027, 6, 24)))
        assertTrue(RateFreshness.isBusinessDay(LocalDate(2027, 4, 20)))
    }
}
