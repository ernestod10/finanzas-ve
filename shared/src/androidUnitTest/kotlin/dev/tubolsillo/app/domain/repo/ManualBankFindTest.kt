package dev.tubolsillo.app.domain.repo

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ManualBankFindTest {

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

    private suspend fun account(db: TubolsilloDatabase): Long =
        accountRepository(db).create(
            institution = Institution.MERCANTIL_VE,
            name = "Mercantil USD",
            kind = AccountKind.CHECKING,
            currencyCode = "USD",
            initialBalanceMinor = 2_000_000L,
            creditLimitMinor = null,
        )

    private suspend fun insertBank(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long = -1_533_845L,
        occurredAt: Long = BASE,
        description: String = "SUPERMERCADO",
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = "USD",
            description = description,
            rawDescription = description,
            category = "MERCHANT",
            status = "CONFIRMED",
            source = SourceType.PORTAL.key,
        )
    )

    private suspend fun insertManual(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long = -1_534_000L,
        occurredAt: Long = BASE + HOUR,
        description: String = "Compra manual",
        category: String = "OTHER",
        transferPairId: Long? = null,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = "USD",
            description = description,
            rawDescription = description,
            category = category,
            status = "CONFIRMED",
            source = SourceType.MANUAL.key,
            transferPairId = transferPairId,
        )
    )

    @Test
    fun `detecta el par manual banco dentro de la ventana`() {
        runBlocking {
            val db = newDb()
            val repo = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            val manualId = insertManual(db, accountId)

            val matches = repo.findManualBankMatches(nowMs = BASE + DAY)

            assertEquals(1, matches.size)
            assertEquals(manualId, matches.single().manual.id)
            assertEquals(bankId, matches.single().bank.transaction.id)
        }
    }

    @Test
    fun `ignora pares fuera de tolerancia o fecha y movimientos excluidos`() {
        runBlocking {
            val db = newDb()
            val repo = repository(db)
            val accountId = account(db)
            val goodBank = insertBank(db, accountId)
            val manualId = insertManual(db, accountId)

            // Fuera de tolerancia de monto y de la ventana de 24h.
            insertBank(db, accountId, amountMinor = -2_000_000L)
            insertBank(db, accountId, occurredAt = BASE + 30 * HOUR)
            // Manual que es transferencia o tiene par.
            insertManual(db, accountId, category = "TRANSFER")
            insertManual(db, accountId, transferPairId = 77L)

            // Manual con cuotas.
            val installmentManual = insertManual(db, accountId)
            db.installmentDao().insert(
                InstallmentEntity(
                    accountId = accountId,
                    dueAt = BASE,
                    amountMinor = 1_534_000L,
                    currency = "USD",
                    status = "PENDING",
                    txId = installmentManual,
                )
            )
            // Manual de préstamo.
            val loanManual = insertManual(db, accountId)
            db.personalLoanDao().insertLoan(
                PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 1_534_000L,
                    currency = "USD",
                    startedAt = BASE,
                    status = "OPEN",
                    createdAt = BASE,
                    txId = loanManual,
                )
            )
            // Manual que es aporte a una meta.
            val savingsManual = insertManual(db, accountId)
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
                    txId = savingsManual,
                )
            )
            // Manual viejo fuera de los últimos 180 días.
            insertManual(db, accountId, occurredAt = BASE - 200 * DAY)
            insertBank(db, accountId, occurredAt = BASE - 200 * DAY)

            val matches = repo.findManualBankMatches(nowMs = BASE + DAY)

            assertEquals(1, matches.size)
            assertEquals(manualId, matches.single().manual.id)
            assertEquals(goodBank, matches.single().bank.transaction.id)
        }
    }

    @Test
    fun `no duplica banco ni manual en varios pares`() {
        runBlocking {
            val db = newDb()
            val repo = repository(db)
            val accountId = account(db)
            val bankId = insertBank(db, accountId)
            // Banco con dos candidatos manuales del mismo monto.
            val newerManual = insertManual(db, accountId, occurredAt = BASE + 2 * HOUR)
            insertManual(db, accountId, occurredAt = BASE + HOUR)

            val first = repo.findManualBankMatches(nowMs = BASE + DAY)
            assertEquals(1, first.size)
            assertEquals(newerManual, first.single().manual.id)
            assertEquals(bankId, first.single().bank.transaction.id)

            // Un manual con dos bancos posibles elige el mejor y no repite el par.
            val db2 = newDb()
            val repo2 = repository(db2)
            val account2 = account(db2)
            val closerBank = insertBank(db2, account2, amountMinor = -1_534_000L)
            insertBank(db2, account2, amountMinor = -1_533_000L, occurredAt = BASE + 3 * HOUR)
            val manual = insertManual(db2, account2)

            val second = repo2.findManualBankMatches(nowMs = BASE + DAY)
            assertEquals(1, second.size)
            assertEquals(manual, second.single().manual.id)
            assertEquals(closerBank, second.single().bank.transaction.id)
            assertTrue(second.map { it.manual.id }.distinct().size == second.size)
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
        const val DAY = 24 * HOUR
    }
}
