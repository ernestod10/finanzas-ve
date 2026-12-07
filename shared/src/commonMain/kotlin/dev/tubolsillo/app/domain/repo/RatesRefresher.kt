package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.data.source.rates.RatesApi
import dev.tubolsillo.app.data.source.rates.RatesDto
import dev.tubolsillo.app.domain.model.RateSource
import dev.tubolsillo.app.domain.usecase.RateProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Trae las referencias del endpoint (BCV dólar/euro y P2P USDT), las persiste
 * y aplica la que el usuario eligió para valorar el patrimonio.
 *
 * Vive fuera del ViewModel de Tasas para que la app pueda refrescar al abrir
 * sin depender de que esa pantalla se haya visitado. El snapshot persistido es
 * lo que Inicio muestra en "Tasas de hoy": valores reales de BCV/P2P, no la
 * tasa convertida que usa el total.
 *
 * Si el endpoint falla o devuelve datos incompletos, [RatesFallback] completa
 * con el último snapshot y, si no hay, con el último día del histórico. El
 * resultado indica qué serie vino de caché y si está desactualizada.
 */
class RatesRefresher(
    private val ratesApi: RatesApi,
    private val rateProvider: RateProvider,
    private val settings: RatesStore,
    private val syncHealth: SyncHealthRepository,
    private val widgetUpdater: WidgetUpdater = NoOpWidgetUpdater,
) {

    /** Serializa el worker, el arranque de la app y el botón de la UI. */
    private val refreshMutex = Mutex()

    /** Fuente persistida, leída de DataStore (no del `.value` del StateFlow). */
    suspend fun currentRateSource(): String = settings.currentRateSource()

    /** Compatibilidad: devuelve sólo los valores, sin metadatos de vigencia. */
    suspend fun refresh(source: String? = null): RatesDto? =
        refreshDetailed(source)?.dto

    /**
     * Fetches, persiste lo que llegó en vivo y resuelve el resto con la última
     * tasa guardada. Null sólo cuando no hay red y tampoco hay caché.
     */
    suspend fun refreshDetailed(source: String? = null): RatesRefreshResult? =
        refreshMutex.withLock { refreshDetailedLocked(source) }

    private suspend fun refreshDetailedLocked(sourceOverride: String?): RatesRefreshResult? {
        val source = sourceOverride ?: settings.currentRateSource()
        val healthSource = SyncHealthSources.RATES
        syncHealth.recordAttempt(healthSource)
        var failure: String? = null
        val primary = try {
            ratesApi.fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "No se pudieron actualizar las tasas."
            null
        }

        val now = nowMillis()
        val result = RatesFallback.resolve(
            primary = primary,
            snapshot = settings.currentRatesSnapshot(),
            history = settings.ratesHistory.value,
            nowMs = now,
        )
        if (result == null) {
            syncHealth.recordFailure(
                healthSource,
                failure ?: "No hay tasa disponible ni guardada.",
            )
            return null
        }

        val live = primary
        val liveBcv = live?.bcv_usd_bs?.takeIf { it > 0.0 }
        val liveP2p = live?.p2p_usdt_ves?.takeIf { it > 0.0 }
        if (live != null && (liveBcv != null || liveP2p != null)) {
            settings.setRatesSnapshot(
                live.bcv_usd_bs,
                live.bcv_eur_bs,
                live.p2p_usdt_ves,
                live.fecha_valor_bcv,
                bcvFetchedAt = now,
                p2pFetchedAt = now,
            )

            // Histórico del día (USD por unidad), para que la serie de saldo de
            // ese día use la tasa de ese día y no la de hoy.
            val historyRates = buildMap {
                liveBcv?.let { put("VES", 1.0 / it) }
                liveP2p?.let { put("USDT", 1.0 / it) }
            }
            if (historyRates.isNotEmpty()) settings.recordRatesHistory(historyRates)

            // Cruce EUR→USD (usd/eur del BCV), que es lo que guarda RateProvider.
            val usd = live.bcv_usd_bs
            val eur = live.bcv_eur_bs
            if (usd != null && eur != null && usd > 0.0 && eur > 0.0) {
                rateProvider.setRate("EUR", usd / eur, RateSource.BCV)
            }
        }

        // Se aplica siempre el DTO resuelto (incluye lo que vino de caché), para
        // que la fuente elegida también rija cuando no hay red.
        applySelectedSource(source, result.dto)

        if (result.fromCache) {
            syncHealth.recordFailure(
                healthSource,
                failure ?: "Datos incompletos: se usó la última tasa guardada.",
            )
        } else {
            syncHealth.recordSuccess(healthSource)
        }
        runCatching { widgetUpdater.refresh() }
        return result
    }

    /**
     * Refresca al abrir la app solo si el último snapshot es viejo o no existe.
     * Evita un request por cada arranque sin dejar las tasas congeladas.
     */
    suspend fun refreshIfStale(maxAgeMs: Long = DEFAULT_STALE_MS): RatesDto? =
        refreshMutex.withLock {
            if (isFresh(maxAgeMs)) null else refreshDetailedLocked(null)?.dto
        }

    /**
     * Igual que [refreshIfStale], pero devuelve el resultado detallado. Si el
     * snapshot es reciente no hace request: resuelve con lo guardado.
     */
    suspend fun refreshIfStaleDetailed(maxAgeMs: Long = DEFAULT_STALE_MS): RatesRefreshResult? =
        refreshMutex.withLock {
            if (isFresh(maxAgeMs)) {
                RatesFallback.resolve(
                    primary = null,
                    snapshot = settings.currentRatesSnapshot(),
                    history = settings.ratesHistory.value,
                    nowMs = nowMillis(),
                )
            } else {
                refreshDetailedLocked(null)
            }
        }

    private suspend fun isFresh(maxAgeMs: Long): Boolean {
        val snapshot = settings.currentRatesSnapshot() ?: return false
        val age = nowMillis() - snapshot.fetchedAt
        return age in 0 until maxAgeMs
    }

    private suspend fun applySelectedSource(source: String, dto: RatesDto) {
        // La tasa con la que se valora el patrimonio respeta la fuente elegida;
        // en MANUAL no se pisa lo que el usuario cargó a mano.
        if (source == "MANUAL") return
        val bsPerUsd = when (source) {
            "P2P" -> dto.p2p_usdt_ves
            "EUR_BCV" -> dto.bcv_eur_bs
            else -> dto.bcv_usd_bs
        }
        if (bsPerUsd != null && bsPerUsd > 0.0) {
            rateProvider.setRate(
                "VES",
                1.0 / bsPerUsd,
                if (source == "P2P") RateSource.PARALLEL else RateSource.BCV,
            )
        }
    }

    private companion object {
        const val DEFAULT_STALE_MS = 6 * 60 * 60 * 1000L
    }
}
