package dev.tubolsillo.app.ui.savings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.MinorConversion
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SavingsGoalView
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.RateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Objetivos de ahorro: metas, aportes y cuánto falta por mes. */
class SavingsViewModel(
    private val repository: SavingsRepository,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val rateProvider: RateProvider,
) : ViewModel() {

    val goals: StateFlow<List<SavingsGoalView>> = repository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Cuentas donde se puede apartar: el aporte sale de una de ellas. */
    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** USD por unidad de cada moneda, para mostrar el equivalente del aporte. */
    val rates: StateFlow<Map<String, Double>> = rateProvider.ratesState

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun clearMessage() {
        _message.value = null
    }

    fun addGoal(name: String, targetText: String, deadlineAt: Long?, currency: String = "USD") {
        val target = AmountNormalizer.parseMinor(targetText, currency) ?: return
        if (name.isBlank() || target <= 0) {
            _message.value = "Escribe un nombre y un monto mayor que cero."
            return
        }
        viewModelScope.launch {
            repository.addGoal(name, target, currency, deadlineAt)
            _message.value = "Objetivo «$name» creado."
        }
    }

    fun contribute(goal: SavingsGoalView, amountText: String, accountId: Long? = null) {
        val amount = AmountNormalizer.parseMinor(amountText, goal.currency) ?: return
        if (amount <= 0) return
        viewModelScope.launch {
            val account = accountId?.let { accountRepository.getById(it) }
            val conversionAccount = account?.takeIf {
                !it.currency.equals(goal.currency, ignoreCase = true)
            }
            if (conversionAccount == null) {
                repository.contribute(
                    goalId = goal.id,
                    goalName = goal.name,
                    amountMinor = amount,
                    currency = goal.currency,
                    accountId = accountId,
                )
                _message.value = if (accountId != null) {
                    "Aporte registrado en «${goal.name}» y descontado de la cuenta."
                } else {
                    "Aporte registrado en «${goal.name}»."
                }
                return@launch
            }

            val converted = MinorConversion.convert(
                amountMinor = amount,
                fromCurrency = goal.currency,
                toCurrency = conversionAccount.currency,
                usdPerUnit = rateProvider.ratesState.value,
            )
            if (converted == null) {
                _message.value = "No hay tasa para convertir a " + conversionAccount.currency +
                    ". Actualiza las tasas e inténtalo de nuevo."
                return@launch
            }

            val signed = -kotlin.math.abs(converted)
            val txId = transactionRepository.insertManual(
                accountId = conversionAccount.id,
                amountMinor = signed,
                currencyCode = conversionAccount.currency,
                description = "Aporte a " + goal.name,
                category = TransactionCategory.TRANSFER,
            )
            accountRepository.applyTransactionDelta(
                conversionAccount.id,
                signed,
                conversionAccount.currency,
            )
            repository.contribute(
                goalId = goal.id,
                goalName = goal.name,
                amountMinor = amount,
                currency = goal.currency,
                accountId = null,
                existingTxId = txId,
            )
            _message.value = "Aporte registrado en «${goal.name}» y descontado de " +
                conversionAccount.name + "."
        }
    }

    /** Alta de cuenta desde el diálogo de aportes cuando no hay ninguna. */
    fun addAccount(
        institution: Institution,
        name: String,
        kind: AccountKind,
        currencyCode: String,
        initialBalanceMinor: Long?,
        creditLimitMinor: Long?,
        colorHex: String?,
    ) {
        viewModelScope.launch {
            accountRepository.create(
                institution = institution,
                name = name,
                kind = kind,
                currencyCode = currencyCode,
                initialBalanceMinor = initialBalanceMinor,
                creditLimitMinor = creditLimitMinor,
                colorHex = colorHex,
            )
        }
    }

    fun archive(goal: SavingsGoalView) {
        viewModelScope.launch {
            repository.archive(goal.id)
        }
    }

    /** Deshace el archivo: el objetivo vuelve con sus aportes. */
    fun restore(goal: SavingsGoalView) {
        viewModelScope.launch {
            repository.restore(goal.id)
            _message.value = "Objetivo «${goal.name}» restaurado."
        }
    }

    fun now(): Long = nowMillis()
}
