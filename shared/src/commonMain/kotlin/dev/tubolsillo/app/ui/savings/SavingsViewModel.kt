package dev.tubolsillo.app.ui.savings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.MinorConversion
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.platform.BackgroundScheduler
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SavingsAutoContribution
import dev.tubolsillo.app.domain.model.SavingsGoalView
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.RateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Mensaje de la pantalla con un posible "Deshacer" del último aporte. */
data class SavingsMessage(
    val text: String,
    val undoContributionTxId: Long? = null,
)

/** Objetivos de ahorro: metas, aportes y cuánto falta por mes. */
class SavingsViewModel(
    private val repository: SavingsRepository,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val rateProvider: RateProvider,
    private val settings: SettingsRepository,
    private val backgroundScheduler: BackgroundScheduler,
) : ViewModel() {

    val goals: StateFlow<List<SavingsGoalView>> = repository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Cuentas donde se puede apartar: el aporte sale de una de ellas. */
    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** USD por unidad de cada moneda, para mostrar el equivalente del aporte. */
    val rates: StateFlow<Map<String, Double>> = rateProvider.ratesState

    private val _message = MutableStateFlow<SavingsMessage?>(null)
    val message: StateFlow<SavingsMessage?> = _message.asStateFlow()

    /** Aportes mensuales automáticos configurados por meta. */
    val autoContributions: StateFlow<List<SavingsAutoContribution>> =
        settings.savingsAutoContributions

    fun clearMessage() {
        _message.value = null
    }

    fun addGoal(name: String, targetText: String, deadlineAt: Long?, currency: String = "USD") {
        val target = AmountNormalizer.parseMinor(targetText, currency) ?: return
        if (name.isBlank() || target <= 0) {
            _message.value = SavingsMessage("Escribe un nombre y un monto mayor que cero.")
            return
        }
        viewModelScope.launch {
            repository.addGoal(name, target, currency, deadlineAt)
            _message.value = SavingsMessage("Objetivo «$name» creado.")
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
                    SavingsMessage("Aporte registrado en «${goal.name}» y descontado de la cuenta.")
                } else {
                    SavingsMessage("Aporte registrado en «${goal.name}».")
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
                _message.value = SavingsMessage(
                    "No hay tasa para convertir a " + conversionAccount.currency +
                        ". Actualiza las tasas e inténtalo de nuevo.",
                )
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
            _message.value = SavingsMessage(
                "Aporte registrado en «${goal.name}» y descontado de " +
                    conversionAccount.name + ".",
            )
        }
    }

    /**
     * Un toque: aparta el aporte mensual sugerido (o lo que falte) desde la
     * primera cuenta en la moneda de la meta, o cualquier cuenta si no hay.
     */
    fun contributeSuggested(goal: SavingsGoalView) {
        val now = now()
        val suggested = goal.suggestedPerMonth(now) ?: return
        val amount = minOf(suggested, goal.remainingMinor).coerceAtLeast(1L)
        if (goal.isComplete) return
        viewModelScope.launch {
            val active = accountRepository.observeActive().first()
            val origin = active.firstOrNull {
                it.currency.equals(goal.currency, ignoreCase = true)
            } ?: active.firstOrNull()
            if (origin == null) {
                _message.value = SavingsMessage(
                    "Crea una cuenta para apartar el aporte de «${goal.name}».",
                )
                return@launch
            }
            val result = repository.contributeFromAccount(
                goalId = goal.id,
                goalName = goal.name,
                goalCurrency = goal.currency,
                amountMinor = amount,
                accountId = origin.id,
                usdPerUnit = rateProvider.ratesState.value,
            )
            if (result == null) {
                _message.value = SavingsMessage(
                    "No se pudo registrar el aporte. Revisa la tasa o la cuenta.",
                )
                return@launch
            }
            _message.value = SavingsMessage(
                text = "Aporte de " + MoneyFormatter.formatMinor(amount, goal.currency) +
                    " en «${goal.name}» desde ${origin.name}.",
                undoContributionTxId = result.transactionId,
            )
        }
    }

    fun undoContribution(transactionId: Long) {
        viewModelScope.launch {
            transactionRepository.delete(transactionId)
            _message.value = SavingsMessage("Aporte deshecho.")
        }
    }

    /** Programa (o actualiza) el aporte mensual automático de una meta. */
    fun saveAutoContribution(
        goal: SavingsGoalView,
        amountText: String,
        dayText: String,
        accountId: Long?,
    ) {
        val amount = AmountNormalizer.parseMinor(amountText, goal.currency) ?: return
        val day = dayText.toIntOrNull()?.coerceIn(1, 31) ?: return
        if (amount <= 0 || accountId == null) {
            _message.value = SavingsMessage(
                "Escribe un monto mayor que cero, el día y la cuenta de origen.",
            )
            return
        }
        viewModelScope.launch {
            settings.saveSavingsAutoContribution(
                SavingsAutoContribution(
                    goalId = goal.id,
                    amountMinor = amount,
                    currency = goal.currency,
                    dayOfMonth = day,
                    accountId = accountId,
                )
            )
            backgroundScheduler.scheduleSavingsAutoContribution()
            _message.value = SavingsMessage(
                "Aporte mensual programado para «${goal.name}».",
            )
        }
    }

    fun removeAutoContribution(goal: SavingsGoalView) {
        viewModelScope.launch {
            settings.removeSavingsAutoContribution(goal.id)
            val anyLeft = settings.savingsAutoContributionsNow().any { it.enabled }
            if (!anyLeft) backgroundScheduler.cancelSavingsAutoContribution()
            _message.value = SavingsMessage(
                "Aporte mensual desactivado para «${goal.name}».",
            )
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
            _message.value = SavingsMessage("Objetivo «${goal.name}» restaurado.")
        }
    }

    fun now(): Long = nowMillis()
}
