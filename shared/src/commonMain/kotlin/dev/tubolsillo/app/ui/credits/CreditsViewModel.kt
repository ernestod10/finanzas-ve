package dev.tubolsillo.app.ui.credits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.CreditsOverview
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CreditsRepository
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.CreateCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import dev.tubolsillo.app.domain.usecase.PayInstallment
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Deudas vivas (tarjetas, Cashea y cuotas) con su próxima fecha de pago. */
class CreditsViewModel(
    private val repository: CreditsRepository,
    private val accountRepository: AccountRepository,
    private val createCasheaPurchase: CreateCasheaPurchase,
    private val payInstallment: PayInstallment,
    private val converter: CurrencyConverter,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val ubiiEnabled: StateFlow<Boolean> = settingsRepository.ubiiEnabled

    val overview: StateFlow<CreditsOverview> = repository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CreditsOverview())

    val pendingInstallments: StateFlow<List<InstallmentEntity>> =
        repository.observePendingInstallments()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Solo cuentas líquidas: una deuda no paga otra deuda. */
    val liquidAccounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .map { accounts -> accounts.filter { !AccountKind.fromKey(it.kind).isDebt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /**
     * Compra de Cashea con devengo: el total se registra UNA vez como gasto en
     * la línea BNPL y el resto se reparte en cuotas quincenales.
     */
    fun addCasheaPurchase(
        description: String,
        totalText: String,
        initialText: String,
        installments: Int,
        purchaseAt: Long,
        currencyCode: String,
        initialPaymentAccountId: Long? = null,
    ) {
        val total = AmountNormalizer.parseMinor(totalText, currencyCode) ?: return
        val initial = AmountNormalizer.parseMinor(initialText.ifBlank { "0" }, currencyCode) ?: 0L
        if (total <= 0 || initial < 0 || initial >= total || installments !in listOf(3, 6, 9, 12)) {
            _events.tryEmit("Revisa los montos y el número de cuotas.")
            return
        }
        viewModelScope.launch {
            runCatching {
                createCasheaPurchase.execute(
                    CreateCasheaPurchase.Request(
                        totalMinor = total,
                        initialMinor = initial,
                        installmentsCount = installments,
                        occurredAt = purchaseAt,
                        description = description.ifBlank { "Compra en Cashea" },
                        category = TransactionCategory.MERCHANT,
                        inputCurrency = currencyCode,
                        initialPaymentAccountId = initialPaymentAccountId,
                    )
                )
            }.onSuccess {
                _events.tryEmit(
                    "Compra de Cashea agregada: " + installments + " cuotas cada 15 días."
                )
            }.onFailure {
                _events.tryEmit(it.message ?: "No se pudo agregar la compra.")
            }
        }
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
        val done = runCatching { payInstallment.markPaid(installmentId) }.getOrDefault(false)
        if (!done) _events.tryEmit("La cuota ya estaba pagada.")
        return done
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

    fun setLimit(accountId: Long, currency: String, text: String) {
        val minor = AmountNormalizer.parseMinor(text, currency) ?: return
        if (minor <= 0) return
        viewModelScope.launch { accountRepository.updateCreditLimit(accountId, minor) }
    }
}
