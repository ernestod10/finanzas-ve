@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.data.source.rates.RatesDto
import dev.tubolsillo.app.domain.model.RateFreshness
import dev.tubolsillo.app.domain.model.RateSource
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Resultado de un refresco de tasas. Las banderas por serie permiten rotular
 * cada tasa con su fuente y fecha reales ("BCV · actualizada hoy 9:02").
 */
data class RatesRefreshResult(
    val dto: RatesDto,
    val bcvFromCache: Boolean,
    val p2pFromCache: Boolean,
    val bcvEffectiveAt: Long,
    val p2pEffectiveAt: Long,
    val bcvStale: Boolean,
    val p2pStale: Boolean,
) {
    val fromCache: Boolean get() = bcvFromCache || p2pFromCache
    val stale: Boolean get() = bcvStale || p2pStale
    val effectiveAt: Long get() = minOf(bcvEffectiveAt, p2pEffectiveAt)
}

/**
 * Resuelve las tasas cuando la fuente primaria falla o llega incompleta.
 *
 * Orden: endpoint (fuente primaria) → último snapshot persistido → último día
 * del histórico guardado. No hay otro endpoint de tasas en la app; el snapshot
 * y el histórico son las fuentes secundarias disponibles. Si ninguna tiene un
 * valor, devuelve null (sin red y sin caché).
 */
object RatesFallback {

    fun resolve(
        primary: RatesDto?,
        snapshot: RatesSnapshot?,
        history: Map<String, Map<String, Double>>,
        nowMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): RatesRefreshResult? {
        val live = primary
        val primaryBcv = live?.bcv_usd_bs?.takeIf { it > 0.0 }
        val primaryP2p = live?.p2p_usdt_ves?.takeIf { it > 0.0 }

        if (live != null && primaryBcv != null && primaryP2p != null) {
            return RatesRefreshResult(
                dto = live,
                bcvFromCache = false,
                p2pFromCache = false,
                bcvEffectiveAt = nowMs,
                p2pEffectiveAt = nowMs,
                bcvStale = false,
                p2pStale = false,
            )
        }

        // Cada serie baja por la cadena de fuentes por separado: si el snapshot
        // tiene el BCV pero no el paralelo, el paralelo se busca en el histórico.
        val snapshotCache = cachedFromSnapshot(snapshot, zone)
        val historyCache = cachedFromHistory(history, zone)
        val bcvCache = snapshotCache?.takeIf { it.bcv != null }
            ?: historyCache?.takeIf { it.bcv != null }
        val p2pCache = snapshotCache?.takeIf { it.p2p != null }
            ?: historyCache?.takeIf { it.p2p != null }
        val bcv = primaryBcv ?: bcvCache?.bcv
        val p2p = primaryP2p ?: p2pCache?.p2p
        if (bcv == null && p2p == null) return null

        val eur = primary?.bcv_eur_bs?.takeIf { it > 0.0 }
            ?: snapshotCache?.eur
            ?: historyCache?.eur
        val bcvCached = primaryBcv == null && bcvCache?.bcv != null
        val p2pCached = primaryP2p == null && p2pCache?.p2p != null
        val bcvEffectiveAt = if (bcvCached && bcvCache != null) bcvCache.bcvUpdatedAt else nowMs
        val p2pEffectiveAt = if (p2pCached && p2pCache != null) p2pCache.p2pUpdatedAt else nowMs
        val bcvStale = bcvCached && bcvCache != null && RateFreshness.isStale(
            nowMs = nowMs,
            updatedAt = bcvCache.bcvUpdatedAt,
            source = RateSource.BCV,
            effectiveDate = bcvCache.bcvEffectiveDate,
            zone = zone,
        )
        val p2pStale = p2pCached && p2pCache != null && RateFreshness.isStale(
            nowMs = nowMs,
            updatedAt = p2pCache.p2pUpdatedAt,
            source = RateSource.PARALLEL,
            zone = zone,
        )

        val dto = RatesDto(
            fecha_fetch = primary?.fecha_fetch,
            fecha_valor_bcv = primary?.fecha_valor_bcv
                ?: bcvCache?.bcvEffectiveDate?.toString(),
            bcv_usd_bs = bcv,
            bcv_eur_bs = eur,
            p2p_usdt_ves = p2p,
            error = primary?.error,
        )
        return RatesRefreshResult(
            dto = dto,
            bcvFromCache = bcvCached,
            p2pFromCache = p2pCached,
            bcvEffectiveAt = bcvEffectiveAt,
            p2pEffectiveAt = p2pEffectiveAt,
            bcvStale = bcvStale,
            p2pStale = p2pStale,
        )
    }

    private fun cachedFromSnapshot(
        snapshot: RatesSnapshot?,
        zone: TimeZone,
    ): CachedRates? {
        if (snapshot == null || snapshot.bcvUsdBs <= 0.0) return null
        return CachedRates(
            bcv = snapshot.bcvUsdBs,
            eur = snapshot.bcvEurBs.takeIf { it > 0.0 },
            p2p = snapshot.p2pUsdtVes.takeIf { it > 0.0 },
            bcvUpdatedAt = snapshot.bcvFetchedAt,
            p2pUpdatedAt = snapshot.p2pFetchedAt,
            bcvEffectiveDate = snapshot.bcvEffectiveDate
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: Instant.fromEpochMilliseconds(snapshot.bcvFetchedAt)
                    .toLocalDateTime(zone).date,
        )
    }

    private fun cachedFromHistory(
        history: Map<String, Map<String, Double>>,
        zone: TimeZone,
    ): CachedRates? {
        val entry = history.entries
            .filter { (_, rates) ->
                (rates["VES"] ?: 0.0) > 0.0 || (rates["USDT"] ?: 0.0) > 0.0
            }
            .maxByOrNull { it.key }
            ?: return null
        val date = runCatching { LocalDate.parse(entry.key) }.getOrNull() ?: return null
        val at = date.atStartOfDayIn(zone).toEpochMilliseconds()
        return CachedRates(
            bcv = entry.value["VES"]?.takeIf { it > 0.0 }?.let { 1.0 / it },
            eur = null,
            p2p = entry.value["USDT"]?.takeIf { it > 0.0 }?.let { 1.0 / it },
            bcvUpdatedAt = at,
            p2pUpdatedAt = at,
            bcvEffectiveDate = date,
        )
    }

    private data class CachedRates(
        val bcv: Double?,
        val eur: Double?,
        val p2p: Double?,
        val bcvUpdatedAt: Long,
        val p2pUpdatedAt: Long,
        val bcvEffectiveDate: LocalDate,
    )
}
