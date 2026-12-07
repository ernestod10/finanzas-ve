package dev.tubolsillo.app.domain.usecase

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExchangeGapTest {

    private val today = LocalDate(2026, 12, 7)

    private fun mapOfDays(vararg entries: Pair<LocalDate, Double>): Map<LocalDate, Double> =
        entries.toMap()

    @Test
    fun `brecha con ambas tasas del mismo dia`() {
        val gap = ExchangeGap.summary(
            officialByDay = mapOfDays(today to 100.0),
            parallelByDay = mapOfDays(today to 134.0),
            today = today,
        )
        assertEquals(34.0, gap.current!!.percent, 0.001)
        assertEquals(today, gap.current!!.date)
    }

    @Test
    fun `sin tasas no hay brecha`() {
        val gap = ExchangeGap.summary(emptyMap(), emptyMap(), today)
        assertTrue(gap.isEmpty)
        assertNull(gap.current)
        assertTrue(gap.series.isEmpty())
        assertNull(gap.change7Days)
        assertNull(gap.change30Days)
    }

    @Test
    fun `faltando un dia usa la mas cercana dentro de tres dias`() {
        val gap = ExchangeGap.summary(
            officialByDay = mapOfDays(today.minusDays(2) to 100.0),
            parallelByDay = mapOfDays(today.minusDays(1) to 120.0),
            today = today,
        )
        assertEquals(20.0, gap.current!!.percent, 0.001)
    }

    @Test
    fun `fuera de tres dias no hay brecha`() {
        val gap = ExchangeGap.summary(
            officialByDay = mapOfDays(today.minusDays(4) to 100.0),
            parallelByDay = mapOfDays(today to 120.0),
            today = today,
        )
        assertNull(gap.current)
    }

    @Test
    fun `en empate prefiere la fecha anterior`() {
        val before = today.minusDays(1)
        val after = today.plusDays(1)
        val gap = ExchangeGap.summary(
            officialByDay = mapOfDays(before to 100.0, after to 200.0),
            parallelByDay = mapOfDays(today to 120.0),
            today = today,
        )
        assertEquals(20.0, gap.current!!.percent, 0.001)
    }

    @Test
    fun `variacion contra siete y treinta dias`() {
        val official = mapOfDays(
            today to 100.0,
            today.minusDays(7) to 100.0,
            today.minusDays(30) to 100.0,
        )
        val parallel = mapOfDays(
            today to 140.0,
            today.minusDays(7) to 130.0,
            today.minusDays(30) to 150.0,
        )
        val gap = ExchangeGap.summary(official, parallel, today)
        assertEquals(10.0, gap.change7Days!!, 0.001)
        assertEquals(-10.0, gap.change30Days!!, 0.001)
    }

    @Test
    fun `la serie cubre los ultimos treinta dias con dato`() {
        val official = (0 until 30).associate { today.minusDays(it.toLong()) to 100.0 }
        val parallel = (0 until 30).associate { today.minusDays(it.toLong()) to 140.0 }
        val gap = ExchangeGap.summary(official, parallel, today)
        assertEquals(30, gap.series.size)
        assertEquals(today.minusDays(29), gap.series.first().date)
        assertEquals(today, gap.series.last().date)
    }

    private fun LocalDate.minusDays(days: Long): LocalDate =
        kotlinx.datetime.LocalDate.fromEpochDays(toEpochDays() - days)

    private fun LocalDate.plusDays(days: Long): LocalDate =
        kotlinx.datetime.LocalDate.fromEpochDays(toEpochDays() + days)
}
