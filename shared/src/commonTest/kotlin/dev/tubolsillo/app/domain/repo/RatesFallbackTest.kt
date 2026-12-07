@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.data.source.rates.RatesDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RatesFallbackTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int = 9): Long =
        LocalDateTime(year, month, day, hour, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()

    private val now = at(2026, 12, 7, 12) // lunes

    private fun live(bcv: Double? = 100.0, p2p: Double? = 140.0) = RatesDto(
        fecha_valor_bcv = "2026-12-07",
        bcv_usd_bs = bcv,
        bcv_eur_bs = 110.0,
        p2p_usdt_ves = p2p,
    )

    private fun snapshot(
        bcv: Double = 100.0,
        p2p: Double = 140.0,
        bcvAt: Long = now,
        p2pAt: Long = now,
        bcvEffectiveDate: String = "2026-12-07",
    ) = RatesSnapshot(
        bcvUsdBs = bcv,
        bcvEurBs = 110.0,
        p2pUsdtVes = p2p,
        fetchedAt = maxOf(bcvAt, p2pAt),
        bcvEffectiveDate = bcvEffectiveDate,
        bcvFetchedAt = bcvAt,
        p2pFetchedAt = p2pAt,
    )

    @Test
    fun `con la fuente primaria completa no se usa cache`() {
        val result = RatesFallback.resolve(live(), snapshot(), emptyMap(), now, TimeZone.UTC)
        assertNotNull(result)
        assertFalse(result.fromCache)
        assertFalse(result.stale)
        assertEquals(100.0, result.dto.bcv_usd_bs)
        assertEquals(140.0, result.dto.p2p_usdt_ves)
        assertEquals(now, result.bcvEffectiveAt)
    }

    @Test
    fun `sin red usa el ultimo snapshot`() {
        val result = RatesFallback.resolve(null, snapshot(), emptyMap(), now, TimeZone.UTC)
        assertNotNull(result)
        assertTrue(result.fromCache)
        assertTrue(result.bcvFromCache)
        assertTrue(result.p2pFromCache)
        assertFalse(result.stale)
        assertEquals(100.0, result.dto.bcv_usd_bs)
        assertEquals(140.0, result.dto.p2p_usdt_ves)
    }

    @Test
    fun `sin red y con snapshot viejo marca desactualizada`() {
        val thursday = at(2026, 12, 3, 9)
        val result = RatesFallback.resolve(
            null,
            snapshot(bcvAt = thursday, p2pAt = thursday, bcvEffectiveDate = "2026-12-03"),
            emptyMap(),
            now,
            TimeZone.UTC,
        )
        assertNotNull(result)
        assertTrue(result.stale)
        assertTrue(result.p2pStale)
        assertTrue(result.bcvStale)
    }

    @Test
    fun `el BCV del viernes no queda viejo el lunes`() {
        val friday = at(2026, 12, 4, 9)
        val result = RatesFallback.resolve(
            null,
            snapshot(
                bcvAt = friday,
                p2pAt = at(2026, 12, 7, 9),
                bcvEffectiveDate = "2026-12-04",
            ),
            emptyMap(),
            now,
            TimeZone.UTC,
        )
        assertNotNull(result)
        assertFalse(result.bcvStale)
        assertFalse(result.stale)
    }

    @Test
    fun `sin snapshot usa el ultimo dia del historico`() {
        val history = mapOf(
            "2026-12-05" to mapOf("VES" to 0.01, "USDT" to 0.005),
            "2026-12-06" to mapOf("VES" to 0.02, "USDT" to 0.005),
        )
        val result = RatesFallback.resolve(null, null, history, now, TimeZone.UTC)
        assertNotNull(result)
        assertTrue(result.fromCache)
        assertEquals(50.0, result.dto.bcv_usd_bs!!, 0.001)
        assertEquals(200.0, result.dto.p2p_usdt_ves!!, 0.001)
        assertEquals(
            LocalDate(2026, 12, 6).toEpochDays() * 86_400_000L,
            result.bcvEffectiveAt,
        )
    }

    @Test
    fun `sin red y sin cache no hay resultado`() {
        assertNull(RatesFallback.resolve(null, null, emptyMap(), now, TimeZone.UTC))
    }

    @Test
    fun `si la primaria llega incompleta completa con el snapshot`() {
        val result = RatesFallback.resolve(
            live(p2p = null), snapshot(p2p = 141.0), emptyMap(), now, TimeZone.UTC,
        )
        assertNotNull(result)
        assertFalse(result.bcvFromCache)
        assertTrue(result.p2pFromCache)
        assertEquals(100.0, result.dto.bcv_usd_bs)
        assertEquals(141.0, result.dto.p2p_usdt_ves)
    }

    @Test
    fun `el snapshot gana al historico`() {
        val history = mapOf("2026-12-06" to mapOf("VES" to 0.01, "USDT" to 0.005))
        val result = RatesFallback.resolve(null, snapshot(p2p = 130.0), history, now, TimeZone.UTC)
        assertNotNull(result)
        assertEquals(130.0, result.dto.p2p_usdt_ves)
    }

    @Test
    fun `cada serie cae a la fuente siguiente por separado`() {
        val history = mapOf("2026-12-06" to mapOf("USDT" to 0.005))
        val result = RatesFallback.resolve(null, snapshot(p2p = 0.0), history, now, TimeZone.UTC)
        assertNotNull(result)
        assertEquals(100.0, result.dto.bcv_usd_bs)
        assertEquals(200.0, result.dto.p2p_usdt_ves)
        assertTrue(result.bcvFromCache)
        assertTrue(result.p2pFromCache)
    }
}
