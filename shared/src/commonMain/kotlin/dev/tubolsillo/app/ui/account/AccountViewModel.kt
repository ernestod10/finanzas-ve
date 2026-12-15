package dev.tubolsillo.app.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.BalanceSnapshotEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.platform.UndoRunner
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.BalanceRepository
import dev.tubolsillo.app.domain.repo.DeletedTransaction
import dev.tubolsillo.app.domain.repo.SplitsRepository
import dev.tubolsillo.app.domain.repo.TagRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

class AccountViewModel(
    private val accountId: Long,
    private val accountRepository: AccountRepository,
    private val balanceRepository: BalanceRepository,
    private val transactionRepository: TransactionRepository,
    private val tagRepository: TagRepository,
    private val splitsRepository: SplitsRepository,
    private val categoryRepository: dev.tubolsillo.app.domain.repo.CategoryRepository,
    private val ruleEngine: dev.tubolsillo.app.domain.usecase.RuleEngine,
    private val cancelCasheaPurchase: CancelCasheaPurchase,
    private val savingsRepository: dev.tubolsillo.app.domain.repo.SavingsRepository,
    private val personalLoanDao: PersonalLoanDao,
    private val undoRunner: UndoRunner,
) : ViewModel() {

    val account: StateFlow<AccountEntity?> = accountRepository.observeById(accountId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Cuentas activas, para mover un movimiento de una a otra. */
    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val snapshots: StateFlow<List<BalanceSnapshotEntity>> =
        balanceRepository.observeHistory(accountId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val transactions: StateFlow<List<TransactionWithTags>> =
        transactionRepository.observeWithTagsByAccount(accountId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Actualiza el saldo manualmente (el usuario lee su saldo real en el banco). */
    fun updateBalance(amountText: String) {
        val account = account.value ?: return
        val minor = AmountNormalizer.parseMinor(amountText, account.currency) ?: return
        viewModelScope.launch {
            // Cashea con límite muestra "saldo disponible": la deuda = límite - disponible.
            // Sin límite no hay disponible que deducir; el campo es la deuda
            // ("Debes"), así que se guarda tal cual en negativo.
            val esCashea = AccountKind.fromKey(account.kind) == AccountKind.BNPL &&
                Institution.fromKey(account.institution) == Institution.CASHEA
            val esBnpl = AccountKind.fromKey(account.kind) == AccountKind.BNPL
            val isDebt = AccountKind.fromKey(account.kind).isDebt
            val storedMinor = when {
                esCashea && account.creditLimitMinor != null ->
                    -((account.creditLimitMinor!! - kotlin.math.abs(minor)).coerceAtLeast(0L))
                // Toda cuenta de deuda guarda la deuda en negativo: así una compra
                // resta y un pago suma con el mismo signo que reporta el banco.
                isDebt && esBnpl && account.creditLimitMinor == null -> -kotlin.math.abs(minor)
                isDebt -> -kotlin.math.abs(minor)
                else -> minor
            }
            accountRepository.recordBalance(
                accountId = account.id,
                amountMinor = storedMinor,
                currencyCode = account.currency,
                source = SourceType.MANUAL,
                rawText = amountText,
            )
        }
    }

    fun updateColor(colorHex: String?) {
        viewModelScope.launch {
            accountRepository.updateColor(accountId, colorHex)
        }
    }

    /** Renombra la cuenta; un nombre vacío no se guarda. */
    fun updateName(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            accountRepository.updateName(accountId, name)
        }
    }

    fun updateCreditLimit(limitText: String) {
        val account = account.value ?: return
        val minor = AmountNormalizer.parseMinor(limitText, account.currency)
        viewModelScope.launch {
            accountRepository.updateCreditLimit(account.id, minor)
        }
    }

    fun archiveAccount() {
        viewModelScope.launch { accountRepository.archive(accountId) }
    }

    val allTags: StateFlow<List<dev.tubolsillo.app.core.db.entity.TagEntity>> =
        tagRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<dev.tubolsillo.app.core.db.entity.CategoryEntity>> =
        categoryRepository.categoriesState

    /** Asigna la categoría de gasto a una transacción (null = sin categoría). */
    fun setTransactionCategory(transactionId: Long, categoryId: Long?, learnMerchant: Boolean = true) {
        viewModelScope.launch {
            transactionRepository.setUserCategory(transactionId, categoryId, learnMerchant)
        }
    }

    /** Reparte el gasto en categorías. */
    fun setSplits(transactionId: Long, parts: List<Pair<Long?, Long>>) {
        viewModelScope.launch { splitsRepository.setSplits(transactionId, parts) }
    }

    /** Etiqueta una transacción y opcionalmente aprende la regla del comercio. */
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

    fun updateMovement(
        transactionId: Long,
        description: String,
        amountMinor: Long,
        currencyCode: String,
        occurredAt: Long,
        accountId: Long,
    ) {
        viewModelScope.launch {
            transactionRepository.updateMovement(
                id = transactionId,
                description = description,
                amountMinor = amountMinor,
                currencyCode = currencyCode,
                occurredAt = occurredAt,
                accountId = accountId,
            )
        }
    }

    suspend fun isPurchaseWithInstallments(transactionId: Long): Boolean =
        cancelCasheaPurchase.isPurchase(transactionId)

    /** Motivo para no editar un movimiento que es aporte a una meta de ahorro. */
    suspend fun savingsContributionMessage(transactionId: Long): String? {
        val contribution = savingsRepository.contributionForTransaction(transactionId)
            ?: return null
        val name = savingsRepository.goalName(contribution.goalId) ?: "sin nombre"
        return "Es un aporte a la meta «" + name + "». Edítalo desde Metas."
    }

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
