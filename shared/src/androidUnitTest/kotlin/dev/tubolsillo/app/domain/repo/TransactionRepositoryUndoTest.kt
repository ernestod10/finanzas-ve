package dev.tubolsillo.app.domain.repo

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Snapshot/restore de un movimiento sobre Room en memoria (BundledSQLiteDriver,
 * sin emulador). Cubre las relaciones que el "Deshacer" tiene que devolver:
 * saldo manual simétrico, tags, splits y el par de una transferencia.
 */
class TransactionRepositoryUndoTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            // TRUNCATE evita que Room consulte el Context (getSystemService).
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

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
            accountRepository = AccountRepository(db.accountDao(), db.balanceSnapshotDao()),
            // Restore/delete no consultan la equivalencia USD; se evita crear
            // el DataStore de SettingsRepository en un unit test.
            usdEquivalence = allocate(UsdEquivalence::class.java),
        )

    private suspend fun newAccount(
        db: TubolsilloDatabase,
        balance: Long,
        kind: String = "CHECKING",
    ): Long =
        db.accountDao().insert(
            AccountEntity(
                institution = "MERCANTIL",
                name = "Cuenta",
                currency = "USD",
                kind = kind,
                lastBalanceMinor = balance,
                lastBalanceAt = 0L,
            )
        )

    private suspend fun newTransaction(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long,
        source: SourceType = SourceType.MANUAL,
        usdMinor: Long = 12345L,
        category: String = "OTHER",
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = 1_000L,
            amountMinor = amountMinor,
            currency = "USD",
            description = "Movimiento",
            category = category,
            status = "CONFIRMED",
            source = source.key,
            usdEquivalentMinor = usdMinor,
        )
    )

    @Test
    fun `borrar y restaurar conserva id usd y saldo manual`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 700L)
            val txId = newTransaction(db, accountId, amountMinor = -300L, usdMinor = 98765L)

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            repository.delete(txId)

            assertNull(db.transactionDao().getById(txId))
            assertEquals(1_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)

            repository.restore(snapshot)

            val restored = assertNotNull(db.transactionDao().getById(txId))
            assertEquals(txId, restored.id)
            assertEquals(98765L, restored.usdEquivalentMinor)
            assertEquals(700L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar y restaurar devuelve etiquetas y reparto`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 0L)
            val txId = newTransaction(db, accountId, amountMinor = -300L)
            val tagId = db.tagDao().insert(TagEntity(name = "Comida"))
            db.tagDao().link(txId, tagId)
            db.splitDao().insertAll(
                listOf(TransactionSplitEntity(txId = txId, categoryId = null, amountMinor = 300L))
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            repository.delete(txId)

            assertTrue(db.tagDao().observeTagsForTransaction(txId).first().isEmpty())
            assertTrue(db.splitDao().getByTx(txId).isEmpty())

            repository.restore(snapshot)

            assertEquals(listOf(tagId), db.tagDao().observeTagsForTransaction(txId).first().map { it.id })
            val splits = db.splitDao().getByTx(txId)
            assertEquals(1, splits.size)
            assertEquals(300L, splits.single().amountMinor)
        }
    }

    @Test
    fun `borrar una compra a cuotas las marca SKIPPED y las restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 0L)
            val txId = newTransaction(db, accountId, amountMinor = -900L)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = accountId,
                    dueAt = 2_000L,
                    amountMinor = 300L,
                    currency = "USD",
                    status = "PENDING",
                    txId = txId,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            repository.delete(txId)

            assertEquals("SKIPPED", db.installmentDao().getById(installmentId)!!.status)

            repository.restore(snapshot)

            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)
        }
    }

    @Test
    fun `borrar una pata de transferencia y restaurarla rehace el par`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val outAccount = newAccount(db, balance = 0L)
            val inAccount = newAccount(db, balance = 0L)
            val outTx = newTransaction(db, outAccount, amountMinor = -100L, source = SourceType.PORTAL)
            val inTx = newTransaction(db, inAccount, amountMinor = 100L, source = SourceType.PORTAL)
            val pairId = db.transferPairDao().insert(
                TransferPairEntity(
                    outTransactionId = outTx,
                    inTransactionId = inTx,
                    matchConfidence = 0.9,
                    isConfirmed = true,
                )
            )
            db.transactionDao().setTransferPair(outTx, pairId)
            db.transactionDao().setTransferPair(inTx, pairId)

            val snapshot = assertNotNull(repository.snapshotForDelete(outTx))
            repository.delete(outTx)

            assertNull(db.transactionDao().getById(outTx))
            assertNull(db.transactionDao().getById(inTx)!!.transferPairId)
            assertNull(db.transferPairDao().getById(pairId))

            repository.restore(snapshot)

            assertEquals(pairId, db.transactionDao().getById(outTx)!!.transferPairId)
            assertEquals(pairId, db.transactionDao().getById(inTx)!!.transferPairId)
            assertNotNull(db.transferPairDao().getById(pairId))
        }
    }

    @Test
    fun `borrar el movimiento bancario vinculado deja la cuota pendiente y se restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val fixture = linkedPayment(db)

            val snapshot = assertNotNull(repository.snapshotForDelete(fixture.bankTx))
            repository.delete(fixture.bankTx)

            val pending = db.installmentDao().getById(fixture.installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertNull(pending.paymentKind)
            assertNull(db.transactionDao().getById(fixture.inTx))
            assertNull(db.transactionDao().getById(fixture.bankTx))

            repository.restore(snapshot)

            val restored = db.installmentDao().getById(fixture.installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(fixture.inTx, restored.paymentTxId)
            assertEquals(InstallmentPaymentKind.LINKED.key, restored.paymentKind)
            val bank = assertNotNull(db.transactionDao().getById(fixture.bankTx))
            assertEquals(bank.transferPairId, db.transactionDao().getById(fixture.inTx)!!.transferPairId)
            assertNotNull(bank.transferPairId)
        }
    }

    @Test
    fun `borrar la pata BNPL limpia y restaura el vinculo de la cuota`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val fixture = linkedPayment(db)

            val snapshot = assertNotNull(repository.snapshotForDelete(fixture.inTx))
            repository.delete(fixture.inTx)

            val pending = db.installmentDao().getById(fixture.installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertEquals(
                "MERCHANT",
                db.transactionDao().getById(fixture.bankTx)!!.category,
            )
            assertNull(db.transactionDao().getById(fixture.bankTx)!!.transferPairId)

            repository.restore(snapshot)

            val restored = db.installmentDao().getById(fixture.installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(fixture.inTx, restored.paymentTxId)
            assertEquals(
                "TRANSFER",
                db.transactionDao().getById(fixture.bankTx)!!.category,
            )
            assertEquals(
                db.transactionDao().getById(fixture.inTx)!!.transferPairId,
                db.transactionDao().getById(fixture.bankTx)!!.transferPairId,
            )
        }
    }

    @Test
    fun `borrar una pata de un pago registrado borra las dos y restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val checking = newAccount(db, balance = 5_000L)
            val cashea = newAccount(db, balance = -5_000L, kind = "BNPL")
            val outTx = newTransaction(db, checking, amountMinor = -5_000L, category = "TRANSFER")
            val inTx = newTransaction(db, cashea, amountMinor = 5_000L, category = "TRANSFER")
            val pairId = db.transferPairDao().insert(
                TransferPairEntity(
                    outTransactionId = outTx,
                    inTransactionId = inTx,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            db.transactionDao().setTransferPair(outTx, pairId)
            db.transactionDao().setTransferPair(inTx, pairId)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = cashea,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = inTx,
                    paymentKind = InstallmentPaymentKind.REGISTERED.key,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(outTx))
            repository.delete(outTx)

            assertNull(db.transactionDao().getById(outTx))
            assertNull(db.transactionDao().getById(inTx))
            val pending = db.installmentDao().getById(installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertNull(pending.paymentKind)
            assertEquals(10_000L, db.accountDao().getById(checking)!!.lastBalanceMinor)
            assertEquals(-10_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)

            repository.restore(snapshot)

            assertEquals(pairId, db.transactionDao().getById(outTx)!!.transferPairId)
            assertEquals(pairId, db.transactionDao().getById(inTx)!!.transferPairId)
            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(inTx, restored.paymentTxId)
            assertEquals(InstallmentPaymentKind.REGISTERED.key, restored.paymentKind)
            assertEquals(5_000L, db.accountDao().getById(checking)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar la pata BNPL de un pago registrado borra las dos y restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val checking = newAccount(db, balance = 5_000L)
            val cashea = newAccount(db, balance = -5_000L, kind = "BNPL")
            val outTx = newTransaction(db, checking, amountMinor = -5_000L, category = "TRANSFER")
            val inTx = newTransaction(db, cashea, amountMinor = 5_000L, category = "TRANSFER")
            val pairId = db.transferPairDao().insert(
                TransferPairEntity(
                    outTransactionId = outTx,
                    inTransactionId = inTx,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            db.transactionDao().setTransferPair(outTx, pairId)
            db.transactionDao().setTransferPair(inTx, pairId)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = cashea,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = inTx,
                    paymentKind = InstallmentPaymentKind.REGISTERED.key,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(inTx))
            repository.delete(inTx)

            assertNull(db.transactionDao().getById(outTx))
            assertNull(db.transactionDao().getById(inTx))
            val pending = db.installmentDao().getById(installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertNull(pending.paymentKind)
            assertEquals(10_000L, db.accountDao().getById(checking)!!.lastBalanceMinor)
            assertEquals(-10_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)

            repository.restore(snapshot)

            assertEquals(pairId, db.transactionDao().getById(outTx)!!.transferPairId)
            assertEquals(pairId, db.transactionDao().getById(inTx)!!.transferPairId)
            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(inTx, restored.paymentTxId)
            assertEquals(InstallmentPaymentKind.REGISTERED.key, restored.paymentKind)
            assertEquals(5_000L, db.accountDao().getById(checking)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar la transaccion capturada deja la cuota pendiente y se restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val cashea = newAccount(db, balance = -5_000L, kind = "BNPL")
            val capturedTx = db.transactionDao().insert(
                TransactionEntity(
                    accountId = cashea,
                    occurredAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    description = "Cashea · pago de cuota",
                    category = TransactionCategory.TRANSFER.key,
                    status = "CONFIRMED",
                    source = SourceType.NOTIFICATION.key,
                )
            )
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = cashea,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = capturedTx,
                    paymentKind = InstallmentPaymentKind.CAPTURED.key,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(capturedTx))
            repository.delete(capturedTx)

            assertNull(db.transactionDao().getById(capturedTx))
            val pending = db.installmentDao().getById(installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertEquals(-5_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)

            repository.restore(snapshot)

            assertNotNull(db.transactionDao().getById(capturedTx))
            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(capturedTx, restored.paymentTxId)
            assertEquals(InstallmentPaymentKind.CAPTURED.key, restored.paymentKind)
            assertEquals(-5_000L, db.accountDao().getById(cashea)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar la otra pata de un pago capturado no borra la captura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val checking = newAccount(db, balance = 5_000L)
            val cashea = newAccount(db, balance = -5_000L, kind = "BNPL")
            val bankTx = newTransaction(db, checking, amountMinor = -5_000L, category = "TRANSFER")
            val capturedTx = db.transactionDao().insert(
                TransactionEntity(
                    accountId = cashea,
                    occurredAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    description = "Cashea · pago de cuota",
                    category = TransactionCategory.TRANSFER.key,
                    status = "CONFIRMED",
                    source = SourceType.NOTIFICATION.key,
                )
            )
            val pairId = db.transferPairDao().insert(
                TransferPairEntity(
                    outTransactionId = bankTx,
                    inTransactionId = capturedTx,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            db.transactionDao().setTransferPair(bankTx, pairId)
            db.transactionDao().setTransferPair(capturedTx, pairId)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = cashea,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PAID",
                    paymentTxId = capturedTx,
                    paymentKind = InstallmentPaymentKind.CAPTURED.key,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(bankTx))
            repository.delete(bankTx)

            assertNull(db.transactionDao().getById(bankTx))
            assertNotNull(db.transactionDao().getById(capturedTx))
            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)

            repository.restore(snapshot)

            assertNotNull(db.transactionDao().getById(bankTx))
            assertNotNull(db.transactionDao().getById(capturedTx))
            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(InstallmentPaymentKind.CAPTURED.key, restored.paymentKind)
        }
    }

    @Test
    fun `borrar un aporte a una meta lo quita y lo restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 1_000L)
            val txId = newTransaction(db, accountId, amountMinor = -200L)
            val goalId = db.savingsGoalDao().insertGoal(
                SavingsGoalEntity(
                    name = "Viaje",
                    targetMinor = 1_000L,
                    currency = "USD",
                    createdAt = 0L,
                )
            )
            val contributionId = db.savingsGoalDao().insertContribution(
                SavingsContributionEntity(
                    goalId = goalId,
                    amountMinor = 200L,
                    contributedAt = 0L,
                    txId = txId,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            assertNotNull(snapshot.savingsContribution)
            repository.delete(txId)

            assertTrue(db.savingsGoalDao().getAllContributionsForExport().isEmpty())
            assertEquals(1_200L, db.accountDao().getById(accountId)!!.lastBalanceMinor)

            repository.restore(snapshot)

            val restored = db.savingsGoalDao().getAllContributionsForExport().single()
            assertEquals(contributionId, restored.id)
            assertEquals(txId, restored.txId)
            assertEquals(1_000L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `borrar el movimiento principal de un prestamo lo desvincula y se restaura`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 0L)
            val txId = newTransaction(
                db, accountId, amountMinor = -5_000L, category = "LOAN",
            )
            val loanId = db.personalLoanDao().insertLoan(
                PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 5_000L,
                    currency = "USD",
                    startedAt = 1_000L,
                    status = "OPEN",
                    createdAt = 1_000L,
                    txId = txId,
                    linkedPrevCategory = null,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            assertNotNull(snapshot.personalLoan)
            repository.delete(txId)

            assertNull(db.transactionDao().getById(txId))
            assertNull(db.personalLoanDao().getLoan(loanId)!!.txId)

            repository.restore(snapshot)

            assertEquals(txId, db.personalLoanDao().getLoan(loanId)!!.txId)
            assertEquals("LOAN", db.transactionDao().getById(txId)!!.category)
        }
    }

    @Test
    fun `borrar el movimiento de un pago lo desvincula y reabre el prestamo`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 0L)
            val txId = newTransaction(
                db, accountId, amountMinor = 5_000L, category = "LOAN",
            )
            val loanId = db.personalLoanDao().insertLoan(
                PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 5_000L,
                    currency = "USD",
                    startedAt = 1_000L,
                    status = "SETTLED",
                    createdAt = 1_000L,
                )
            )
            db.personalLoanDao().insertPayment(
                PersonalLoanPaymentEntity(
                    loanId = loanId,
                    amountMinor = 5_000L,
                    currency = "USD",
                    paidAt = 2_000L,
                    txId = txId,
                )
            )

            val snapshot = assertNotNull(repository.snapshotForDelete(txId))
            assertNotNull(snapshot.loanPayment)
            assertNotNull(snapshot.loanForPayment)
            repository.delete(txId)

            assertNull(db.transactionDao().getById(txId))
            assertTrue(db.personalLoanDao().getAllPaymentsForExport().isEmpty())
            assertEquals("OPEN", db.personalLoanDao().getLoan(loanId)!!.status)

            repository.restore(snapshot)

            val payment = db.personalLoanDao().getAllPaymentsForExport().single()
            assertEquals(txId, payment.txId)
            assertEquals("SETTLED", db.personalLoanDao().getLoan(loanId)!!.status)
        }
    }

    @Test
    fun `actualizar un movimiento sin cambios de monto ni cuenta conserva el saldo`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 700L)
            val txId = newTransaction(db, accountId, amountMinor = -300L)

            repository.updateMovement(
                id = txId,
                description = "Nuevo texto",
                amountMinor = -300L,
                currencyCode = "USD",
                occurredAt = 2_000L,
                accountId = accountId,
            )

            val updated = assertNotNull(db.transactionDao().getById(txId))
            assertEquals("Nuevo texto", updated.description)
            assertEquals(2_000L, updated.occurredAt)
            assertEquals(700L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `cambiar solo el monto ajusta el saldo por la diferencia`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 700L)
            val txId = newTransaction(db, accountId, amountMinor = -300L)

            repository.updateMovement(
                id = txId,
                description = "Movimiento",
                amountMinor = -500L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                accountId = accountId,
            )

            assertEquals(500L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
            assertEquals(-500L, db.transactionDao().getById(txId)!!.amountMinor)
        }
    }

    @Test
    fun `mover de cuenta revierte el saldo anterior y aplica el nuevo`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val from = newAccount(db, balance = 700L)
            val to = newAccount(db, balance = 1_000L)
            val txId = newTransaction(db, from, amountMinor = -300L)

            repository.updateMovement(
                id = txId,
                description = "Movimiento",
                amountMinor = -400L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                accountId = to,
            )

            assertEquals(1_000L, db.accountDao().getById(from)!!.lastBalanceMinor)
            assertEquals(600L, db.accountDao().getById(to)!!.lastBalanceMinor)
            assertEquals(to, db.transactionDao().getById(txId)!!.accountId)
        }
    }

    @Test
    fun `actualizar un movimiento no manual no toca los saldos`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val from = newAccount(db, balance = 700L)
            val to = newAccount(db, balance = 1_000L)
            val txId = newTransaction(db, from, amountMinor = -300L, source = SourceType.PORTAL)

            repository.updateMovement(
                id = txId,
                description = "Movimiento del banco",
                amountMinor = -400L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                accountId = to,
            )

            assertEquals(700L, db.accountDao().getById(from)!!.lastBalanceMinor)
            assertEquals(1_000L, db.accountDao().getById(to)!!.lastBalanceMinor)
            assertEquals(to, db.transactionDao().getById(txId)!!.accountId)
        }
    }

    @Test
    fun `actualizar con monto cero se rechaza sin tocar saldo ni cuota`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val accountId = newAccount(db, balance = 700L)
            val txId = newTransaction(db, accountId, amountMinor = -300L)

            repository.updateMovement(
                id = txId,
                description = "Otro texto",
                amountMinor = 0L,
                currencyCode = "USD",
                occurredAt = 2_000L,
                accountId = accountId,
            )
            repository.updateDetails(txId, "Otro texto", 0L, "USD")

            val tx = assertNotNull(db.transactionDao().getById(txId))
            assertEquals("Movimiento", tx.description)
            assertEquals(-300L, tx.amountMinor)
            assertEquals(700L, db.accountDao().getById(accountId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `no se mueve de cuenta un movimiento con par de transferencia`() {
        runBlocking {
            val db = newDb()
            val repository = repository(db)
            val from = newAccount(db, balance = 700L)
            val to = newAccount(db, balance = 1_000L)
            val txId = newTransaction(db, from, amountMinor = -300L)
            db.transactionDao().setTransferPair(txId, 99L)

            repository.updateMovement(
                id = txId,
                description = "Movimiento",
                amountMinor = -300L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                accountId = to,
            )

            assertEquals(from, db.transactionDao().getById(txId)!!.accountId)
            assertEquals(700L, db.accountDao().getById(from)!!.lastBalanceMinor)
            assertEquals(1_000L, db.accountDao().getById(to)!!.lastBalanceMinor)
        }
    }

    private suspend fun linkedPayment(db: TubolsilloDatabase): LinkedFixture {
        val checking = newAccount(db, balance = 6_000L)
        val cashea = newAccount(db, balance = 0L, kind = "BNPL")
        val bankTx = newTransaction(
            db, checking, amountMinor = -5_000L, source = SourceType.PORTAL, category = "MERCHANT",
        )
        val inTx = newTransaction(
            db, cashea, amountMinor = 5_000L, source = SourceType.MANUAL, category = "TRANSFER",
        )
        val pairId = db.transferPairDao().insert(
            TransferPairEntity(
                outTransactionId = bankTx,
                inTransactionId = inTx,
                matchConfidence = 1.0,
                isConfirmed = true,
            )
        )
        db.transactionDao().setTransferPair(bankTx, pairId)
        db.transactionDao().setTransferPair(inTx, pairId)
        db.transactionDao().updateCategory(bankTx, "TRANSFER")
        val installmentId = db.installmentDao().insert(
            InstallmentEntity(
                accountId = cashea,
                dueAt = 2_000L,
                amountMinor = 5_000L,
                currency = "USD",
                status = "PAID",
                paymentTxId = inTx,
                paymentKind = InstallmentPaymentKind.LINKED.key,
                linkedPrevCategory = "MERCHANT",
            )
        )
        return LinkedFixture(bankTx = bankTx, inTx = inTx, installmentId = installmentId)
    }

    private data class LinkedFixture(
        val bankTx: Long,
        val inTx: Long,
        val installmentId: Long,
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> allocate(clazz: Class<T>): T {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }
}
