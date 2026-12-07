package dev.tubolsillo.app.domain.usecase

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Transferencias entre cuentas propias: dos patas TRANSFER enlazadas que mueven
 * saldos, no cuentan como ingreso/gasto y se borran y restauran en bloque.
 */
class TransferUseCasesTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun accountRepository(db: TubolsilloDatabase) =
        AccountRepository(db.accountDao(), db.balanceSnapshotDao())

    private fun createTransfer(db: TubolsilloDatabase, converter: CurrencyConverter = FixedConverter()) =
        CreateTransfer(
            accountRepository = accountRepository(db),
            transactionDao = db.transactionDao(),
            transferPairDao = db.transferPairDao(),
            database = db,
            converter = converter,
        )

    private fun transactionRepository(db: TubolsilloDatabase): TransactionRepository =
        TransactionRepository(
            transactionDao = db.transactionDao(),
            tagDao = db.tagDao(),
            splitDao = db.splitDao(),
            transferPairDao = db.transferPairDao(),
            installmentDao = db.installmentDao(),
            savingsGoalDao = db.savingsGoalDao(),
            personalLoanDao = db.personalLoanDao(),
            database = db,
            ruleEngine = RuleEngine(db.categoryRuleDao()),
            rateProvider = RateProvider(db.currencyRateDao()),
            accountRepository = accountRepository(db),
            usdEquivalence = allocate(UsdEquivalence::class.java),
        )

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> allocate(clazz: Class<T>): T {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }

    private suspend fun account(
        db: TubolsilloDatabase,
        currency: String,
        balance: Long,
    ): Long = accountRepository(db).create(
        institution = Institution.BANESCO,
        name = "Cuenta " + currency,
        kind = AccountKind.CHECKING,
        currencyCode = currency,
        initialBalanceMinor = balance,
        creditLimitMinor = null,
    )

    @Test
    fun `crea dos patas transfer manuales, mueve saldos y no son gasto`() {
        runBlocking {
            val db = newDb()
            val usd = account(db, "USD", 10_000L)
            val ves = account(db, "VES", 500_000L)

            val result = createTransfer(db).execute(
                CreateTransfer.Request(
                    fromAccountId = usd,
                    toAccountId = ves,
                    amountOutMinor = 1_000L,
                    occurredAt = 1_000L,
                    description = "Cambio a bolívares",
                )
            )

            val out = db.transactionDao().getById(result.outTransactionId)!!
            val inn = db.transactionDao().getById(result.inTransactionId)!!
            assertEquals(-1_000L, out.amountMinor)
            assertEquals(100_000L, inn.amountMinor)
            assertEquals(TransactionCategory.TRANSFER.key, out.category)
            assertEquals(TransactionCategory.TRANSFER.key, inn.category)
            assertEquals(SourceType.MANUAL.key, out.source)
            assertEquals(SourceType.MANUAL.key, inn.source)
            assertEquals(result.pairId, out.transferPairId)
            assertEquals(result.pairId, inn.transferPairId)
            assertNotNull(db.transferPairDao().getById(result.pairId))

            assertEquals(9_000L, db.accountDao().getById(usd)!!.lastBalanceMinor)
            assertEquals(600_000L, db.accountDao().getById(ves)!!.lastBalanceMinor)

            val transactions = db.transactionDao().observeAll().first()
            val metrics = PeriodMetricsCalculator(TotalsCalculator())
                .compute(transactions, mapOf("USD" to 1.0, "VES" to 0.01))
            assertEquals(0.0, metrics.expenseUsd)
            assertEquals(0.0, metrics.incomeUsd)
            val budget = BudgetCalculator(TotalsCalculator()).monthData(
                month = "2026-11",
                transactions = transactions.map { TransactionWithTags(it, emptyList()) },
                budgets = emptyList(),
                rates = mapOf("USD" to 1.0, "VES" to 0.01),
                categoryById = emptyMap(),
            )
            assertEquals(0.0, budget.totalSpentUsd)
        }
    }

    @Test
    fun `borrar una pata y deshacer revierte y restaura las dos`() {
        runBlocking {
            val db = newDb()
            val usd = account(db, "USD", 10_000L)
            val ves = account(db, "VES", 500_000L)
            val result = createTransfer(db).execute(
                CreateTransfer.Request(
                    fromAccountId = usd,
                    toAccountId = ves,
                    amountOutMinor = 1_000L,
                    occurredAt = 1_000L,
                )
            )
            val repository = transactionRepository(db)

            val snapshot = assertNotNull(repository.snapshotForDelete(result.outTransactionId))
            repository.delete(result.outTransactionId)

            assertNull(db.transactionDao().getById(result.outTransactionId))
            assertNull(db.transactionDao().getById(result.inTransactionId))
            assertNull(db.transferPairDao().getById(result.pairId))
            assertEquals(10_000L, db.accountDao().getById(usd)!!.lastBalanceMinor)
            assertEquals(500_000L, db.accountDao().getById(ves)!!.lastBalanceMinor)

            repository.restore(snapshot)

            assertNotNull(db.transactionDao().getById(result.outTransactionId))
            assertNotNull(db.transactionDao().getById(result.inTransactionId))
            assertNotNull(db.transferPairDao().getById(result.pairId))
            assertEquals(9_000L, db.accountDao().getById(usd)!!.lastBalanceMinor)
            assertEquals(600_000L, db.accountDao().getById(ves)!!.lastBalanceMinor)
            assertEquals(
                result.pairId,
                db.transactionDao().getById(result.inTransactionId)!!.transferPairId,
            )
        }
    }

    @Test
    fun `misma moneda usa el mismo monto de entrada`() {
        runBlocking {
            val db = newDb()
            val from = account(db, "USD", 10_000L)
            val to = account(db, "USD", 0L)
            val result = createTransfer(db).execute(
                CreateTransfer.Request(
                    fromAccountId = from,
                    toAccountId = to,
                    amountOutMinor = 2_500L,
                    occurredAt = 1_000L,
                )
            )
            assertEquals(-2_500L, db.transactionDao().getById(result.outTransactionId)!!.amountMinor)
            assertEquals(2_500L, db.transactionDao().getById(result.inTransactionId)!!.amountMinor)
            assertEquals(7_500L, db.accountDao().getById(from)!!.lastBalanceMinor)
            assertEquals(2_500L, db.accountDao().getById(to)!!.lastBalanceMinor)
            assertTrue(
                db.transactionDao().observeAll().first()
                    .all { it.category == TransactionCategory.TRANSFER.key }
            )
        }
    }

    private class FixedConverter : CurrencyConverter {
        // 100 Bs. por dólar.
        private val usdPerUnit = mapOf("USD" to 1.0, "USDT" to 1.0, "VES" to 0.01)

        override suspend fun usdMinor(amountMinor: Long, currencyCode: String, epochMs: Long): Long? {
            val perUnit = usdPerUnit[currencyCode.uppercase()] ?: return null
            val major = amountMinor.toDouble() / Money.pow10(Currency.of(currencyCode).decimals)
            return (major * perUnit * 100).roundToLong()
        }

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long? {
            if (fromCurrency.equals(toCurrency, ignoreCase = true)) return amountMinor
            val usd = usdMinor(amountMinor, fromCurrency, epochMs) ?: return null
            if (toCurrency.equals("USD", true) || toCurrency.equals("USDT", true)) return usd
            val perUnit = usdPerUnit[toCurrency.uppercase()] ?: return null
            return (usd.toDouble() / 100.0 / perUnit *
                Money.pow10(Currency.of(toCurrency).decimals)).roundToLong()
        }
    }
}
