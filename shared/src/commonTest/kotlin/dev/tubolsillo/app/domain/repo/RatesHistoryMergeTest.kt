package dev.tubolsillo.app.domain.repo

import kotlin.test.Test
import kotlin.test.assertEquals

class RatesHistoryMergeTest {

    @Test
    fun `fusiona el dia sin borrar la serie que ya estaba`() {
        val prior = mapOf("2026-12-07" to mapOf("VES" to 0.01))
        val merged = mergeRateHistoryDay(prior, "2026-12-07", mapOf("USDT" to 0.005))
        assertEquals(
            mapOf("VES" to 0.01, "USDT" to 0.005),
            merged.getValue("2026-12-07"),
        )
    }

    @Test
    fun `el valor nuevo pisa solo su propia moneda`() {
        val prior = mapOf("2026-12-07" to mapOf("VES" to 0.01, "USDT" to 0.005))
        val merged = mergeRateHistoryDay(prior, "2026-12-07", mapOf("VES" to 0.02))
        assertEquals(0.02, merged.getValue("2026-12-07").getValue("VES"))
        assertEquals(0.005, merged.getValue("2026-12-07").getValue("USDT"))
    }

    @Test
    fun `agrega un dia nuevo sin tocar los anteriores`() {
        val prior = mapOf("2026-12-06" to mapOf("VES" to 0.01))
        val merged = mergeRateHistoryDay(prior, "2026-12-07", mapOf("VES" to 0.02))
        assertEquals(0.01, merged.getValue("2026-12-06").getValue("VES"))
        assertEquals(0.02, merged.getValue("2026-12-07").getValue("VES"))
    }
}
