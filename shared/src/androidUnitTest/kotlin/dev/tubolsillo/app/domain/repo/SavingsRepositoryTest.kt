package dev.tubolsillo.app.domain.repo

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** Vínculo entre un aporte y el movimiento que descontó la cuenta. */
class SavingsRepositoryTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun repository(db: TubolsilloDatabase): SavingsRepository =
        SavingsRepository(
            savingsGoalDao = db.savingsGoalDao(),
            // Con accountId = null el aporte no toca las cuentas ni crea movimientos.
            transactionRepository = allocate(TransactionRepository::class.java),
            accountRepository = allocate(AccountRepository::class.java),
        )

    @Test
    fun `un aporte cross-currency guarda el txId del movimiento ya creado`() {
        runBlocking {
            val db = newDb()
            repository(db).contribute(
                goalId = 7L,
                goalName = "Viaje",
                amountMinor = 1_000L,
                currency = "USD",
                accountId = null,
                existingTxId = 42L,
            )

            val contribution = db.savingsGoalDao().getAllContributionsForExport().single()
            assertEquals(42L, contribution.txId)
            assertEquals(1_000L, contribution.amountMinor)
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
