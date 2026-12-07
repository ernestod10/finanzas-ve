package dev.tubolsillo.app.core.di

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.AccountDao
import dev.tubolsillo.app.core.db.dao.BalanceSnapshotDao
import dev.tubolsillo.app.core.db.dao.BudgetDao
import dev.tubolsillo.app.core.db.dao.CaptureEventDao
import dev.tubolsillo.app.core.db.dao.CategoryDao
import dev.tubolsillo.app.core.db.dao.CategoryRuleDao
import dev.tubolsillo.app.core.db.dao.CurrencyRateDao
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.PlanItemDao
import dev.tubolsillo.app.core.db.dao.PlanItemStateDao
import dev.tubolsillo.app.core.db.dao.SavingsGoalDao
import dev.tubolsillo.app.core.db.dao.SplitDao
import dev.tubolsillo.app.core.db.dao.SubscriptionDao
import dev.tubolsillo.app.core.db.dao.TagDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.domain.repo.PersonalLoanRepository
import dev.tubolsillo.app.domain.usecase.CreatePersonalLoan
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.DeletePersonalLoan
import dev.tubolsillo.app.domain.usecase.RecordLoanPayment
import dev.tubolsillo.app.domain.usecase.UpdatePersonalLoanStatus
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * El grafo de Koin tiene que registrar cada DAO de `dbModule`: si falta uno,
 * los repositorios de commonMain fallan recién al abrir la app. Se resuelven
 * todos los DAOs (con Room en memoria en lugar del builder Android) y los casos
 * de uso de préstamos.
 */
class KoinGraphTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    @Test
    fun `dbModule resuelve todos los DAOs y los casos de uso de prestamos`() {
        val db = newDb()
        val overrides = module {
            single<TubolsilloDatabase> { db }
            single<CurrencyConverter> { FixedCurrencyConverter }
        }
        val app = startKoin {
            allowOverride(true)
            modules(commonKoinModules() + domainModule + overrides)
        }
        try {
            val koin = app.koin
            assertSame(db, koin.get<TubolsilloDatabase>())
            listOf(
                koin.get<AccountDao>(),
                koin.get<TransactionDao>(),
                koin.get<BalanceSnapshotDao>(),
                koin.get<TransferPairDao>(),
                koin.get<CurrencyRateDao>(),
                koin.get<CaptureEventDao>(),
                koin.get<InstallmentDao>(),
                koin.get<BudgetDao>(),
                koin.get<TagDao>(),
                koin.get<CategoryRuleDao>(),
                koin.get<CategoryDao>(),
                koin.get<PlanItemDao>(),
                koin.get<PlanItemStateDao>(),
                koin.get<SavingsGoalDao>(),
                koin.get<SplitDao>(),
                koin.get<SubscriptionDao>(),
                koin.get<PersonalLoanDao>(),
            ).also { assertTrue(it.size == 17) }

            assertNotNull(koin.get<PersonalLoanRepository>())
            assertNotNull(koin.get<CreatePersonalLoan>())
            assertNotNull(koin.get<RecordLoanPayment>())
            assertNotNull(koin.get<UpdatePersonalLoanStatus>())
            assertNotNull(koin.get<DeletePersonalLoan>())
        } finally {
            stopKoin()
            db.close()
        }
    }

    private object FixedCurrencyConverter : CurrencyConverter {
        override suspend fun usdMinor(
            amountMinor: Long,
            currencyCode: String,
            epochMs: Long,
        ): Long = amountMinor

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long = amountMinor
    }
}
