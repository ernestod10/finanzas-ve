@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.tubolsillo.app.ui.credits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.PurchaseGroup
import dev.tubolsillo.app.domain.model.PurchasesBuilder
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CreditsRepository
import dev.tubolsillo.app.domain.repo.DeletedTransaction
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CreateCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import dev.tubolsillo.app.domain.usecase.PayInstallment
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
    private val transactionRepository: TransactionRepository,
    private val converter: CurrencyConverter,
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

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val deleted = mutableMapOf<Long, DeletedTransaction>()
    private val markingInFlight = mutableSetOf<Long>()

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
        val snapshot = runCatching { cancelCasheaPurchase.cancel(purchaseId) }.getOrNull()
        if (snapshot == null) {
            _events.tryEmit("No se pudo eliminar la compra.")
            return false
        }
        deleted[purchaseId] = snapshot
        return true
    }

    suspend fun undoDelete(purchaseId: Long): Boolean {
        val snapshot = deleted.remove(purchaseId) ?: return false
        return runCatching { transactionRepository.restore(snapshot) }
            .onFailure { _events.tryEmit("No se pudo deshacer la eliminación.") }
            .isSuccess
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
