package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.money.MinorConversion
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * Aplica los aportes mensuales automáticos que ya tocan hoy. Corre desde el
 * worker diario; si la meta está completa o la cuenta no tiene saldo suficiente,
 * omite el aporte sin marcar el mes para reintentar al día siguiente.
 */
class SavingsAutoContributionRunner(
    private val settings: SettingsRepository,
    private val savingsRepository: SavingsRepository,
    private val accountRepository: AccountRepository,
    private val rateProvider: RateProvider,
) {
    suspend fun runDue(nowMs: Long = nowMillis()) {
        val configs = settings.savingsAutoContributionsNow().filter { it.enabled }
        if (configs.isEmpty()) return
        val month = MonthBuckets.monthKey(nowMs)
        val goals = savingsRepository.observe().first().associateBy { it.id }
        val rates = rateProvider.ratesState.value

        for (config in configs) {
            if (!config.isDue(nowMs)) continue
            val goal = goals[config.goalId] ?: continue
            if (goal.isComplete) {
                settings.markSavingsAutoContributionApplied(config.goalId, month)
                continue
            }
            val account = config.accountId?.let { accountRepository.getById(it) } ?: continue
            if (!account.isActive) continue
            val amount = minOf(config.amountMinor, goal.remainingMinor)
            if (amount <= 0) {
                settings.markSavingsAutoContributionApplied(config.goalId, month)
                continue
            }
            val debit = if (account.currency.equals(goal.currency, ignoreCase = true)) {
                amount
            } else {
                MinorConversion.convert(
                    amountMinor = amount,
                    fromCurrency = goal.currency,
                    toCurrency = account.currency,
                    usdPerUnit = rates,
                ) ?: continue
            }
            val balance = account.lastBalanceMinor ?: 0L
            if (balance < debit) continue
            val result = savingsRepository.contributeFromAccount(
                goalId = goal.id,
                goalName = goal.name,
                goalCurrency = goal.currency,
                amountMinor = amount,
                accountId = account.id,
                usdPerUnit = rates,
            ) ?: continue
            settings.markSavingsAutoContributionApplied(config.goalId, month)
        }
    }
}
