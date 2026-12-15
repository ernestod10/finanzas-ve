package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.domain.model.BudgetMonthData
import kotlinx.coroutines.flow.Flow

/** Persistencia de los avisos de presupuesto (implementada por SettingsRepository). */
interface BudgetAlertStore {
    val budgetAlertsEnabled: Flow<Boolean>
    suspend fun budgetAlertSentKeys(): Set<String>
    suspend fun recordBudgetAlertKeys(month: String, keys: Set<String>)
    suspend fun budgetAlertsPrimed(): Boolean
    suspend fun setBudgetAlertsPrimed()
    suspend fun budgetMutedKeys(): Set<String> = emptySet()
}

/** Origen del presupuesto y las categorías que observa el monitor. */
interface BudgetAlertSource {
    fun observeMonth(month: String): Flow<BudgetMonthData>
    fun observeCategories(): Flow<List<CategoryEntity>>
}

/** Adapta los repositorios de presupuesto y categorías al monitor. */
class RepositoryBudgetAlertSource(
    private val budgetRepository: BudgetRepository,
    private val categoryRepository: CategoryRepository,
) : BudgetAlertSource {

    override fun observeMonth(month: String): Flow<BudgetMonthData> =
        budgetRepository.observeMonth(month)

    override fun observeCategories(): Flow<List<CategoryEntity>> =
        categoryRepository.observeAll()
}
