@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.tubolsillo.app.ui.budget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.domain.model.BudgetMonthData
import dev.tubolsillo.app.domain.model.PlanMonthData
import dev.tubolsillo.app.domain.repo.BudgetRepository
import dev.tubolsillo.app.domain.repo.PlanRepository
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.ui.period.PeriodState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BudgetViewModel(
    private val budgetRepository: BudgetRepository,
    private val planRepository: PlanRepository,
    private val periodState: PeriodState,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** Mismo mes que Inicio y Estadísticas. */
    val month: StateFlow<String> = periodState.month

    val monthData: StateFlow<BudgetMonthData?> =
        periodState.month.flatMapLatest { budgetRepository.observeMonth(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val planData: StateFlow<PlanMonthData?> =
        periodState.month.flatMapLatest { planRepository.observeMonth(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Claves "yyyy-MM:mute:<tag>" de categorías silenciadas este mes. */
    val mutedKeys: StateFlow<Set<String>> = settings.budgetMutedKeysState

    fun clearMessage() {
        _message.value = null
    }

    fun nextMonth() {
        periodState.shift(1)
    }

    fun previousMonth() {
        periodState.shift(-1)
    }

    /** Guarda presupuesto; el texto del monto se parsea con AmountNormalizer (tolerante a VES). */
    fun setBudget(tagName: String, amountText: String, currencyCode: String) {
        val minor = AmountNormalizer.parseMinor(amountText, currencyCode) ?: return
        viewModelScope.launch {
            budgetRepository.setBudget(periodState.month.value, tagName, minor, currencyCode)
        }
    }

    /** Copia los límites del mes anterior que no existan en el mes visible. */
    fun copyPreviousMonth() {
        viewModelScope.launch {
            val count = budgetRepository.copyFromPreviousMonth(periodState.month.value)
            _message.value = if (count == 0) {
                "No hay presupuestos nuevos para copiar del mes anterior."
            } else {
                if (count == 1) "1 presupuesto copiado." else "$count presupuestos copiados."
            }
        }
    }

    /** Silencia o reactiva los avisos de una categoría por el mes visible. */
    fun setMuted(tagName: String, muted: Boolean) {
        viewModelScope.launch {
            settings.setBudgetMuted(periodState.month.value, tagName, muted)
        }
    }

    fun togglePlanLinePaid(line: dev.tubolsillo.app.domain.model.PlanLineView) {
        val next = if (line.isPaid) dev.tubolsillo.app.domain.model.PlanStatus.PENDING
        else dev.tubolsillo.app.domain.model.PlanStatus.PAID
        viewModelScope.launch {
            planRepository.setStatus(line.itemId, periodState.month.value, next)
        }
    }
}
