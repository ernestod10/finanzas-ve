package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.dao.BudgetDao
import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.entity.BudgetEntity
import dev.tubolsillo.app.domain.model.BudgetMonthData
import dev.tubolsillo.app.domain.usecase.BudgetCalculator
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.core.time.MonthBuckets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

class BudgetRepository(
    private val budgetDao: BudgetDao,
    private val transactionDao: TransactionDao,
    private val rateProvider: RateProvider,
    private val budgetCalculator: BudgetCalculator,
    private val categoryRepository: CategoryRepository,
    private val widgetUpdater: WidgetUpdater = NoOpWidgetUpdater,
) {

    fun observeMonth(month: String): Flow<BudgetMonthData> {
        val (start, end) = MonthBuckets.bounds(month)
        return combine(
            budgetDao.observeForMonth(month),
            transactionDao.observeWithTagsBetween(start, end),
            rateProvider.observeRates(),
            categoryRepository.observeAll(),
        ) { budgets, transactions, rates, categories ->
            budgetCalculator.monthData(
                month, transactions, budgets, rates,
                categories.associateBy { it.id },
            )
        }.flowOn(Dispatchers.Default)
    }

    suspend fun setBudget(month: String, tagName: String, limitMinor: Long, currencyCode: String) {
        budgetDao.upsert(
            BudgetEntity(
                month = month,
                tagName = tagName,
                limitMinor = limitMinor,
                currency = currencyCode,
            )
        )
        // El widget de disponible muestra el avance del presupuesto del mes.
        runCatching { widgetUpdater.refresh() }
    }

    /**
     * Copia los límites del mes anterior al mes indicado sin pisar los que ya
     * existen en el mes actual. Devuelve cuántos presupuestos se copiaron.
     */
    suspend fun copyFromPreviousMonth(month: String): Int {
        val copies = budgetsToCopy(budgetDao.getAllForExport(), month)
        if (copies.isEmpty()) return 0
        budgetDao.upsertAll(copies)
        runCatching { widgetUpdater.refresh() }
        return copies.size
    }
}

/** Límites del mes anterior que faltan en [month], listos para insertar. */
internal fun budgetsToCopy(all: List<BudgetEntity>, month: String): List<BudgetEntity> {
    val previous = MonthBuckets.plusMonths(month, -1)
    val existing = all.filter { it.month == month }.map { it.tagName }.toSet()
    return all
        .filter { it.month == previous && it.tagName !in existing }
        .map { it.copy(id = 0, month = month) }
}
