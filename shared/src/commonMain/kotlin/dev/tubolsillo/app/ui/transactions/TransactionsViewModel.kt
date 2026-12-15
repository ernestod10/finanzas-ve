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
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.ai.CaptureAnalyzer
import dev.tubolsillo.app.domain.ai.SearchFilter
import dev.tubolsillo.app.domain.model.TransactionFilter
import dev.tubolsillo.app.domain.model.TransactionFilterTotals
import dev.tubolsillo.app.domain.model.TransactionFilters
import dev.tubolsillo.app.domain.model.TransactionKindFilter
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CombineResult
import dev.tubolsillo.app.domain.repo.DeletedTransaction
import dev.tubolsillo.app.domain.repo.ManualBankMatch
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.ui.components.currentEpochDays
import dev.tubolsillo.app.ui.components.dayLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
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
    LAST_30_DAYS("Últimos 30 días"),
    ALL("Todo"),
}

private const val THIRTY_DAYS_MS = 30L * 24 * 60 * 60 * 1000L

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

    private val _kindFilter = MutableStateFlow(TransactionKindFilter.ALL)
    val kindFilter: StateFlow<TransactionKindFilter> = _kindFilter

    private val _dateFromMs = MutableStateFlow<Long?>(null)
    val dateFromMs: StateFlow<Long?> = _dateFromMs

    private val _dateToMs = MutableStateFlow<Long?>(null)
    val dateToMs: StateFlow<Long?> = _dateToMs

    /** Filtro que produce una pregunta en lenguaje natural. */
    private val _aiFilter = MutableStateFlow<SearchFilter?>(null)
    val aiFilter: StateFlow<SearchFilter?> = _aiFilter

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy

    private val _aiMessage = MutableStateFlow<String?>(null)
    val aiMessage: StateFlow<String?> = _aiMessage

    private val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus

    /** Criterios activos del feed; se combinan en capas para no anidar combine() largos. */
    private data class Filters(
        val accountId: Long?,
        val categoryId: Long?,
        val query: String,
        val ai: SearchFilter?,
        val period: TransactionsPeriod,
        val kind: TransactionKindFilter,
        val customFromMs: Long?,
        val customToMs: Long?,
    ) {
        val isActive: Boolean
            get() = TransactionFilter(query, kind, accountId, categoryId, customFromMs, customToMs).hasAnyFilter ||
                period != TransactionsPeriod.THIS_MONTH ||
                ai != null
    }

    private val baseFilters = combine(
        _selectedAccountId,
        _selectedCategoryId,
        _searchQuery,
        _kindFilter,
        _period,
    ) { accountId, categoryId, query, kind, period ->
        Filters(
            accountId = accountId,
            categoryId = categoryId,
            query = query,
            ai = null,
            period = period,
            kind = kind,
            customFromMs = null,
            customToMs = null,
        )
    }

    private val extraFilters = combine(
        _aiFilter,
        _dateFromMs,
        _dateToMs,
    ) { ai, from, to -> Triple(ai, from, to) }

    private val filters: Flow<Filters> = combine(baseFilters, extraFilters) { base, extra ->
        base.copy(ai = extra.first, customFromMs = extra.second, customToMs = extra.third)
    }

    /** Feed filtrado por texto, tipo, cuenta, categoría, período y rango de fechas. */
    val filtered: StateFlow<List<TransactionWithTags>> =
        combine(
            allTransactions,
            filters,
            categoryNames,
        ) { txs, f, catMap ->
            val now = nowMillis()
            val periodBounds = when (f.period) {
                TransactionsPeriod.THIS_MONTH -> MonthBuckets.bounds(MonthBuckets.monthKeyNow())
                TransactionsPeriod.PREVIOUS_MONTH -> MonthBuckets.bounds(
                    MonthBuckets.plusMonths(MonthBuckets.monthKeyNow(), -1)
                )
                TransactionsPeriod.LAST_30_DAYS -> (now - THIRTY_DAYS_MS) to Long.MAX_VALUE
                TransactionsPeriod.ALL -> null
            }
            var from = periodBounds?.first
            var to = periodBounds?.second?.takeIf { it != Long.MAX_VALUE }
            f.customFromMs?.let { custom -> from = if (from == null) custom else maxOf(from, custom) }
            f.customToMs?.let { custom -> to = if (to == null) custom else minOf(to, custom) }
            val filter = TransactionFilter(
                query = f.query,
                kind = f.kind,
                accountId = f.accountId,
                categoryId = f.categoryId,
                fromMs = from,
                toMs = to,
            )
            val base = TransactionFilters.apply(txs, filter, catMap)
            if (f.ai == null) {
                base
            } else {
                base.filter { matchesAi(it.transaction.description, it, f.ai, catMap) }
            }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filterActive: StateFlow<Boolean> =
        filters.map { it.isActive }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Totales del filtro activo; null cuando se ve el listado por defecto. */
    val filterTotals: StateFlow<TransactionFilterTotals?> =
        combine(filtered, filterActive) { list, active ->
            if (active) TransactionFilters.totals(list) else null
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    fun selectKind(kind: TransactionKindFilter) {
        _kindFilter.value = kind
        _exportStatus.value = null
    }

    fun setDateFrom(epochMs: Long?) {
        _dateFromMs.value = epochMs
        _exportStatus.value = null
    }

    fun setDateTo(epochMs: Long?) {
        _dateToMs.value = epochMs
        _exportStatus.value = null
    }

    fun clearFilters() {
        _selectedAccountId.value = null
        _selectedCategoryId.value = null
        _searchQuery.value = ""
        _kindFilter.value = TransactionKindFilter.ALL
        _period.value = TransactionsPeriod.THIS_MONTH
        _dateFromMs.value = null
        _dateToMs.value = null
        _aiFilter.value = null
        _aiMessage.value = null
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

    private val _manualBankMatches = MutableStateFlow<List<ManualBankMatch>>(emptyList())
    private val _dismissedManualMatches = MutableStateFlow<Set<Long>>(emptySet())

    /** Pares manual/banco pendientes de revisar; los "Dejar ambos" se ocultan solo en esta sesión. */
    val manualBankMatches: StateFlow<List<ManualBankMatch>> =
        combine(_manualBankMatches, _dismissedManualMatches) { matches, dismissed ->
            matches.filter { it.manual.id !in dismissed }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        refreshManualBankMatches()
    }

    fun refreshManualBankMatches() {
        viewModelScope.launch { reloadManualBankMatches() }
    }

    private suspend fun reloadManualBankMatches() {
        _manualBankMatches.value = runCatching { transactionRepository.findManualBankMatches() }
            .getOrDefault(emptyList())
    }

    /** Oculta un par durante la sesión del ViewModel sin tocar la base. */
    fun dismissManualBankMatch(manualId: Long) {
        _dismissedManualMatches.value = _dismissedManualMatches.value + manualId
    }

    suspend fun combineManualWithBank(manualTxId: Long, bankTxId: Long): CombineResult? {
        val result = transactionRepository.combineManualWithBank(manualTxId, bankTxId)
        if (result != null) reloadManualBankMatches()
        return result
    }

    fun undoCombine(result: CombineResult) {
        undoRunner.run {
            transactionRepository.undoCombine(result)
            reloadManualBankMatches()
        }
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
