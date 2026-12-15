package dev.tubolsillo.app.domain.repo

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManualBankCombineTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun accountRepository(db: TubolsilloDatabase) =
        AccountRepository(db.accountDao(), db.balanceSnapshotDao())

    private fun repository(db: TubolsilloDatabase): TransactionRepository =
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

    private suspend fun account(
        db: TubolsilloDatabase,
        currency: String = "USD",
        balance: Long = 2_000_000L,
    ): Long = accountRepository(db).create(
        institution = Institution.MERCANTIL_VE,
        name = "Mercantil " + currency,
        kind = AccountKind.CHECKING,
        currencyCode = currency,
        initialBalanceMinor = balance,
        creditLimitMinor = null,
    )

    private suspend fun insertBank(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long = -1_533_845L,
        occurredAt: Long = BASE,
        currency: String = "USD",
        source: SourceType = SourceType.PORTAL,
        category: String = "MERCHANT",
        description: String = "SUPERMERCADO",
        rawDescription: String? = "Supermercado 15338,45",
        transferPairId: Long? = null,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currency,
            description = description,
            rawDescription = rawDescription,
            category = category,
            status = "CONFIRMED",
            source = source.key,
            transferPairId = transferPairId,
        )
    )

    private suspend fun insertManual(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long = -1_534_000L,
        occurredAt: Long = BASE + 5 * HOUR,
        currency: String = "USD",
        description: String = "Compra manual",
        category: String = "OTHER",
        categoryId: Long? = null,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currency,
            description = description,
            rawDescription = description,
            category = category,
            status = "CONFIRMED",
            source = SourceType.MANUAL.key,
            categoryId = categoryId,
        )
    )

    @Test
    fun `combine deja solo el banco y undo restaura manual saldo y campos`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountRepository = accountRepository(db)
            val accountId = account(db)
            val categoryId = db.categoryDao().insert(CategoryEntity(name = "Comida"))
            val bankId = insertBank(db, accountId)
            val bankBefore = assertNotNull(db.transactionDao().getById(bankId))
            val bankTagId = db.tagDao().getOrCreate("Banco").id
            db.tagDao().link(bankId, bankTagId)

            val manualId = insertManual(db, accountId, categoryId = categoryId)
            val manualTagId = db.tagDao().getOrCreate("Comida").id
            db.tagDao().link(manualId, manualTagId)
            db.splitDao().insertAll(
                listOf(
                    TransactionSplitEntity(
                        txId = manualId,
                        categoryId = categoryId,
                        amountMinor = 1_534_000L,
                    )
                )
            )
            // El alta manual ya movió el saldo.
            accountRepository.applyTransactionDelta(accountId, -1_534_000L, "USD")
            assertEquals(466_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)

            val matches = repository.findBankMatchesForManual(manualId)
            assertEquals(listOf(bankId), matches.map { it.transaction.id })

            val result = assertNotNull(repository.combineManualWithBank(manualId, bankId))

            assertNull(db.transactionDao().getById(manualId))
            val bankAfter = assertNotNull(db.transactionDao().getById(bankId))
            assertEquals(-1_533_845L, bankAfter.amountMinor)
            assertEquals("OTHER", bankAfter.category)
            assertEquals(categoryId, bankAfter.categoryId)
            assertEquals("SUPERMERCADO", bankAfter.description)
            assertEquals("Supermercado 15338,45", bankAfter.rawDescription)
            assertTrue(bankAfter.isReconciled)
            assertEquals(2_000_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)

            val bankWithTags = assertNotNull(db.transactionDao().getWithTagsById(bankId))
            assertEquals(setOf(bankTagId, manualTagId), bankWithTags.tags.map { it.id }.toSet())
            val bankSplits = db.splitDao().getByTx(bankId)
            assertEquals(1, bankSplits.size)
            assertEquals(1_533_845L, bankSplits.single().amountMinor)
            assertEquals(categoryId, bankSplits.single().categoryId)

            repository.undoCombine(result)

            val bankRestored = assertNotNull(db.transactionDao().getById(bankId))
            assertEquals(bankBefore.category, bankRestored.category)
            assertEquals(bankBefore.categoryId, bankRestored.categoryId)
            assertEquals(bankBefore.isReconciled, bankRestored.isReconciled)
            assertEquals(bankBefore.description, bankRestored.description)
            assertEquals(bankBefore.rawDescription, bankRestored.rawDescription)
            assertEquals(bankBefore.updatedAt, bankRestored.updatedAt)
            assertTrue(db.splitDao().getByTx(bankId).isEmpty())
            val bankRestoredTags = assertNotNull(db.transactionDao().getWithTagsById(bankId))
            assertEquals(listOf(bankTagId), bankRestoredTags.tags.map { it.id })

            val manualRestored = assertNotNull(db.transactionDao().getById(manualId))
            assertEquals(-1_534_000L, manualRestored.amountMinor)
            assertEquals("OTHER", manualRestored.category)
            assertEquals(categoryId, manualRestored.categoryId)
            assertEquals(466_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
            val manualRestoredTags = assertNotNull(db.transactionDao().getWithTagsById(manualId))
            assertEquals(listOf(manualTagId), manualRestoredTags.tags.map { it.id })
            assertEquals(1, manualRestoredTags.splits.size)
            assertEquals(1_534_000L, manualRestoredTags.splits.single().amountMinor)
            assertEquals(categoryId, manualRestoredTags.splits.single().categoryId)
        }
    }

    @Test
    fun `combine usa la descripcion del manual si la del banco esta vacia`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, description = "", rawDescription = null)
            val manualId = insertManual(db, accountId, description = "Compra manual")

            val result = assertNotNull(repository.combineManualWithBank(manualId, bankId))
            assertEquals("Compra manual", db.transactionDao().getById(bankId)!!.description)
            assertNull(db.transactionDao().getById(bankId)!!.rawDescription)

            repository.undoCombine(result)
            assertEquals("", db.transactionDao().getById(bankId)!!.description)
        }
    }

    @Test
    fun `candidatos fuera de tolerancia o fecha no aparecen`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val manualId = insertManual(db, accountId)
            val validId = insertBank(db, accountId, occurredAt = BASE + HOUR)
            insertBank(db, accountId, amountMinor = -2_000_000L, occurredAt = BASE)
            // El manual por defecto está en BASE + 5h; 30h quedan a 25h.
            insertBank(db, accountId, occurredAt = BASE + 30 * HOUR)

            val matches = repository.findBankMatchesForManual(manualId)
            assertEquals(listOf(validId), matches.map { it.transaction.id })
        }
    }

    @Test
    fun `movimientos de otra cuenta moneda o signo no aparecen`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val usd = account(db)
            val otherUsd = account(db)
            val ves = account(db, currency = "VES", balance = 5_000_000L)
            val manualId = insertManual(db, usd)
            val validId = insertBank(db, usd)
            insertBank(db, otherUsd)
            insertBank(db, ves, currency = "VES")
            insertBank(db, usd, amountMinor = 1_533_845L)

            val matches = repository.findBankMatchesForManual(manualId)
            assertEquals(listOf(validId), matches.map { it.transaction.id })
        }
    }

    @Test
    fun `transferencias y pagos de cuotas o prestamos se excluyen`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val manualId = insertManual(db, accountId)
            val validId = insertBank(db, accountId)
            insertBank(db, accountId, category = "TRANSFER")
            insertBank(db, accountId, transferPairId = 99L)
            val installmentBank = insertBank(db, accountId)
            db.installmentDao().insert(
                InstallmentEntity(
                    accountId = accountId,
                    dueAt = BASE,
                    amountMinor = 1_533_845L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = installmentBank,
                )
            )
            val loanBank = insertBank(db, accountId)
            db.personalLoanDao().insertPayment(
                PersonalLoanPaymentEntity(
                    loanId = 1L,
                    amountMinor = 1_533_845L,
                    currency = "USD",
                    paidAt = BASE,
                    txId = loanBank,
                )
            )

            val matches = repository.findBankMatchesForManual(manualId)
            assertEquals(listOf(validId), matches.map { it.transaction.id })
        }
    }

    @Test
    fun `combinar rechaza un banco fuera de tolerancia`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, amountMinor = -2_000_000L)
            val manualId = insertManual(db, accountId)

            assertNull(repository.combineManualWithBank(manualId, bankId))
            assertNotNull(db.transactionDao().getById(manualId))
            assertFalse(db.transactionDao().getById(bankId)!!.isReconciled)
        }
    }

    @Test
    fun `undo con banco desaparecido restaura el manual y su saldo`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountRepository = accountRepository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            val manualId = insertManual(db, accountId)
            accountRepository.applyTransactionDelta(accountId, -1_534_000L, "USD")
            val tagId = db.tagDao().getOrCreate("Comida").id
            db.tagDao().link(manualId, tagId)

            val result = assertNotNull(repository.combineManualWithBank(manualId, bankId))
            db.transactionDao().deleteById(bankId)

            repository.undoCombine(result)

            assertNotNull(db.transactionDao().getById(manualId))
            assertNull(db.transactionDao().getById(bankId))
            assertEquals(466_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
            val restored = assertNotNull(db.transactionDao().getWithTagsById(manualId))
            assertEquals(listOf(tagId), restored.tags.map { it.id })
        }
    }

    @Test
    fun `combine acepta moneda en minusculas`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, currency = "USD")
            val manualId = insertManual(db, accountId, currency = "usd")

            val matches = repository.findBankMatchesForManual(manualId)
            assertEquals(listOf(bankId), matches.map { it.transaction.id })
            assertNotNull(repository.combineManualWithBank(manualId, bankId))
            assertNull(db.transactionDao().getById(manualId))
        }
    }

    @Test
    fun `combine de un ingreso positivo mantiene el signo y revierte el saldo manual`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountRepository = accountRepository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, amountMinor = 1_533_845L)
            val manualId = insertManual(db, accountId, amountMinor = 1_534_000L)
            accountRepository.applyTransactionDelta(accountId, 1_534_000L, "USD")
            assertEquals(3_534_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)

            assertNotNull(repository.combineManualWithBank(manualId, bankId))

            assertNull(db.transactionDao().getById(manualId))
            assertEquals(1_533_845L, db.transactionDao().getById(bankId)!!.amountMinor)
            assertEquals(2_000_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `combine rechaza un manual que es compra con cuotas`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            val manualId = insertManual(db, accountId)
            db.installmentDao().insert(
                InstallmentEntity(
                    accountId = accountId,
                    dueAt = BASE,
                    amountMinor = 1_534_000L,
                    currency = "USD",
                    status = "PENDING",
                    txId = manualId,
                )
            )

            assertNull(repository.combineManualWithBank(manualId, bankId))
            assertNotNull(db.transactionDao().getById(manualId))
            assertFalse(db.transactionDao().getById(bankId)!!.isReconciled)
        }
    }

    @Test
    fun `combine rechaza un manual de prestamo o aporte a meta`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            val loanManualId = insertManual(db, accountId)
            db.personalLoanDao().insertLoan(
                PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 1_534_000L,
                    currency = "USD",
                    startedAt = BASE,
                    status = "OPEN",
                    createdAt = BASE,
                    txId = loanManualId,
                )
            )
            assertNull(repository.combineManualWithBank(loanManualId, bankId))

            val savingsManualId = insertManual(db, accountId)
            val goalId = db.savingsGoalDao().insertGoal(
                SavingsGoalEntity(
                    name = "Viaje",
                    targetMinor = 2_000_000L,
                    currency = "USD",
                    createdAt = BASE,
                )
            )
            db.savingsGoalDao().insertContribution(
                SavingsContributionEntity(
                    goalId = goalId,
                    amountMinor = 1_534_000L,
                    contributedAt = BASE,
                    txId = savingsManualId,
                )
            )
            assertNull(repository.combineManualWithBank(savingsManualId, bankId))
        }
    }

    @Test
    fun `combine escala los splits al monto del banco y la ultima parte absorbe`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, amountMinor = -3_001L)
            val manualId = insertManual(db, accountId, amountMinor = -3_000L)
            val catA = db.categoryDao().insert(CategoryEntity(name = "A"))
            val catB = db.categoryDao().insert(CategoryEntity(name = "B"))
            db.splitDao().insertAll(
                listOf(
                    TransactionSplitEntity(txId = manualId, categoryId = catA, amountMinor = 1_000L),
                    TransactionSplitEntity(txId = manualId, categoryId = catB, amountMinor = 2_000L),
                )
            )

            val result = assertNotNull(repository.combineManualWithBank(manualId, bankId))

            val splits = db.splitDao().getByTx(bankId)
            assertEquals(2, splits.size)
            assertEquals(3_001L, splits.sumOf { it.amountMinor })
            assertEquals(1_000L, splits[0].amountMinor)
            assertEquals(2_001L, splits[1].amountMinor)
            assertEquals(catA, splits[0].categoryId)
            assertEquals(catB, splits[1].categoryId)

            repository.undoCombine(result)
            assertEquals(3_000L, db.splitDao().getByTx(manualId).sumOf { it.amountMinor })
        }
    }

    @Test
    fun `combine no toca los splits si el banco ya tenia`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId, amountMinor = -3_001L)
            val manualId = insertManual(db, accountId, amountMinor = -3_000L)
            val cat = db.categoryDao().insert(CategoryEntity(name = "Banco"))
            db.splitDao().insertAll(
                listOf(TransactionSplitEntity(txId = bankId, categoryId = cat, amountMinor = 3_001L))
            )
            db.splitDao().insertAll(
                listOf(TransactionSplitEntity(txId = manualId, categoryId = cat, amountMinor = 3_000L))
            )

            assertNotNull(repository.combineManualWithBank(manualId, bankId))

            val bankSplits = db.splitDao().getByTx(bankId)
            assertEquals(1, bankSplits.size)
            assertEquals(3_001L, bankSplits.single().amountMinor)
        }
    }

    @Test
    fun `combinar dos veces el mismo banco se rechaza`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            val manualId = insertManual(db, accountId)

            assertNotNull(repository.combineManualWithBank(manualId, bankId))
            assertNull(repository.combineManualWithBank(manualId, bankId))
            assertNotNull(db.transactionDao().getById(bankId))
            assertNull(db.transactionDao().getById(manualId))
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

    private companion object {
        const val BASE = 1_700_000_000_000L
        const val HOUR = 3_600_000L
    }
}
