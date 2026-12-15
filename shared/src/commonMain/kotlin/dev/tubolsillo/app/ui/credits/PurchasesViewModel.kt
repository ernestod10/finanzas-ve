@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.tubolsillo.app.ui.credits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.platform.UndoRunner
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.PurchaseGroup
import dev.tubolsillo.app.domain.model.PurchasesBuilder
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CategoryRepository
import dev.tubolsillo.app.domain.repo.CreditsRepository
import dev.tubolsillo.app.domain.repo.DeletedTransaction
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.SplitsRepository
import dev.tubolsillo.app.domain.repo.TagRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CreateCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import dev.tubolsillo.app.domain.usecase.PayInstallment
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UpdateInstallment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Compras a cuotas de una línea BNPL concreta (Cashea, Ubii). */
class PurchasesViewModel(
    private val institutionKey: String,
    private val repository: CreditsRepository,
    private val accountRepository: AccountRepository,
    private val createCasheaPurchase: CreateCasheaPurchase,
    private val cancelCasheaPurchase: CancelCasheaPurchase,
    private val payInstallment: PayInstallment,
    private val updateInstallmentUseCase: UpdateInstallment,
    private val transactionRepository: TransactionRepository,
    private val converter: CurrencyConverter,
    private val tagRepository: TagRepository,
    private val categoryRepository: CategoryRepository,
    private val splitsRepository: SplitsRepository,
    private val savingsRepository: SavingsRepository,
    private val personalLoanDao: PersonalLoanDao,
    private val ruleEngine: RuleEngine,
    private val installmentDao: InstallmentDao,
    private val undoRunner: UndoRunner,
) : ViewModel() {

    private val institution = Institution.fromKey(institutionKey)

    /**
     * Cuenta BNPL de esta institución, aunque esté saldada y ya no aparezca en
     * el overview. Así no se crea una segunda cuenta al volver a comprar.
     */
    val account: StateFlow<AccountEntity?> = accountRepository.observeActive()
        .map { accounts ->
            accounts.firstOrNull {
                it.institution == institutionKey &&
                    AccountKind.fromKey(it.kind) == AccountKind.BNPL
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val accountId: StateFlow<Long?> = account
        .map { it?.id }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val creditItem: StateFlow<CreditItem?> = combine(
        accountId,
        repository.observe(),
    ) { id, overview ->
        id?.let { account -> overview.items.firstOrNull { it.accountId == account } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val item: StateFlow<CreditItem?> = creditItem

    val purchases: StateFlow<List<PurchaseGroup>> = creditItem
        .map { credit -> credit?.let { PurchasesBuilder.build(it) } ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val transactions: StateFlow<List<TransactionWithTags>> = accountId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else transactionRepository.observeWithTagsByAccount(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Solo cuentas líquidas: una deuda no paga otra deuda. */
    val liquidAccounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .map { accounts -> accounts.filter { !AccountKind.fromKey(it.kind).isDebt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allTags: StateFlow<List<TagEntity>> = tagRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<CategoryEntity>> = categoryRepository.categoriesState

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val deleted = mutableMapOf<Long, DeletedTransaction>()
    private val deletedTransactions = mutableMapOf<Long, DeletedTransaction>()
    private val deleteJobs = mutableMapOf<Long, CompletableDeferred<Unit>>()
    private val markingInFlight = mutableSetOf<Long>()
    private val installmentEditsInFlight = mutableSetOf<Long>()

    fun addPurchase(
        description: String,
        totalText: String,
        initialText: String,
        installments: Int,
        purchaseAt: Long,
        currency: String,
        initialPaymentAccountId: Long? = null,
    ) {
        val total = AmountNormalizer.parseMinor(totalText, currency) ?: return
        val initial = AmountNormalizer.parseMinor(initialText.ifBlank { "0" }, currency) ?: 0L
        if (total <= 0 || initial < 0 || initial >= total || installments !in listOf(3, 6, 9, 12)) {
            _events.tryEmit("Revisa los montos y el número de cuotas.")
            return
        }
        viewModelScope.launch {
            runCatching {
                val accountId = resolveAccountId()
                createCasheaPurchase.execute(
                    CreateCasheaPurchase.Request(
                        totalMinor = total,
                        initialMinor = initial,
                        installmentsCount = installments,
                        occurredAt = purchaseAt,
                        description = description.ifBlank { "Compra a cuotas" },
                        category = TransactionCategory.MERCHANT,
                        inputCurrency = currency,
                        initialPaymentAccountId = initialPaymentAccountId,
                        casheaAccountId = accountId,
                    )
                )
            }.onSuccess {
                _events.tryEmit(
                    "Compra agregada: " + installments + " cuotas cada 15 días."
                )
            }.onFailure {
                _events.tryEmit(it.message ?: "No se pudo agregar la compra.")
            }
        }
    }

    private suspend fun resolveAccountId(): Long {
        val existing = accountRepository.observeActive().first().firstOrNull {
            it.institution == institutionKey &&
                AccountKind.fromKey(it.kind) == AccountKind.BNPL
        }
        if (existing != null) return existing.id
        return accountRepository.create(
            institution = institution,
            name = institution.displayName,
            kind = AccountKind.BNPL,
            currencyCode = "USD",
            initialBalanceMinor = null,
            creditLimitMinor = null,
        )
    }

    suspend fun pay(
        installmentId: Long,
        fromAccountId: Long,
        amountText: String,
        fromCurrency: String,
        occurredAt: Long,
        allowMismatch: Boolean = false,
    ): Boolean {
        val amount = AmountNormalizer.parseMinor(amountText, fromCurrency)
        if (amount == null || amount <= 0L) {
            _events.tryEmit("Escribe un monto mayor que cero.")
            return false
        }
        return runCatching {
            payInstallment.execute(
                installmentId = installmentId,
                fromAccountId = fromAccountId,
                amountMinor = amount,
                occurredAt = occurredAt,
                allowMismatch = allowMismatch,
            )
        }.onFailure {
            _events.tryEmit(it.message ?: "No se pudo pagar la cuota.")
        }.isSuccess
    }

    suspend fun linkExisting(
        installmentId: Long,
        transactionId: Long,
        allowMismatch: Boolean = false,
    ): Boolean {
        return runCatching {
            payInstallment.linkExisting(installmentId, transactionId, allowMismatch)
        }.onFailure {
            _events.tryEmit(it.message ?: "No se pudo vincular el pago.")
        }.isSuccess
    }

    /** Revierte la cuota según lo guardado en la base, no según memoria. */
    suspend fun undoInstallment(installmentId: Long): Boolean {
        val done = runCatching { payInstallment.undoByInstallment(installmentId) }
            .getOrDefault(false)
        _events.tryEmit(
            if (done) "Pago deshecho." else "No se pudo deshacer el pago."
        )
        return done
    }

    suspend fun markPaid(installmentId: Long): Boolean {
        // Un doble toque no debe disparar dos marcas ni avisar de idempotencia.
        if (!markingInFlight.add(installmentId)) return false
        return try {
            runCatching { payInstallment.markPaid(installmentId) }
                .onFailure { _events.tryEmit("No se pudo marcar la cuota.") }
                .getOrDefault(false)
        } finally {
            markingInFlight.remove(installmentId)
        }
    }

    /** Elimina la compra completa y guarda el snapshot para el "Deshacer". */
    suspend fun deletePurchase(purchaseId: Long): Boolean {
        if (hasCapturedInstallment(purchaseId)) {
            _events.tryEmit(CAPTURED_PURCHASE_MESSAGE)
            return false
        }
        val snapshot = runCatching { cancelCasheaPurchase.cancel(purchaseId) }.getOrNull()
        if (snapshot == null) {
            _events.tryEmit("No se pudo eliminar la compra.")
            return false
        }
        deleted[purchaseId] = snapshot
        return true
    }

    fun undoDelete(purchaseId: Long) {
        undoRunner.run {
            val snapshot = deleted[purchaseId] ?: return@run
            runCatching { transactionRepository.restore(snapshot) }
                .onFailure { _events.tryEmit("No se pudo deshacer la eliminación.") }
            deleted.remove(purchaseId)
        }
    }

    suspend fun transactionWithTags(transactionId: Long): TransactionWithTags? =
        runCatching { transactionRepository.getWithTagsById(transactionId) }.getOrNull()

    suspend fun updateInstallment(
        installmentId: Long,
        amountMinor: Long,
        dueAt: Long? = null,
    ): Boolean {
        if (!installmentEditsInFlight.add(installmentId)) return false
        return try {
            runCatching {
                updateInstallmentUseCase.execute(installmentId, amountMinor, dueAt)
            }.onSuccess {
                _events.tryEmit("Cuota actualizada.")
            }.onFailure {
                _events.tryEmit(it.message ?: "No se pudo editar la cuota.")
            }.isSuccess
        } finally {
            installmentEditsInFlight.remove(installmentId)
        }
    }

    /** Asigna la categoría de gasto a una transacción (null = sin categoría). */
    fun setTransactionCategory(
        transactionId: Long,
        categoryId: Long?,
        learnMerchant: Boolean = true,
    ) {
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

    fun updateTransactionDetails(
        transactionId: Long,
        description: String,
        amountMinor: Long,
        currencyCode: String,
    ) {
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

    private suspend fun hasCapturedInstallment(purchaseId: Long): Boolean =
        installmentDao.getByTxId(purchaseId).any {
            InstallmentPaymentKind.fromKey(it.paymentKind) == InstallmentPaymentKind.CAPTURED
        }

    private suspend fun isCapturedPayment(transactionId: Long): Boolean =
        installmentDao.getByPaymentTxId(transactionId).any {
            InstallmentPaymentKind.fromKey(it.paymentKind) == InstallmentPaymentKind.CAPTURED
        }

    fun deleteTransaction(transactionId: Long) {
        val done = CompletableDeferred<Unit>()
        deleteJobs[transactionId] = done
        undoRunner.run {
            try {
                if (cancelCasheaPurchase.isPurchase(transactionId)) {
                    if (hasCapturedInstallment(transactionId)) {
                        _events.tryEmit(CAPTURED_PURCHASE_MESSAGE)
                        deletedTransactions.remove(transactionId)
                        deleteJobs.remove(transactionId)
                        return@run
                    }
                    val cancelled = cancelCasheaPurchase.cancel(transactionId)
                    if (cancelled == null) {
                        deletedTransactions.remove(transactionId)
                        deleteJobs.remove(transactionId)
                    } else {
                        deletedTransactions[transactionId] = cancelled
                    }
                } else {
                    if (isCapturedPayment(transactionId)) {
                        _events.tryEmit("Este movimiento es un pago avisado por el banco; no se puede eliminar.")
                        deletedTransactions.remove(transactionId)
                        deleteJobs.remove(transactionId)
                        return@run
                    }
                    val snapshot = transactionRepository.snapshotForDelete(transactionId)
                    if (snapshot == null) {
                        deletedTransactions.remove(transactionId)
                        deleteJobs.remove(transactionId)
                    } else {
                        transactionRepository.delete(transactionId)
                        deletedTransactions[transactionId] = snapshot
                    }
                }
            } finally {
                done.complete(Unit)
            }
        }
    }

    /** Restaura un movimiento borrado concreto (acción "Deshacer"). */
    fun undoDeleteTransaction(transactionId: Long) {
        undoRunner.run {
            deleteJobs[transactionId]?.await()
            val snapshot = deletedTransactions[transactionId] ?: return@run
            runCatching { transactionRepository.restore(snapshot) }
                .onFailure { _events.tryEmit("No se pudo deshacer la eliminación.") }
            deletedTransactions.remove(transactionId)
            deleteJobs.remove(transactionId)
        }
    }

    /** Candidatos para vincular la cuota a un movimiento existente. */
    suspend fun paymentCandidates(
        installmentId: Long,
        windowDays: Int,
    ): List<InstallmentPaymentMatcher.Candidate> =
        runCatching { repository.paymentCandidates(installmentId, windowDays) }
            .getOrDefault(emptyList())

    /** Equivalente de [amountMinor] entre monedas con la tasa del día. */
    suspend fun previewAmount(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        at: Long,
    ): Long? = runCatching {
        converter.convertMinor(amountMinor, fromCurrency, toCurrency, at)
    }.getOrNull()
}

private const val CAPTURED_PURCHASE_MESSAGE =
    "Esta compra tiene un pago avisado por el banco; no se puede eliminar completa."

internal fun movementAmountEditBlockedReason(
    savingsMessage: String?,
    loanMessage: String?,
    hasInstallments: Boolean,
    isTransferLeg: Boolean,
): String? = savingsMessage ?: loanMessage ?: when {
    hasInstallments -> "Es la compra: edita sus cuotas en Compras."
    isTransferLeg -> "Es parte de un pago o transferencia; edita el monto desde la cuota."
    else -> null
}
