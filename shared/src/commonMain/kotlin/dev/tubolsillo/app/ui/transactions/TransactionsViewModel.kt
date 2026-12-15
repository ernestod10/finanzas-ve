package dev.tubolsillo.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.platform.ExportResult
import dev.tubolsillo.app.core.platform.UndoRunner
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.data.source.csv.TransactionCsvExporter
import dev.tubolsillo.app.domain.ai.CaptureAnalyzer
import dev.tubolsillo.app.domain.ai.SearchFilter
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.DeletedTransaction
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.ui.components.currentEpochDays
import dev.tubolsillo.app.ui.components.dayLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DayTransactionsGroup(
    val dayLabel: String,
    val transactions: List<TransactionWithTags>,
    /** Neto del día en USD (ingresos − gastos); null si no hay tasa. */
    val netUsd: Double? = null,
)

/** Período del feed de Registros. */
enum class TransactionsPeriod(val label: String) {
    THIS_MONTH("Este mes"),
    PREVIOUS_MONTH("Mes anterior"),
    ALL("Todo"),
}

class TransactionsViewModel(
    private val splitsRepository: dev.tubolsillo.app.domain.repo.SplitsRepository,
    private val transactionRepository: TransactionRepository,
    accountRepository: AccountRepository,
    categoryRepository: dev.tubolsillo.app.domain.repo.CategoryRepository,
    private val tagRepository: dev.tubolsillo.app.domain.repo.TagRepository,
    private val ruleEngine: dev.tubolsillo.app.domain.usecase.RuleEngine,
    private val rateProvider: dev.tubolsillo.app.domain.usecase.RateProvider,
    private val totalsCalculator: dev.tubolsillo.app.domain.usecase.TotalsCalculator,
    private val analyzer: CaptureAnalyzer,
    private val cancelCasheaPurchase: CancelCasheaPurchase,
    private val personalLoanDao: PersonalLoanDao,
    private val undoRunner: UndoRunner,
) : ViewModel() {

    val allTransactions: StateFlow<List<TransactionWithTags>> =
        transactionRepository.observeAllWithTags()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<dev.tubolsillo.app.core.db.entity.CategoryEntity>> =
        categoryRepository.categoriesState

    val allTags: StateFlow<List<dev.tubolsillo.app.core.db.entity.TagEntity>> =
        tagRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categoryNames: StateFlow<Map<Long, String>> =
        categoryRepository.categoriesState
            .map { list -> list.associate { it.id to it.name } }
            .flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                categoryRepository.categoriesState.value.associate { it.id to it.name },
            )

    val accounts: StateFlow<List<AccountEntity>> =
        accountRepository.observeActive()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val accountNames: StateFlow<Map<Long, String>> =
        accounts
            .map { list -> list.associate { it.id to it.name } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _selectedAccountId = MutableStateFlow<Long?>(null)
    val selectedAccountId: StateFlow<Long?> = _selectedAccountId

    private val _selectedCategoryId = MutableStateFlow<Long?>(null)
    val selectedCategoryId: StateFlow<Long?> = _selectedCategoryId

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _period = MutableStateFlow(TransactionsPeriod.THIS_MONTH)
    val period: StateFlow<TransactionsPeriod> = _period

    /** Filtro que produce una pregunta en lenguaje natural. */
    private val _aiFilter = MutableStateFlow<SearchFilter?>(null)
    val aiFilter: StateFlow<SearchFilter?> = _aiFilter

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy

    private val _aiMessage = MutableStateFlow<String?>(null)
    val aiMessage: StateFlow<String?> = _aiMessage

    private val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus

    /** Los tres filtros combinados en uno para no anidar combine() de seis flujos. */
    private data class Filters(
        val accountId: Long?,
        val categoryId: Long?,
        val query: String,
        val ai: SearchFilter?,
        val period: TransactionsPeriod,
    )

    private val filters = combine(
        _selectedAccountId,
        _selectedCategoryId,
        _searchQuery,
        _aiFilter,
        _period,
    ) { accountId, categoryId, query, ai, period ->
        Filters(accountId, categoryId, query, ai, period)
    }

    /** Feed filtrado por cuenta, categoría y búsqueda de texto. */
    val filtered: StateFlow<List<TransactionWithTags>> =
        combine(
            allTransactions,
            filters,
            categoryNames,
        ) { txs, f, catMap ->
            val q = f.query.trim().lowercase()
            val periodBounds = when (f.period) {
                TransactionsPeriod.THIS_MONTH -> MonthBuckets.bounds(MonthBuckets.monthKeyNow())
                TransactionsPeriod.PREVIOUS_MONTH -> MonthBuckets.bounds(
                    MonthBuckets.plusMonths(MonthBuckets.monthKeyNow(), -1)
                )
                TransactionsPeriod.ALL -> null
            }
            txs.filter { item ->
                val tx = item.transaction
                if (f.accountId != null && tx.accountId != f.accountId) return@filter false
                if (periodBounds != null &&
                    (tx.occurredAt < periodBounds.first || tx.occurredAt >= periodBounds.second)
                ) {
                    return@filter false
                }
                val categoryId = f.categoryId
                if (categoryId != null) {
                    if (categoryId == -1L && tx.categoryId != null && catMap.containsKey(tx.categoryId)) {
                        return@filter false
                    }
                    if (categoryId != -1L && tx.categoryId != categoryId) return@filter false
                }
                if (q.isNotEmpty()) {
                    val catName = tx.categoryId?.let { catMap[it]?.lowercase() } ?: ""
                    val matchesDesc = tx.description.lowercase().contains(q)
                    val matchesTag = item.tags.any { it.name.lowercase().contains(q) }
                    val matchesCat = catName.contains(q)
                    if (!matchesDesc && !matchesTag && !matchesCat) return@filter false
                }
                if (!matchesAi(tx.description, item, f.ai, catMap)) return@filter false
                true
            }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Agrupado por día en hilo secundario para no bloquear el hilo UI al componer. */
    val groupedByDay: StateFlow<List<DayTransactionsGroup>> =
        filtered
            .map { list ->
                if (list.isEmpty()) emptyList()
                else {
                    val today = currentEpochDays()
                    val rates = rateProvider.ratesState.value
                    list.groupBy { dayLabel(it.transaction.occurredAt, today) }
                        .map { (day, txs) ->
                            DayTransactionsGroup(
                                dayLabel = day,
                                transactions = txs,
                                netUsd = txs.sumOf {
                                    totalsCalculator.usdEquivalent(
                                        it.transaction.amountMinor,
                                        it.transaction.currency,
                                        rates,
                                    )
                                },
                            )
                        }
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectAccount(accountId: Long?) {
        _selectedAccountId.value = accountId
        _exportStatus.value = null
    }

    fun selectCategory(categoryId: Long?) {
        _selectedCategoryId.value = categoryId
        _exportStatus.value = null
    }

    fun selectPeriod(period: TransactionsPeriod) {
        _period.value = period
        _exportStatus.value = null
    }

    /**
     * Pregunta en lenguaje natural ("¿cuánto gasté en farmacia en septiembre?").
     * El modelo solo produce el filtro; el filtrado es local y determinista.
     */
    fun askAi(question: String) {
        if (question.isBlank()) return
        _exportStatus.value = null
        viewModelScope.launch {
            _aiBusy.value = true
            val names = categories.value.map { it.name }
            val filter = runCatching { analyzer.parseSearch(question, names) }.getOrNull()
            _aiFilter.value = filter
            _aiMessage.value = if (filter == null) {
                "No pude interpretarla; búscala por texto."
            } else null
            if (filter == null) _searchQuery.value = question
            _aiBusy.value = false
        }
    }

    fun clearAiFilter() {
        _aiFilter.value = null
        _aiMessage.value = null
        _exportStatus.value = null
    }

    private fun matchesAi(
        description: String,
        item: TransactionWithTags,
        filter: SearchFilter?,
        catMap: Map<Long, String>,
    ): Boolean {
        if (filter == null) return true
        val tx = item.transaction
        filter.fromMs?.let { if (tx.occurredAt < it) return false }
        filter.toMs?.let { if (tx.occurredAt > it) return false }
        filter.income?.let { wantsIncome -> if ((tx.amountMinor > 0) != wantsIncome) return false }
        filter.categoryName?.let { name ->
            val catId = catMap.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.key
            if (catId == null || tx.categoryId != catId) return false
        }
        filter.text?.takeIf { it.isNotBlank() }?.let { text ->
            val needle = text.lowercase()
            val inDesc = description.lowercase().contains(needle)
            val inTags = item.tags.any { it.name.lowercase().contains(needle) }
            if (!inDesc && !inTags) return false
        }
        return true
    }

    private var pendingExportCount = 0

    /** Exporta el CSV de la lista filtrada actual y lo entrega al picker. */
    fun exportCsv(picker: (String) -> Unit) {
        val rows = filtered.value
        if (rows.isEmpty()) {
            _exportStatus.value = "No hay movimientos para exportar."
            return
        }
        val csv = TransactionCsvExporter.export(
            transactions = rows,
            accountNames = accountNames.value,
            categoryNames = categoryNames.value,
            zone = kotlinx.datetime.TimeZone.currentSystemDefault(),
        )
        pendingExportCount = rows.size
        _exportStatus.value = null
        picker(csv)
    }

    /** Solo confirma la exportación cuando el picker logró escribir el archivo. */
    fun onExportResult(result: ExportResult) {
        _exportStatus.value = when (result) {
            ExportResult.Success -> "Se exportaron $pendingExportCount movimientos."
            ExportResult.Cancelled -> null
            is ExportResult.Error -> "No se pudo exportar: ${result.message}"
        }
    }

    /** Reparte el gasto en categorías. Se aplica al instante en presupuestos. */
    fun setSplits(txId: Long, parts: List<Pair<Long?, Long>>) {
        viewModelScope.launch { splitsRepository.setSplits(txId, parts) }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        _exportStatus.value = null
    }

    fun setTransactionCategory(transactionId: Long, categoryId: Long?, learnMerchant: Boolean = true) {
        viewModelScope.launch {
            transactionRepository.setUserCategory(transactionId, categoryId, learnMerchant)
        }
    }

    fun tagTransaction(transactionId: Long, tagName: String, learn: Boolean) {
        viewModelScope.launch {
            tagRepository.tagTransaction(transactionId, tagName)
            if (learn) {
                val tx = transactionRepository.getById(transactionId)
                tx?.let { ruleEngine.learn(it.description, tagName) }
            }
        }
    }

    fun updateTransactionDetails(transactionId: Long, description: String, amountMinor: Long, currencyCode: String) {
        viewModelScope.launch {
            transactionRepository.updateDetails(transactionId, description, amountMinor, currencyCode)
        }
    }

    suspend fun isPurchaseWithInstallments(transactionId: Long): Boolean =
        cancelCasheaPurchase.isPurchase(transactionId)

    /** Motivo para no editar un movimiento que pertenece a un préstamo. */
    suspend fun loanMovementMessage(transactionId: Long): String? {
        val linked = personalLoanDao.getLoanByTxId(transactionId) != null ||
            personalLoanDao.getPaymentByTxId(transactionId) != null
        return if (linked) "Edita este movimiento desde Préstamos." else null
    }

    fun deleteTransaction(transactionId: Long) {
        val done = CompletableDeferred<Unit>()
        deleteJobs[transactionId] = done
        undoRunner.run {
            try {
                val cancelled = if (cancelCasheaPurchase.isPurchase(transactionId)) {
                    cancelCasheaPurchase.cancel(transactionId)
                } else {
                    val snapshot = transactionRepository.snapshotForDelete(transactionId)
                    if (snapshot != null) transactionRepository.delete(transactionId)
                    snapshot
                }
                if (cancelled == null) {
                    deleted.remove(transactionId)
                    deleteJobs.remove(transactionId)
                } else {
                    deleted[transactionId] = cancelled
                }
            } finally {
                done.complete(Unit)
            }
        }
    }

    /** Restaura un movimiento borrado concreto (acción "Deshacer"). */
    fun undoDelete(transactionId: Long) {
        undoRunner.run {
            deleteJobs[transactionId]?.await()
            val snapshot = deleted[transactionId] ?: return@run
            runCatching { transactionRepository.restore(snapshot) }
            deleted.remove(transactionId)
            deleteJobs.remove(transactionId)
        }
    }

    private val deleteJobs = mutableMapOf<Long, CompletableDeferred<Unit>>()
    private val deleted = mutableMapOf<Long, DeletedTransaction>()
}
