package dev.tubolsillo.app.ui.health

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.DatabaseSecurityState
import dev.tubolsillo.app.core.db.DatabaseSecurityStatus
import dev.tubolsillo.app.core.db.dao.CaptureEventDao
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.ParseStatus
import dev.tubolsillo.app.domain.repo.SourceHealth
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.SyncHealthSources
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class SourceHealthItem(
    val source: String,
    val title: String,
    val health: SourceHealth,
)

data class CaptureWindowSummary(
    val parsed: Int = 0,
    val unmatched: Int = 0,
    val failed: Int = 0,
    val total: Int = 0,
) {
    val isEmpty: Boolean get() = total == 0
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionsHealthViewModel(
    syncHealth: SyncHealthRepository,
    private val captureEventDao: CaptureEventDao,
    private val databaseSecurity: DatabaseSecurityStatus,
) : ViewModel() {

    private val _security = MutableStateFlow(databaseSecurity.read())
    val security: StateFlow<DatabaseSecurityState> = _security

    val sources: StateFlow<List<SourceHealthItem>?> = syncHealth.observe()
        .map { health ->
            health.entries
                .sortedWith(compareBy({ sourceOrder(it.key) }, { sourceTitle(it.key) }))
                .map { (source, value) -> SourceHealthItem(source, sourceTitle(source), value) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val since = MutableStateFlow(sevenDaysAgo())

    val captures: StateFlow<CaptureWindowSummary?> =
        since.flatMapLatest { start -> captureEventDao.observeStatusCountsSince(start) }
            .map { counts ->
                val byStatus = counts.associate { it.parseStatus to it.count }
                CaptureWindowSummary(
                    parsed = byStatus[ParseStatus.PARSED.key] ?: 0,
                    unmatched = byStatus[ParseStatus.UNMATCHED.key] ?: 0,
                    failed = byStatus[ParseStatus.FAILED.key] ?: 0,
                    total = counts.sumOf { it.count },
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Recalcula la ventana de 7 días al entrar a la pantalla. */
    fun refresh() {
        since.value = sevenDaysAgo()
        _security.value = databaseSecurity.read()
    }

    private fun sevenDaysAgo(): Long = nowMillis() - WINDOW_MS

    private fun sourceOrder(source: String): Int = when {
        source == SyncHealthSources.RATES -> 0
        SyncHealthSources.isPortal(source) -> 1
        source == SyncHealthSources.BINANCE -> 2
        source == SyncHealthSources.BACKUP -> 3
        else -> 4
    }

    private fun sourceTitle(source: String): String = when {
        source == SyncHealthSources.RATES -> "Tasas de cambio"
        source == SyncHealthSources.BINANCE -> "Binance"
        source == SyncHealthSources.BACKUP -> "Respaldo automático"
        SyncHealthSources.isPortal(source) ->
            Institution.fromKey(SyncHealthSources.portalInstitutionKey(source)).displayName
        else -> source
    }

    private companion object {
        const val WINDOW_MS = 7L * 24 * 60 * 60 * 1000
    }
}
