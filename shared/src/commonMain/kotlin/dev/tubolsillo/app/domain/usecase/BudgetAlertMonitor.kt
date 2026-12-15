package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.notify.BudgetAlertNotifier
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.domain.model.BudgetMonthData
import dev.tubolsillo.app.domain.reminders.BudgetAlerts
import dev.tubolsillo.app.domain.repo.BudgetAlertSource
import dev.tubolsillo.app.domain.repo.BudgetAlertStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Observa el presupuesto del mes en curso y avisa cuando una categoría con
 * límite sube a WARN u OVER. El debounce de 2 s agrupa las ráfagas de
 * transacciones; las claves ya avisadas viven en DataStore, así que reiniciar
 * la app no repite el aviso.
 */
class BudgetAlertMonitor(
    private val source: BudgetAlertSource,
    private val store: BudgetAlertStore,
    private val notifier: BudgetAlertNotifier,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val suppression = Mutex()
    private var suppressionDepth = 0
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            runCatching { primeIfNeeded() }
            snapshots().collect { snapshot ->
                if (snapshot != null) evaluate(snapshot)
            }
        }
    }

    /** Primer arranque: registra el estado actual sin notificar. */
    suspend fun primeIfNeeded() {
        if (store.budgetAlertsPrimed()) return
        absorbCurrent()
        store.setBudgetAlertsPrimed()
    }

    /**
     * Evalúa el mes en curso sin esperar el debounce. Lo llaman las rutas de
     * ingesta (captura, Binance, portal) por si el proceso muere antes de que
     * el observador alcance a disparar.
     */
    suspend fun evaluateNow() {
        val month = MonthBuckets.monthKeyNow()
        val data = source.observeMonth(month).first()
        val categories = source.observeCategories().first()
        evaluate(
            Snapshot(
                month = month,
                data = data,
                categoryIdByTag = categories.associate { it.name to it.id },
            )
        )
    }

    /**
     * Ejecuta una importación masiva (respaldo o CSV) sin avisar. Al terminar
     * absorbe el estado resultante: las categorías que quedaron en WARN/OVER se
     * marcan como avisadas para que no salte una notificación después.
     */
    suspend fun <T> runSilenced(block: suspend () -> T): T {
        suppression.withLock { suppressionDepth++ }
        try {
            return block()
        } finally {
            // La cancelación no puede impedir el decremento: si quedara en 1,
            // los avisos se apagarían para siempre.
            withContext(NonCancellable) {
                val ended = suppression.withLock {
                    suppressionDepth--
                    suppressionDepth == 0
                }
                if (ended) runCatching { absorbCurrent() }
            }
        }
    }

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private fun snapshots(): Flow<Snapshot?> =
        combine(store.budgetAlertsEnabled, currentMonthFlow()) { enabled, month ->
            enabled to month
        }.flatMapLatest { (enabled, month) ->
            if (!enabled) {
                flowOf(null)
            } else {
                combine(
                    source.observeMonth(month),
                    source.observeCategories(),
                ) { data, categories ->
                    Snapshot(
                        month = month,
                        data = data,
                        categoryIdByTag = categories.associate { it.name to it.id },
                    )
                }
            }
        }.debounce(DEBOUNCE_MS)

    private suspend fun evaluate(snapshot: Snapshot) {
        // El mismo candado que runSilenced: el estado de supresión y las claves
        // se leen y escriben bajo la misma sección crítica.
        suppression.lock()
        try {
            if (!store.budgetAlertsEnabled.first()) return

            val muted = store.budgetMutedKeys()
            if (!store.budgetAlertsPrimed()) {
                store.recordBudgetAlertKeys(
                    snapshot.month,
                    BudgetAlerts.currentKeys(
                        snapshot.month, snapshot.data.rows, snapshot.categoryIdByTag,
                        silenced = muted,
                    ),
                )
                store.setBudgetAlertsPrimed()
                return
            }

            val paused = suppressionDepth > 0
            val alerts = BudgetAlerts.decide(
                month = snapshot.month,
                rows = snapshot.data.rows,
                categoryIdByTag = snapshot.categoryIdByTag,
                alreadyNotified = store.budgetAlertSentKeys(),
                silenced = muted,
            )
            val toRecord = if (paused) {
                alerts.map { it.key }.toSet()
            } else {
                BudgetAlerts.keysToRecord(alerts) {
                    runCatching { notifier.notifyBudget(it) }.getOrDefault(false)
                }
            }
            store.recordBudgetAlertKeys(snapshot.month, toRecord)
        } finally {
            suppression.unlock()
        }
    }

    private suspend fun absorbCurrent() {
        val month = MonthBuckets.monthKeyNow()
        val data = source.observeMonth(month).first()
        val categories = source.observeCategories().first()
        val keys = BudgetAlerts.currentKeys(
            month,
            data.rows,
            categories.associate { it.name to it.id },
            silenced = store.budgetMutedKeys(),
        )
        suppression.lock()
        try {
            store.recordBudgetAlertKeys(month, keys)
        } finally {
            suppression.unlock()
        }
    }

    /** El mes en curso cambia sin reiniciar la app; se revisa una vez por minuto. */
    private fun currentMonthFlow(): Flow<String> = flow {
        while (true) {
            emit(MonthBuckets.monthKeyNow())
            delay(MINUTE_MS)
        }
    }.distinctUntilChanged()

    private data class Snapshot(
        val month: String,
        val data: BudgetMonthData,
        val categoryIdByTag: Map<String, Long>,
    )

    private companion object {
        const val DEBOUNCE_MS = 2_000L
        const val MINUTE_MS = 60_000L
    }
}
