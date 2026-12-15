package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.dao.SavingsGoalDao
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.money.MinorConversion
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.SavingsBuilder
import dev.tubolsillo.app.domain.model.SavingsGoalView
import dev.tubolsillo.app.domain.model.TransactionCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** Resultado de un aporte que descuenta una cuenta. */
data class SavingsContributionResult(
    val contributionId: Long,
    val transactionId: Long?,
    val debitMinor: Long?,
    val debitCurrency: String?,
    val accountName: String?,
)

/** Objetivos de ahorro y sus aportes (todo local, sin cuentas ni backend). */
class SavingsRepository(
    private val savingsGoalDao: SavingsGoalDao,
    private val transactionRepository: TransactionRepository,
    private val accountRepository: AccountRepository,
) {
    fun observe(): Flow<List<SavingsGoalView>> = combine(
        savingsGoalDao.observeGoals(),
        savingsGoalDao.observeContributions(),
    ) { goals, contributions ->
        SavingsBuilder.build(goals, contributions)
    }.flowOn(Dispatchers.Default)

    suspend fun addGoal(name: String, targetMinor: Long, currency: String, deadlineAt: Long?): Long =
        savingsGoalDao.insertGoal(
            SavingsGoalEntity(
                name = name.trim(),
                targetMinor = targetMinor,
                currency = currency,
                deadlineAt = deadlineAt,
                createdAt = nowMillis(),
            )
        )

    /**
     * Aparta dinero para un objetivo. Si se indica [accountId], además crea el
     * movimiento en esa cuenta (categoría TRANSFER, que el presupuesto y las
     * estadísticas ignoran) y descuenta el saldo: el dinero no aparece dos
     * veces, sale de la cuenta y queda en la meta.
     */
    suspend fun contribute(
        goalId: Long,
        goalName: String,
        amountMinor: Long,
        currency: String,
        accountId: Long? = null,
        /** Movimiento ya creado que descuenta la cuenta (aporte cross-currency). */
        existingTxId: Long? = null,
    ): Long {
        val signed = -kotlin.math.abs(amountMinor)
        val txId = if (accountId != null) {
            transactionRepository.insertManual(
                accountId = accountId,
                amountMinor = signed,
                currencyCode = currency,
                description = "Aporte a $goalName",
                category = TransactionCategory.TRANSFER,
            ).also {
                accountRepository.applyTransactionDelta(accountId, signed, currency)
            }
        } else {
            existingTxId
        }
        return savingsGoalDao.insertContribution(
            SavingsContributionEntity(
                goalId = goalId,
                amountMinor = kotlin.math.abs(amountMinor),
                contributedAt = nowMillis(),
                txId = txId,
            )
        )
    }

    /**
     * Aporte en la moneda de la meta descontado de una cuenta (misma moneda o
     * convertido con [usdPerUnit]). Devuelve null si la cuenta no existe o no
     * hay tasa para convertir.
     */
    suspend fun contributeFromAccount(
        goalId: Long,
        goalName: String,
        goalCurrency: String,
        amountMinor: Long,
        accountId: Long,
        usdPerUnit: Map<String, Double>,
    ): SavingsContributionResult? {
        val account = accountRepository.getById(accountId) ?: return null
        if (!account.isActive) return null
        val debit = if (account.currency.equals(goalCurrency, ignoreCase = true)) {
            amountMinor
        } else {
            MinorConversion.convert(
                amountMinor = amountMinor,
                fromCurrency = goalCurrency,
                toCurrency = account.currency,
                usdPerUnit = usdPerUnit,
            ) ?: return null
        }
        if (debit <= 0) return null
        val signed = -kotlin.math.abs(debit)
        val txId = transactionRepository.insertManual(
            accountId = account.id,
            amountMinor = signed,
            currencyCode = account.currency,
            description = "Aporte a $goalName",
            category = TransactionCategory.TRANSFER,
        )
        accountRepository.applyTransactionDelta(account.id, signed, account.currency)
        val contributionId = savingsGoalDao.insertContribution(
            SavingsContributionEntity(
                goalId = goalId,
                amountMinor = kotlin.math.abs(amountMinor),
                contributedAt = nowMillis(),
                txId = txId,
            )
        )
        return SavingsContributionResult(
            contributionId = contributionId,
            transactionId = txId,
            debitMinor = debit,
            debitCurrency = account.currency,
            accountName = account.name,
        )
    }

    suspend fun archive(goalId: Long) = savingsGoalDao.archiveGoal(goalId)

    /** Deshace un archivo: el objetivo vuelve con sus aportes intactos. */
    suspend fun restore(goalId: Long) = savingsGoalDao.restoreGoal(goalId)

    /** Aporte vinculado a un movimiento, si ese movimiento es un aporte. */
    suspend fun contributionForTransaction(txId: Long): SavingsContributionEntity? =
        savingsGoalDao.getContributionByTxId(txId)

    suspend fun goalName(goalId: Long): String? = savingsGoalDao.getGoalById(goalId)?.name
}
