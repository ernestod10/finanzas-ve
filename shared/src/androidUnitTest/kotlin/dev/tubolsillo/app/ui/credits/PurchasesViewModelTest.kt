package dev.tubolsillo.app.ui.credits

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.core.platform.UndoRunner
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CategoryRepository
import dev.tubolsillo.app.domain.repo.CreditsRepository
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.SplitsRepository
import dev.tubolsillo.app.domain.repo.TagRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CreateCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.PayInstallment
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UpdateInstallment
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PurchasesViewModelTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun accountRepository(db: TubolsilloDatabase) =
        AccountRepository(db.accountDao(), db.balanceSnapshotDao())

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

    private fun updateInstallment(
        db: TubolsilloDatabase,
        converter: CurrencyConverter = FixedConverter(),
    ) = UpdateInstallment(
        accountRepository = accountRepository(db),
        installmentDao = db.installmentDao(),
        transactionDao = db.transactionDao(),
        transferPairDao = db.transferPairDao(),
        database = db,
        converter = converter,
        usdEquivalence = allocate(UsdEquivalence::class.java),
    )

    private fun payInstallment(db: TubolsilloDatabase): PayInstallment =
        PayInstallment(
            accountRepository = accountRepository(db),
            transactionDao = db.transactionDao(),
            transferPairDao = db.transferPairDao(),
            installmentDao = db.installmentDao(),
            personalLoanDao = db.personalLoanDao(),
            database = db,
            converter = FixedConverter(),
        )

    private fun viewModel(
        db: TubolsilloDatabase,
        updateUseCase: UpdateInstallment = updateInstallment(db),
    ): PurchasesViewModel {
        val accountRepository = accountRepository(db)
        val transactionRepository = transactionRepository(db)
        val converter = FixedConverter()
        return PurchasesViewModel(
            institutionKey = Institution.CASHEA.key,
            repository = CreditsRepository(
                accountRepository = accountRepository,
                installmentDao = db.installmentDao(),
                transactionDao = db.transactionDao(),
                converter = converter,
            ),
            accountRepository = accountRepository,
            createCasheaPurchase = CreateCasheaPurchase(
                accountRepository = accountRepository,
                transactionDao = db.transactionDao(),
                transferPairDao = db.transferPairDao(),
                installmentDao = db.installmentDao(),
                database = db,
                converter = converter,
            ),
            cancelCasheaPurchase = CancelCasheaPurchase(
                accountRepository = accountRepository,
                transactionDao = db.transactionDao(),
                transferPairDao = db.transferPairDao(),
                installmentDao = db.installmentDao(),
                tagDao = db.tagDao(),
                splitDao = db.splitDao(),
                database = db,
            ),
            payInstallment = payInstallment(db),
            updateInstallmentUseCase = updateUseCase,
            transactionRepository = transactionRepository,
            converter = converter,
            tagRepository = TagRepository(db.tagDao()),
            categoryRepository = CategoryRepository(db.categoryDao()),
            splitsRepository = SplitsRepository(db.splitDao(), db),
            savingsRepository = SavingsRepository(
                db.savingsGoalDao(),
                transactionRepository,
                accountRepository,
            ),
            personalLoanDao = db.personalLoanDao(),
            ruleEngine = RuleEngine(db.categoryRuleDao()),
            installmentDao = db.installmentDao(),
            undoRunner = UndoRunner(),
        )
    }

    private suspend fun casheaAccount(db: TubolsilloDatabase, balance: Long = 0L): Long =
        accountRepository(db).create(
            institution = Institution.CASHEA,
            name = "Cashea",
            kind = AccountKind.BNPL,
            currencyCode = "USD",
            initialBalanceMinor = balance,
            creditLimitMinor = null,
        )

    private suspend fun checkingAccount(db: TubolsilloDatabase, balance: Long): Long =
        accountRepository(db).create(
            institution = Institution.BANCARIBE,
            name = "Cuenta",
            kind = AccountKind.CHECKING,
            currencyCode = "USD",
            initialBalanceMinor = balance,
            creditLimitMinor = null,
        )

    private suspend fun insertTx(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long,
        source: SourceType = SourceType.MANUAL,
        category: TransactionCategory = TransactionCategory.OTHER,
        transferPairId: Long? = null,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = 1_000L,
            amountMinor = amountMinor,
            currency = "USD",
            description = "Movimiento",
            rawDescription = "Movimiento",
            category = category.key,
            status = "CONFIRMED",
            source = source.key,
            transferPairId = transferPairId,
        )
    )

    @Test
    fun `borrar compra con cuota capturada se bloquea`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = newDb()
        try {
            val casheaId = casheaAccount(db, balance = -5_000L)
            val purchaseId = insertTx(
                db, casheaId, -5_000L,
                category = TransactionCategory.MERCHANT,
            )
            val capturedId = insertTx(
                db, casheaId, 5_000L,
                source = SourceType.NOTIFICATION,
                category = TransactionCategory.TRANSFER,
            )
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    txId = purchaseId,
                    paymentTxId = capturedId,
                    paymentKind = InstallmentPaymentKind.CAPTURED.key,
                )
            )
            val vm = viewModel(db)
            val messages = CopyOnWriteArrayList<String>()
            val collector = CoroutineScope(Dispatchers.Default).launch {
                vm.events.collect { messages += it }
            }
            try {
                vm.deleteTransaction(purchaseId)
                withTimeout(5_000) {
                    while (messages.none { it.contains("no se puede eliminar") }) delay(10)
                }
            } finally {
                collector.cancel()
            }
            assertNotNull(db.transactionDao().getById(purchaseId))
            assertNotNull(db.transactionDao().getById(capturedId))
            assertEquals("PAID", db.installmentDao().getById(installmentId)!!.status)
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun `borrar movimiento de pago capturado se bloquea`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = newDb()
        try {
            val casheaId = casheaAccount(db, balance = -5_000L)
            val capturedId = insertTx(
                db, casheaId, 5_000L,
                source = SourceType.NOTIFICATION,
                category = TransactionCategory.TRANSFER,
            )
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = capturedId,
                    paymentKind = InstallmentPaymentKind.CAPTURED.key,
                )
            )
            val vm = viewModel(db)
            val messages = CopyOnWriteArrayList<String>()
            val collector = CoroutineScope(Dispatchers.Default).launch {
                vm.events.collect { messages += it }
            }
            try {
                vm.deleteTransaction(capturedId)
                withTimeout(5_000) {
                    while (messages.none { it.contains("avisado por el banco") }) delay(10)
                }
            } finally {
                collector.cancel()
            }
            assertNotNull(db.transactionDao().getById(capturedId))
            assertEquals("PAID", db.installmentDao().getById(installmentId)!!.status)
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun `borrar y deshacer un movimiento desde el viewmodel restaura la fila`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = newDb()
        try {
            val casheaId = casheaAccount(db, balance = 0L)
            val txId = insertTx(db, casheaId, -1_000L)
            val vm = viewModel(db)

            vm.deleteTransaction(txId)
            withTimeout(5_000) {
                while (db.transactionDao().getById(txId) != null) delay(10)
            }
            assertNull(db.transactionDao().getById(txId))

            vm.undoDeleteTransaction(txId)
            withTimeout(5_000) {
                while (db.transactionDao().getById(txId) == null) delay(10)
            }
            assertNotNull(db.transactionDao().getById(txId))
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun `doble submit de la misma cuota solo ejecuta la primera`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = newDb()
        try {
            val checkingId = checkingAccount(db, balance = 10_000L)
            val casheaId = casheaAccount(db, balance = -5_000L)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PENDING",
                )
            )
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val inTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)
            val inTx = assertNotNull(db.transactionDao().getById(inTxId))
            val pair = assertNotNull(
                db.transferPairDao().getById(assertNotNull(inTx.transferPairId))
            )
            val outTx = assertNotNull(db.transactionDao().getById(pair.outTransactionId))
            db.transactionDao().update(outTx.copy(currency = "VES"))

            val gated = GatedConverter()
            val vm = viewModel(db, updateInstallment(db, gated))
            val first = CoroutineScope(Dispatchers.Default).async {
                vm.updateInstallment(installmentId, 6_000L)
            }
            withTimeout(5_000) { gated.started.await() }
            val second = vm.updateInstallment(installmentId, 7_000L)
            assertFalse(second)
            gated.gate.complete(Unit)
            assertTrue(withTimeout(5_000) { first.await() })
            assertEquals(6_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
        } finally {
            Dispatchers.resetMain()
            db.close()
        }
    }

    private class GatedConverter : CurrencyConverter {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        override suspend fun usdMinor(
            amountMinor: Long,
            currencyCode: String,
            epochMs: Long,
        ): Long? = amountMinor

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long? {
            started.complete(Unit)
            gate.await()
            return amountMinor
        }
    }

    private class FixedConverter : CurrencyConverter {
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

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> allocate(clazz: Class<T>): T {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }
}
