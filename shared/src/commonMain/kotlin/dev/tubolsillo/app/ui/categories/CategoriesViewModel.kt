package dev.tubolsillo.app.ui.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.dao.BudgetDao
import dev.tubolsillo.app.core.db.dao.CategoryDao
import dev.tubolsillo.app.core.db.entity.BudgetEntity
import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.domain.repo.CategoryRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** CRUD de categorías de gasto. */
class CategoriesViewModel(
    private val repository: CategoryRepository,
    private val categoryDao: CategoryDao,
    private val budgetDao: BudgetDao,
) : ViewModel() {

    val categories: StateFlow<List<CategoryEntity>> = repository.categoriesState

    private data class DeletedCategory(
        val category: CategoryEntity,
        val budgets: List<BudgetEntity>,
    )

    private val deleted = mutableMapOf<Long, DeletedCategory>()

    fun add(name: String, colorHex: String?, iconKey: String? = null) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.add(name, colorHex, iconKey) }
    }

    fun update(id: Long, name: String, colorHex: String?, iconKey: String? = null) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.rename(id, name, colorHex, iconKey) }
    }

    /**
     * Borra la categoría y sus límites de presupuesto. Guarda una instantánea
     * para que "Deshacer" la devuelva con el mismo id y los mismos límites.
     */
    fun delete(category: CategoryEntity) {
        viewModelScope.launch {
            val budgets = budgetDao.getAllForExport().filter { it.tagName == category.name }
            categoryDao.delete(category.id)
            budgets.forEach { budgetDao.delete(it) }
            deleted[category.id] = DeletedCategory(category, budgets)
        }
    }

    fun undoDelete(categoryId: Long) {
        viewModelScope.launch {
            val snapshot = deleted.remove(categoryId) ?: return@launch
            categoryDao.upsertAll(listOf(snapshot.category))
            if (snapshot.budgets.isNotEmpty()) budgetDao.upsertAll(snapshot.budgets)
        }
    }
}
