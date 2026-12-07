package dev.tubolsillo.app.domain.usecase

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.receipts.BnplProvider
import dev.tubolsillo.app.domain.receipts.PendingInstallment
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Importación de deudas BNPL desde capturas: un único gasto por el total, la
 * parte ya pagada como transferencia y las cuotas como desglose. El undo deja
 * saldos y movimientos como estaban.
 */
class ImportBnplDebtTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun accountRepository(db: TubolsilloDatabase) =
        AccountRepository(db.accountDao(), db.balanceSnapshotDao())

    private fun importer(db: TubolsilloDatabase, converter: CurrencyConverter = FixedConverter()) =
        ImportBnplDebt(
            accountRepository = accountRepository(db),
            transactionDao = db.transactionDao(),
            installmentDao = db.installmentDao(),
            database = db,
            converter = converter,
        )

    private suspend fun cashea(db: TubolsilloDatabase, balance: Long = 0L): Long =
        accountRepository(db).create(
            institution = Institution.CASHEA,
            name = "Cashea",
            kind = AccountKind.BNPL,
            currencyCode = "USD",
            initialBalanceMinor = balance,
            creditLimitMinor = null,
        )

    @Test
    fun `importa un solo gasto y cuotas pendientes sin duplicar en el periodo`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db)
            val pending = listOf(
                PendingInstallment(dueAtMillis = 1_000L + 14L * 86_400_000L, amountMinor = 3_000L),
                PendingInstallment(dueAtMillis = 1_000L + 28L * 86_400_000L, amountMinor = 3_000L),
            )

            val result = importer(db).execute(
                provider = BnplProvider.CASHEA,
                merchant = "Miniso",
                totalMinor = 10_000L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                pendingInstallments = pending,
            )

            assertEquals(casheaId, result.accountId)
            val purchase = assertNotNull(db.transactionDao().getById(result.purchaseTransactionId))
            assertEquals(-10_000L, purchase.amountMinor)
            assertEquals(TransactionCategory.MERCHANT.key, purchase.category)
            assertEquals(SourceType.MANUAL.key, purchase.source)
            assertEquals(casheaId, purchase.accountId)

            // La deuda de la línea queda solo por lo pendiente.
            assertEquals(-6_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)

            val paid = assertNotNull(db.transactionDao().getById(assertNotNull(result.paidTransactionId)))
            assertEquals(4_000L, paid.amountMinor)
            assertEquals(TransactionCategory.TRANSFER.key, paid.category)
            assertEquals("bnpl-importe:" + result.purchaseTransactionId, paid.rawDescription)

            val installments = db.installmentDao().getByTxId(result.purchaseTransactionId)
            assertEquals(2, installments.size)
            assertEquals(6_000L, installments.sumOf { it.amountMinor })
            assertTrue(installments.all { it.status == "PENDING" })
            assertTrue(installments.all { it.txId == result.purchaseTransactionId })

            val transactions = db.transactionDao().observeAll().first()
            assertEquals(2, transactions.size)
            val metrics = PeriodMetricsCalculator(TotalsCalculator())
                .compute(transactions, mapOf("USD" to 1.0))
            assertEquals(100.0, metrics.expenseUsd)
            assertEquals(0.0, metrics.incomeUsd)
        }
    }

    @Test
    fun `undo deja los saldos y movimientos como estaban`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db)
            val result = importer(db).execute(
                provider = BnplProvider.CASHEA,
                merchant = "Miniso",
                totalMinor = 10_000L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                pendingInstallments = listOf(
                    PendingInstallment(2_000L, 10_000L),
                ),
            )

            assertEquals(-10_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertNull(result.paidTransactionId)

            assertTrue(importer(db).undo(result))

            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
            assertTrue(db.installmentDao().getByTxId(result.purchaseTransactionId).isEmpty())
        }
    }

    @Test
    fun `crea la linea de Ubii si no existe`() {
        runBlocking {
            val db = newDb()
            val result = importer(db).execute(
                provider = BnplProvider.UBII,
                merchant = "Supermercado",
                totalMinor = 2_000L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                pendingInstallments = listOf(PendingInstallment(2_000L, 2_000L)),
            )
            val account = assertNotNull(db.accountDao().getById(result.accountId))
            assertEquals(Institution.UBII.key, account.institution)
            assertEquals(AccountKind.BNPL.key, account.kind)
            assertEquals("Ubii", account.name)
            assertEquals("USD", account.currency)
        }
    }

    @Test
    fun `convierte bolivares a la moneda de la linea`() {
        runBlocking {
            val db = newDb()
            val result = importer(db).execute(
                provider = BnplProvider.CASHEA,
                merchant = "Audífonos",
                // 10.000,00 Bs a 100 Bs. por dólar = 100 USD.
                totalMinor = 1_000_000L,
                currencyCode = "VES",
                occurredAt = 1_000L,
                pendingInstallments = listOf(
                    PendingInstallment(2_000L, 600_000L),
                ),
            )
            val purchase = assertNotNull(db.transactionDao().getById(result.purchaseTransactionId))
            assertEquals(-10_000L, purchase.amountMinor)
            assertEquals("USD", purchase.currency)
            assertEquals(-6_000L, db.accountDao().getById(result.accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `sin tasa falla con un mensaje claro`() {
        runBlocking {
            val db = newDb()
            val error = assertFailsWith<IllegalArgumentException> {
                importer(db, NoRateConverter()).execute(
                    provider = BnplProvider.CASHEA,
                    merchant = "Tienda",
                    totalMinor = 1_000_000L,
                    currencyCode = "VES",
                    occurredAt = 1_000L,
                    pendingInstallments = listOf(PendingInstallment(2_000L, 1_000_000L)),
                )
            }
            assertTrue(error.message.orEmpty().contains("tasa"))
        }
    }

    private class FixedConverter : CurrencyConverter {
        // VES a 100 Bs. por dólar.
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

    private class NoRateConverter : CurrencyConverter {
        override suspend fun usdMinor(amountMinor: Long, currencyCode: String, epochMs: Long): Long? = null

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long? = if (fromCurrency.equals(toCurrency, ignoreCase = true)) amountMinor else null
    }
}
