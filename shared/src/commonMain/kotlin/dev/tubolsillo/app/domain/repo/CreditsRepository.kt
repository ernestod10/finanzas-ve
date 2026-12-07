package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.CreditsBuilder
import dev.tubolsillo.app.domain.model.CreditsOverview
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SuggestedPayment
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Deudas vivas: tarjetas de crédito, Cashea y compras a cuotas, con el monto y
 * la próxima fecha de pago. La deuda sale del saldo de la cuenta; las cuotas
 * son su desglose y la descripción de cada compra sale de la transacción por
 * [InstallmentEntity.txId].
 *
 * También busca un pago parecido para las cuotas pendientes (ventana de 5
 * días): es solo una sugerencia para la pantalla, nunca vincula sola.
 */
class CreditsRepository(
    private val accountRepository: AccountRepository,
    private val installmentDao: InstallmentDao,
    private val transactionDao: TransactionDao,
    private val converter: CurrencyConverter,
) {
    fun observe(): Flow<CreditsOverview> = combine(
        accountRepository.observeActive(),
        installmentDao.observeAll(),
        transactionDao.observeAll(),
        recentExpenses(),
    ) { accounts, installments, transactions, expenses ->
        val accountsById = accounts.associateBy { it.id }
        val linkedTxIds = installments.mapNotNull { it.paymentTxId }.toSet()
        val today = nowMillis()
        // Las tasas se resuelven una vez por emisión y por moneda de cuota.
        val sourcesByCurrency = mutableMapOf<String, List<InstallmentPaymentMatcher.Source>>()
        suspend fun sourcesFor(currency: String): List<InstallmentPaymentMatcher.Source> =
            sourcesByCurrency.getOrPut(currency) {
                expenses.mapNotNull { tx ->
                    val account = accountsById[tx.accountId] ?: return@mapNotNull null
                    if (dev.tubolsillo.app.domain.model.AccountKind.fromKey(account.kind).isDebt) {
                        return@mapNotNull null
                    }
                    if (tx.id in linkedTxIds) return@mapNotNull null
                    val category =
                        dev.tubolsillo.app.domain.model.TransactionCategory.fromKey(tx.category)
                    if (category == dev.tubolsillo.app.domain.model.TransactionCategory.TRANSFER ||
                        category == dev.tubolsillo.app.domain.model.TransactionCategory.LOAN
                    ) {
                        return@mapNotNull null
                    }
                    val converted = if (tx.currency.equals(currency, ignoreCase = true)) {
                        -tx.amountMinor
                    } else {
                        converter.convertMinor(-tx.amountMinor, tx.currency, currency, tx.occurredAt)
                            ?: return@mapNotNull null
                    }
                    InstallmentPaymentMatcher.Source(
                        transactionId = tx.id,
                        accountId = tx.accountId,
                        accountName = account.name,
                        occurredAt = tx.occurredAt,
                        description = tx.description,
                        amountMinor = tx.amountMinor,
                        currency = tx.currency,
                        amountInInstallmentCurrencyMinor = converted,
                    )
                }
            }
        val suggestions = buildMap {
            installments
                .filter { InstallmentStatus.fromKey(it.status) == InstallmentStatus.PENDING }
                .forEach { installment ->
                    val candidate = InstallmentPaymentMatcher.rank(
                        installmentAmountMinor = installment.amountMinor,
                        installmentCurrency = installment.currency,
                        dueAt = installment.dueAt,
                        todayMs = today,
                        sources = sourcesFor(installment.currency),
                        windowDays = 5,
                        afterDays = 5,
                    ).firstOrNull { it.matches } ?: return@forEach
                    put(
                        installment.id,
                        SuggestedPayment(
                            transactionId = candidate.transactionId,
                            accountName = candidate.accountName,
                            occurredAt = candidate.occurredAt,
                            amountMinor = candidate.amountMinor,
                            currency = candidate.currency,
                            amountInInstallmentCurrencyMinor =
                                candidate.amountInInstallmentCurrencyMinor,
                        ),
                    )
                }
        }
        CreditsBuilder.build(
            accounts = accounts,
            installmentsByAccount = installments.groupBy { it.accountId },
            transactionsById = transactions.associateBy { it.id },
            todayMs = today,
            suggestionsByInstallment = suggestions,
        )
    }
        .flowOn(Dispatchers.Default)

    private fun recentExpenses(): Flow<List<TransactionEntity>> = flow {
        emitAll(transactionDao.observeExpensesSince(nowMillis() - EXPENSE_WINDOW_MS))
    }

    fun observePendingInstallments(): Flow<List<InstallmentEntity>> =
        installmentDao.observePending()

    /** Candidatos para vincular una cuota a un pago existente. */
    suspend fun paymentCandidates(
        installmentId: Long,
        windowDays: Int,
    ): List<InstallmentPaymentMatcher.Candidate> {
        val installment = installmentDao.getById(installmentId) ?: return emptyList()
        val accountsById = accountRepository.observeActive().first().associateBy { it.id }
        val installments = installmentDao.getAllForExport()
        return InstallmentPaymentMatcher.find(
            installmentAmountMinor = installment.amountMinor,
            installmentCurrency = installment.currency,
            dueAt = installment.dueAt,
            todayMs = nowMillis(),
            transactions = transactionDao.getExpensesSince(nowMillis() - EXPENSE_WINDOW_MS),
            accountsById = accountsById,
            converter = converter,
            linkedTxIds = installments.mapNotNull { it.paymentTxId }.toSet(),
            windowDays = windowDays,
        )
    }

    private companion object {
        const val EXPENSE_WINDOW_MS = 60L * 86_400_000L
    }
}
