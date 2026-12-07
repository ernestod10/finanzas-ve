package dev.tubolsillo.app.domain.usecase

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.db.entity.SubscriptionEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Respaldo completo: las tablas que habían quedado fuera viajan de ida y vuelta. */
class BackupExporterTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    @Test
    fun `exportar e importar conserva ahorros, suscripciones, repartos y prestamos`() {
        runBlocking {
            val source = newDb()
            source.splitDao().insertAll(
                listOf(TransactionSplitEntity(txId = 1L, categoryId = null, amountMinor = 500L))
            )
            val goalId = source.savingsGoalDao().insertGoal(
                SavingsGoalEntity(name = "Viaje", targetMinor = 5_000L, currency = "USD", createdAt = 10L)
            )
            source.savingsGoalDao().insertContribution(
                SavingsContributionEntity(goalId = goalId, amountMinor = 1_000L, contributedAt = 20L)
            )
            source.subscriptionDao().insert(
                SubscriptionEntity(
                    name = "Música",
                    amountMinor = 999L,
                    currency = "USD",
                    dayOfMonth = 5,
                    createdAt = 30L,
                )
            )
            val loanId = source.personalLoanDao().insertLoan(
                PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 5_000L,
                    currency = "USD",
                    startedAt = 40L,
                    status = "SETTLED",
                    createdAt = 40L,
                    txId = 77L,
                    linkedPrevCategory = "OTHER",
                )
            )
            source.personalLoanDao().insertPayment(
                PersonalLoanPaymentEntity(
                    loanId = loanId,
                    amountMinor = 2_000L,
                    currency = "USD",
                    paidAt = 50L,
                    txId = 88L,
                    linkedPrevCategory = "MERCHANT",
                )
            )

            val json = BackupExporter(source).exportJson()

            val target = newDb()
            BackupExporter(target).importJson(json)

            val split = target.splitDao().getAllForExport().single()
            assertEquals(1L, split.txId)
            assertEquals(500L, split.amountMinor)

            val goal = target.savingsGoalDao().getAllForExport().single()
            assertEquals("Viaje", goal.name)
            val contribution = target.savingsGoalDao().getAllContributionsForExport().single()
            assertEquals(1_000L, contribution.amountMinor)

            val subscription = target.subscriptionDao().getAllForExport().single()
            assertEquals("Música", subscription.name)
            assertEquals(5, subscription.dayOfMonth)

            val loan = target.personalLoanDao().getAllForExport().single()
            assertEquals("Primo", loan.personName)
            assertEquals(5_000L, loan.principalMinor)
            assertEquals("SETTLED", loan.status)
            assertEquals(77L, loan.txId)
            assertEquals("OTHER", loan.linkedPrevCategory)
            val payment = target.personalLoanDao().getAllPaymentsForExport().single()
            assertEquals(loanId, payment.loanId)
            assertEquals(2_000L, payment.amountMinor)
            assertEquals(88L, payment.txId)
            assertEquals("MERCHANT", payment.linkedPrevCategory)
        }
    }

    @Test
    fun `un fallo a mitad del respaldo no deja datos parciales`() {
        runBlocking {
            val db = newDb()
            val exporter = BackupExporter(db)
            exporter.onBatchImported = { batch ->
                if (batch == "transactions") error("fallo simulado")
            }
            val dto = BackupDto(
                exportedAt = 1L,
                accounts = listOf(
                    AccountEntity(
                        institution = "MERCANTIL",
                        name = "Cuenta",
                        currency = "USD",
                        kind = "CHECKING",
                    )
                ),
                transactions = listOf(
                    TransactionEntity(
                        accountId = 1L,
                        occurredAt = 1L,
                        amountMinor = -100L,
                        currency = "USD",
                        description = "Prueba",
                        category = "OTHER",
                        status = "CONFIRMED",
                        source = "MANUAL",
                    )
                ),
                balanceSnapshots = emptyList(),
                transferPairs = emptyList(),
                currencyRates = emptyList(),
                captureEvents = emptyList(),
                installments = emptyList(),
                budgets = emptyList(),
                tags = emptyList(),
                tagLinks = emptyList(),
                categoryRules = emptyList(),
            )

            assertFailsWith<IllegalStateException> {
                exporter.importJson(Json { encodeDefaults = true }.encodeToString(dto))
            }

            assertTrue(db.accountDao().getAllForExport().isEmpty())
            assertTrue(db.transactionDao().getAllForExport().isEmpty())
        }
    }
}
