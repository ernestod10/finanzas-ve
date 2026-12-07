package dev.tubolsillo.app.domain.usecase

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.domain.model.LoanDirection
import dev.tubolsillo.app.domain.model.LoanStatus
import dev.tubolsillo.app.domain.model.LoansBuilder
import dev.tubolsillo.app.domain.model.PersonalLoanView
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalLoansTest {

    private val usd = mapOf("USD" to 1.0, "VES" to 0.02)

    private val converter = object : CurrencyConverter {
        override suspend fun usdMinor(amountMinor: Long, currencyCode: String, epochMs: Long): Long =
            (amountMinor * usd.getValue(currencyCode.uppercase())).roundToLong()

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long {
            if (fromCurrency.equals(toCurrency, ignoreCase = true)) return amountMinor
            val inUsd = amountMinor * usd.getValue(fromCurrency.uppercase())
            return (inUsd / usd.getValue(toCurrency.uppercase())).roundToLong()
        }
    }

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private suspend fun createLoan(
        db: TubolsilloDatabase,
        repo: AccountRepository,
        direction: LoanDirection,
        principal: Long,
        currency: String = "USD",
        accountId: Long? = null,
        existingTxId: Long? = null,
    ): Long = CreatePersonalLoan(
        db.personalLoanDao(),
        db.transactionDao(),
        repo,
        db,
        converter,
    ).execute(
        direction = direction,
        personName = "Primo",
        principalMinor = principal,
        currency = currency,
        startedAt = 1_000L,
        accountId = accountId,
        existingTxId = existingTxId,
    )

    private suspend fun pay(
        db: TubolsilloDatabase,
        repo: AccountRepository,
        loanId: Long,
        amount: Long,
        currency: String = "USD",
        accountId: Long? = null,
        existingTxId: Long? = null,
        allowOverpayment: Boolean = false,
    ): Long = RecordLoanPayment(
        db.personalLoanDao(),
        db.transactionDao(),
        repo,
        db,
        converter,
    ).execute(
        loanId = loanId,
        amountMinor = amount,
        currency = currency,
        paidAt = 2_000L,
        accountId = accountId,
        existingTxId = existingTxId,
        allowOverpayment = allowOverpayment,
    )

    private suspend fun view(db: TubolsilloDatabase, loanId: Long): PersonalLoanView =
        LoansBuilder.build(
            db.personalLoanDao().getAllForExport(),
            db.personalLoanDao().getAllPaymentsForExport(),
        ).single { it.id == loanId }

    @Test
    fun `crear prestamo con movimiento lo saca de la cuenta y no cuenta como gasto`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 10_000L,
                creditLimitMinor = null,
            )

            val loanId = createLoan(db, repo, LoanDirection.LENT, 5_000L, accountId = accountId)

            val loan = db.personalLoanDao().getLoan(loanId)!!
            assertNotNull(loan.txId)
            val tx = db.transactionDao().getById(loan.txId)!!
            assertEquals(-5_000L, tx.amountMinor)
            assertEquals("LOAN", tx.category)
            assertEquals(SourceType.MANUAL.key, tx.source)
            assertEquals(5_000L, repo.getById(accountId)!!.lastBalanceMinor)
            assertEquals(5_000L, view(db, loanId).remainingMinor)
        }
    }

    @Test
    fun `crear prestamo sin movimiento no toca cuentas`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val loanId = createLoan(db, repo, LoanDirection.BORROWED, 3_000L)
            val loan = db.personalLoanDao().getLoan(loanId)!!
            assertNull(loan.txId)
            assertTrue(db.transactionDao().getAllForExport().isEmpty())
        }
    }

    @Test
    fun `pagos parciales saldan al llegar al total`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 0L,
                creditLimitMinor = null,
            )
            val loanId = createLoan(db, repo, LoanDirection.LENT, 10_000L, accountId = accountId)

            pay(db, repo, loanId, 4_000L, accountId = accountId)
            var current = view(db, loanId)
            assertEquals(4_000L, current.paidMinor)
            assertEquals(6_000L, current.remainingMinor)
            assertEquals(LoanStatus.OPEN, current.status)

            pay(db, repo, loanId, 6_000L, accountId = accountId)
            current = view(db, loanId)
            assertEquals(10_000L, current.paidMinor)
            assertEquals(0L, current.remainingMinor)
            assertEquals(LoanStatus.SETTLED, current.status)
            // Crear (-10.000) y cobrar (+4.000 y +6.000) dejan la cuenta en cero.
            assertEquals(0L, repo.getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `sobrepago se rechaza salvo que se confirme`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val loanId = createLoan(db, repo, LoanDirection.LENT, 10_000L)

            assertFailsWith<IllegalArgumentException> {
                pay(db, repo, loanId, 15_000L)
            }
            assertEquals(0L, view(db, loanId).paidMinor)

            pay(db, repo, loanId, 15_000L, allowOverpayment = true)
            val current = view(db, loanId)
            assertEquals(15_000L, current.paidMinor)
            assertEquals(0L, current.remainingMinor)
            assertEquals(LoanStatus.SETTLED, current.status)
        }
    }

    @Test
    fun `un pago en otra moneda se convierte a la del prestamo`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta Bs",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "VES",
                initialBalanceMinor = 0L,
                creditLimitMinor = null,
            )
            val loanId = createLoan(db, repo, LoanDirection.LENT, 10_000L, currency = "USD")

            // 5.000 Bs a 50 Bs por dólar son 100 USD.
            pay(db, repo, loanId, 500_000L, currency = "VES", accountId = accountId)

            val payment = db.personalLoanDao().getAllPaymentsForExport().single()
            assertEquals(10_000L, payment.amountMinor)
            assertEquals("USD", payment.currency)
            val tx = db.transactionDao().getAllForExport().single()
            assertEquals(500_000L, tx.amountMinor)
            assertEquals("VES", tx.currency)
            assertEquals(500_000L, repo.getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `vincular un movimiento existente lo marca como prestamo`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 0L,
                creditLimitMinor = null,
            )
            val txId = db.transactionDao().insert(
                TransactionEntity(
                    accountId = accountId,
                    occurredAt = 900L,
                    amountMinor = -2_000L,
                    currency = "USD",
                    description = "Transferencia",
                    category = "OTHER",
                    status = TxStatus.CONFIRMED.key,
                    source = SourceType.MANUAL.key,
                )
            )

            val loanId = createLoan(
                db, repo, LoanDirection.LENT, 2_000L,
                accountId = null, existingTxId = txId,
            )

            val loan = db.personalLoanDao().getLoan(loanId)!!
            assertEquals(txId, loan.txId)
            assertEquals("OTHER", loan.linkedPrevCategory)
            assertEquals("LOAN", db.transactionDao().getById(txId)!!.category)
            // Vincular no mueve el saldo: el movimiento ya existía.
            assertEquals(0L, repo.getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar prestamo revierte movimientos y deshacer los reconstruye`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 10_000L,
                creditLimitMinor = null,
            )
            val loanId = createLoan(db, repo, LoanDirection.LENT, 5_000L, accountId = accountId)
            pay(db, repo, loanId, 2_000L, accountId = accountId)
            assertEquals(7_000L, repo.getById(accountId)!!.lastBalanceMinor)

            val delete = DeletePersonalLoan(
                db.personalLoanDao(),
                db.transactionDao(),
                repo,
                db,
            )
            val deleted = delete.execute(loanId)

            assertNull(db.personalLoanDao().getLoan(loanId))
            assertTrue(db.personalLoanDao().getAllPaymentsForExport().isEmpty())
            assertTrue(db.transactionDao().getAllForExport().isEmpty())
            assertEquals(10_000L, repo.getById(accountId)!!.lastBalanceMinor)

            delete.undo(deleted)
            assertNotNull(db.personalLoanDao().getLoan(loanId))
            assertEquals(1, db.personalLoanDao().getAllPaymentsForExport().size)
            assertEquals(2, db.transactionDao().getAllForExport().size)
            assertEquals(7_000L, repo.getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar un pago lo quita del saldo y deshacer lo devuelve`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 0L,
                creditLimitMinor = null,
            )
            val loanId = createLoan(db, repo, LoanDirection.LENT, 10_000L, accountId = accountId)
            pay(db, repo, loanId, 10_000L, accountId = accountId)
            assertEquals(LoanStatus.SETTLED, view(db, loanId).status)

            val delete = DeletePersonalLoan(
                db.personalLoanDao(),
                db.transactionDao(),
                repo,
                db,
            )
            val paymentId = db.personalLoanDao().getAllPaymentsForExport().single().id
            val deleted = delete.deletePayment(loanId, paymentId)

            assertEquals(LoanStatus.OPEN, view(db, loanId).status)
            assertEquals(0L, view(db, loanId).paidMinor)
            assertEquals(-10_000L, repo.getById(accountId)!!.lastBalanceMinor)

            delete.undoDeletePayment(deleted)
            assertEquals(LoanStatus.SETTLED, view(db, loanId).status)
            assertEquals(10_000L, view(db, loanId).paidMinor)
            assertEquals(0L, repo.getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar el prestamo elimina todas sus filas de pago`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val loanId = createLoan(db, repo, LoanDirection.LENT, 10_000L)
            pay(db, repo, loanId, 4_000L)
            pay(db, repo, loanId, 6_000L)
            assertEquals(2, db.personalLoanDao().getAllPaymentsForExport().size)

            DeletePersonalLoan(
                db.personalLoanDao(),
                db.transactionDao(),
                repo,
                db,
            ).execute(loanId)

            assertNull(db.personalLoanDao().getLoan(loanId))
            assertTrue(db.personalLoanDao().getAllPaymentsForExport().isEmpty())
        }
    }

    @Test
    fun `borrar un prestamo vinculado no borra la captura del banco`() {
        runBlocking {
            val db = newDb()
            val repo = AccountRepository(db.accountDao(), db.balanceSnapshotDao())
            val accountId = repo.create(
                institution = dev.tubolsillo.app.domain.model.Institution.MERCANTIL_VE,
                name = "Cuenta",
                kind = dev.tubolsillo.app.domain.model.AccountKind.CHECKING,
                currencyCode = "USD",
                initialBalanceMinor = 0L,
                creditLimitMinor = null,
            )
            val txId = db.transactionDao().insert(
                TransactionEntity(
                    accountId = accountId,
                    occurredAt = 900L,
                    amountMinor = -3_000L,
                    currency = "USD",
                    description = "Consumo",
                    category = "MERCHANT",
                    status = TxStatus.CONFIRMED.key,
                    source = SourceType.PORTAL.key,
                )
            )
            val loanId = createLoan(
                db, repo, LoanDirection.LENT, 3_000L,
                accountId = null, existingTxId = txId,
            )
            assertEquals("LOAN", db.transactionDao().getById(txId)!!.category)

            val delete = DeletePersonalLoan(
                db.personalLoanDao(), db.transactionDao(), repo, db,
            )
            val deleted = delete.execute(loanId)

            // La captura sigue existiendo y recupera su categoría.
            assertEquals("MERCHANT", db.transactionDao().getById(txId)!!.category)
            assertTrue(deleted.deletedTransactions.isEmpty())
            assertEquals(1, deleted.linkedTransactions.size)

            delete.undo(deleted)
            assertEquals("LOAN", db.transactionDao().getById(txId)!!.category)
        }
    }

    @Test
    fun `el matcher filtra por signo y excluye transferencias`() {
        runBlocking {
            val account = dev.tubolsillo.app.core.db.entity.AccountEntity(
                institution = "MERCANTIL",
                name = "Cuenta",
                currency = "USD",
                kind = "CHECKING",
            )
            val tx = TransactionEntity(
                id = 1,
                accountId = 1,
                occurredAt = 1_000L,
                amountMinor = -500L,
                currency = "USD",
                description = "Salida",
                category = "OTHER",
                status = "CONFIRMED",
                source = "MANUAL",
            )
            val transfer = tx.copy(id = 2, category = "TRANSFER")
            val entry = tx.copy(id = 3, amountMinor = 500L)
            val out = LoanMovementMatcher.candidates(
                transactions = listOf(tx, transfer, entry),
                accountsById = mapOf(1L to account),
                expectedSign = -1,
                nowMs = 1_000L,
            )
            assertEquals(listOf(1L), out.map { it.transactionId })
        }
    }
}
