package dev.tubolsillo.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.RateSource
import dev.tubolsillo.app.domain.repo.RatesRefreshResult
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.ExchangeGap
import dev.tubolsillo.app.domain.usecase.ExchangeGapSummary
import dev.tubolsillo.app.domain.usecase.RateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Editor de tasas: la fuente (BCV/P2P/Manual) se elige en dropdown y se
 *  aplica con el botón "Actualizar tasa". */
class RatesViewModel(
    private val rateProvider: RateProvider,
    private val settingsRepository: SettingsRepository,
    private val ratesRefresher: dev.tubolsillo.app.domain.repo.RatesRefresher,
) : ViewModel() {

    /** Bolívares por dólar (lo que el usuario entiende). */
    val vesPerDollar: StateFlow<Double> = rateProvider.ratesState
        .map { rates -> 1.0 / (rates["VES"] ?: 1.0) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            1.0 / (rateProvider.ratesState.value["VES"] ?: 1.0),
        )

    /** Fuente seleccionada: BCV | P2P | MANUAL. */
    val rateSource: StateFlow<String> = settingsRepository.rateSource

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    /** El último mensaje es un error, para pintarlo en rojo. */
    private val _statusError = MutableStateFlow(false)
    val statusError: StateFlow<Boolean> = _statusError

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _lastFetch = MutableStateFlow<dev.tubolsillo.app.data.source.rates.RatesDto?>(null)
    val lastFetch: StateFlow<dev.tubolsillo.app.data.source.rates.RatesDto?> = _lastFetch

    /** Último refresco con la fuente y fecha efectiva de cada tasa. */
    private val _lastResult = MutableStateFlow<RatesRefreshResult?>(null)
    val lastResult: StateFlow<RatesRefreshResult?> = _lastResult

    /** Sin red ni caché: la única salida es fijar una tasa manual. */
    private val _offerManual = MutableStateFlow(false)
    val offerManual: StateFlow<Boolean> = _offerManual

    /** Brecha BCV vs paralelo de los últimos 30 días. */
    val exchangeGap: StateFlow<ExchangeGapSummary> =
        combine(settingsRepository.ratesHistory, settingsRepository.ratesSnapshot) { history, snapshot ->
            buildGap(history, snapshot)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            buildGap(settingsRepository.ratesHistory.value, settingsRepository.ratesSnapshot.value),
        )

    init {
        viewModelScope.launch { loadInitial() }
    }

    /**
     * Carga inicial: si hay un snapshot de menos de 6 h no se pide red; se
     * muestran las referencias guardadas. Con fuente MANUAL nunca se pisa la
     * tasa del usuario (el refresco lo garantiza).
     */
    private suspend fun loadInitial() {
        _busy.value = true
        _statusError.value = false
        try {
            val result = ratesRefresher.refreshIfStaleDetailed()
            if (result == null) {
                if (ratesRefresher.currentRateSource() != "MANUAL") {
                    _offerManual.value = true
                    _statusError.value = true
                    _status.value = "No se pudieron obtener las tasas y no hay ninguna guardada. " +
                        "Fija una tasa manual."
                }
                return
            }
            _lastResult.value = result
            _lastFetch.value = result.dto
            _offerManual.value = false
            if (result.fromCache && result.stale) {
                _status.value = "Sin conexión. Se muestran tasas guardadas, algunas desactualizadas."
            } else if (!result.fromCache) {
                _status.value = "Tasas actualizadas."
            }
        } finally {
            _busy.value = false
        }
    }

    /** Cambia la fuente elegida y si no es manual refresca de inmediato. */
    fun selectSource(source: String) {
        viewModelScope.launch {
            settingsRepository.setRateSource(source)
            if (source != "MANUAL") {
                doRefresh(source)
            }
        }
    }

    /** Ejecuta el fetch con la fuente seleccionada y aplica la tasa. */
    fun refresh(overrideSource: String? = null) {
        val source = overrideSource ?: rateSource.value
        if (source == "MANUAL") return
        viewModelScope.launch { doRefresh(source) }
    }

    private suspend fun doRefresh(source: String) {
        _busy.value = true
        _status.value = null
        _statusError.value = false
        try {
            val result = ratesRefresher.refreshDetailed(source)
            if (result == null) {
                _lastResult.value = null
                _lastFetch.value = null
                _offerManual.value = true
                _statusError.value = true
                _status.value = "No se pudieron obtener las tasas y no hay ninguna guardada. " +
                    "Fija una tasa manual."
                return
            }
            _lastResult.value = result
            _lastFetch.value = result.dto
            _offerManual.value = false
            val dto = result.dto
            if (result.fromCache) {
                _status.value = if (result.stale) {
                    "Sin conexión. Se muestran tasas guardadas, algunas desactualizadas."
                } else {
                    "Sin conexión. Se muestran las últimas tasas guardadas."
                }
                return
            }
            val bsPorUsd = when (source) {
                "P2P" -> dto.p2p_usdt_ves
                "EUR_BCV" -> dto.bcv_eur_bs
                else -> dto.bcv_usd_bs
            }
            if (bsPorUsd != null && bsPorUsd > 0) {
                val label = when (source) {
                    "P2P" -> "P2P Binance"
                    "EUR_BCV" -> "Euro BCV"
                    else -> "BCV"
                }
                _status.value = "Tasa actualizada ($label): " +
                    MoneyFormatter.formatMinor((bsPorUsd * 100).toLong(), "VES")
            } else {
                _statusError.value = true
                _status.value = dto.error
                    ?: "El endpoint no trajo la tasa solicitada"
            }
        } catch (e: Exception) {
            _statusError.value = true
            _status.value = "No se pudo conectar: " + (e.message ?: "error")
        } finally {
            _busy.value = false
        }
    }

    /** Guarda la tasa VES manual (texto = Bs. por USD) y cambia la fuente a Manual. */
    fun saveVesRate(text: String) {
        val minor = AmountNormalizer.parseMinor(text, "VES") ?: return
        val vesPerDollar = minor / 100.0
        if (vesPerDollar <= 0) return
        viewModelScope.launch {
            rateProvider.setRate("VES", 1.0 / vesPerDollar, RateSource.MANUAL)
            settingsRepository.setRateSource("MANUAL")
            _offerManual.value = false
            _statusError.value = false
            _status.value = "Tasa manual guardada"
        }
    }

    private fun buildGap(
        history: Map<String, Map<String, Double>>,
        snapshot: dev.tubolsillo.app.domain.repo.RatesSnapshot?,
    ): ExchangeGapSummary {
        // Misma zona que usa dayKey para el histórico guardado: cambiarla a
        // America/Caracas sin migrar las claves viejas movería datos de día.
        val zone = TimeZone.currentSystemDefault()
        val today = Instant.fromEpochMilliseconds(nowMillis()).toLocalDateTime(zone).date
        val official = mutableMapOf<LocalDate, Double>()
        val parallel = mutableMapOf<LocalDate, Double>()
        history.forEach { (day, rates) ->
            val date = runCatching { LocalDate.parse(day) }.getOrNull() ?: return@forEach
            rates["VES"]?.takeIf { it > 0.0 }?.let { official[date] = 1.0 / it }
            rates["USDT"]?.takeIf { it > 0.0 }?.let { parallel[date] = 1.0 / it }
        }
        if (snapshot != null) {
            // La oficial usa la fecha valor del BCV si vino; el paralelo, el
            // momento real de su fetch. Antes ambos caían en el día del BCV.
            val officialDate = snapshot.bcvEffectiveDate
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: Instant.fromEpochMilliseconds(snapshot.bcvFetchedAt)
                    .toLocalDateTime(zone).date
            val parallelDate = Instant.fromEpochMilliseconds(snapshot.p2pFetchedAt)
                .toLocalDateTime(zone).date
            if (snapshot.bcvUsdBs > 0.0) official[officialDate] = snapshot.bcvUsdBs
            if (snapshot.p2pUsdtVes > 0.0) parallel[parallelDate] = snapshot.p2pUsdtVes
        }
        return ExchangeGap.summary(official, parallel, today)
    }
}
