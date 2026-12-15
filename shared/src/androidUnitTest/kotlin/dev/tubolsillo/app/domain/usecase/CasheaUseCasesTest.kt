package dev.tubolsillo.app.domain.usecase

import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.receipts.BnplProvider
import dev.tubolsillo.app.domain.receipts.PendingInstallment
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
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
 * Devengo de Cashea: una compra es un gasto por el total en la línea BNPL, la
 * inicial es un pago (transferencia) y pagar una cuota mueve dinero entre
 * cuentas, no es gasto.
 */
class CasheaUseCasesTest {

    private fun newDb(): TubolsilloDatabase =
        Room.inMemoryDatabaseBuilder(ContextWrapper(null), TubolsilloDatabase::class.java)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun accountRepository(db: TubolsilloDatabase) =
        AccountRepository(db.accountDao(), db.balanceSnapshotDao())

    private fun createPurchase(db: TubolsilloDatabase, converter: CurrencyConverter = FixedConverter()) =
        CreateCasheaPurchase(
            accountRepository = accountRepository(db),
            transactionDao = db.transactionDao(),
            transferPairDao = db.transferPairDao(),
            installmentDao = db.installmentDao(),
            database = db,
            converter = converter,
        )

    private fun payInstallment(db: TubolsilloDatabase, converter: CurrencyConverter = FixedConverter()) =
        PayInstallment(
            accountRepository = accountRepository(db),
            transactionDao = db.transactionDao(),
            transferPairDao = db.transferPairDao(),
            installmentDao = db.installmentDao(),
            personalLoanDao = db.personalLoanDao(),
            database = db,
            converter = converter,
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

    private suspend fun checking(db: TubolsilloDatabase, balance: Long = 10_000L): Long =
        accountRepository(db).create(
            institution = Institution.BANCARIBE,
            name = "Cuenta",
            kind = AccountKind.CHECKING,
            currencyCode = "USD",
            initialBalanceMinor = balance,
            creditLimitMinor = null,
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
    fun `vincular una cuota rechaza un movimiento de prestamo`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 0L)
            val casheaId = cashea(db)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 1_000L,
                    amountMinor = 1_000L,
                    currency = "USD",
                    status = "PENDING",
                )
            )
            val txId = db.transactionDao().insert(
                TransactionEntity(
                    accountId = checkingId,
                    occurredAt = 1_000L,
                    amountMinor = -1_000L,
                    currency = "USD",
                    description = "Préstamo a un amigo",
                    category = TransactionCategory.OTHER.key,
                    status = "CONFIRMED",
                    source = SourceType.MANUAL.key,
                )
            )
            db.personalLoanDao().insertLoan(
                dev.tubolsillo.app.core.db.entity.PersonalLoanEntity(
                    direction = "LENT",
                    personName = "Primo",
                    principalMinor = 1_000L,
                    currency = "USD",
                    startedAt = 1_000L,
                    status = "OPEN",
                    createdAt = 1_000L,
                    txId = txId,
                )
            )

            val error = assertFailsWith<IllegalArgumentException> {
                payInstallment(db).linkExisting(installmentId, txId)
            }
            assertTrue(error.message.orEmpty().contains("préstamo"))
        }
    }

    @Test
    fun `la compra es un gasto por el total y la inicial una transferencia`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val result = createPurchase(db).execute(
                CreateCasheaPurchase.Request(
                    totalMinor = 10_000L,
                    initialMinor = 2_000L,
                    installmentsCount = 3,
                    occurredAt = 1_000L,
                    description = "Zapatos",
                    inputCurrency = "USD",
                    initialPaymentAccountId = checkingId,
                )
            )

            val purchase = db.transactionDao().getById(result.purchaseTransactionId)!!
            assertEquals(-10_000L, purchase.amountMinor)
            assertEquals(TransactionCategory.MERCHANT.key, purchase.category)

            val accounts = db.accountDao()
            assertEquals(8_000L, accounts.getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-8_000L, accounts.getById(result.casheaAccountId)!!.lastBalanceMinor)

            val installments = db.installmentDao().getByTxId(result.purchaseTransactionId)
            assertEquals(3, installments.size)
            assertEquals(2_666L, installments[0].amountMinor)
            assertEquals(2_666L, installments[1].amountMinor)
            // La última absorbe el redondeo: suman exacto el financiado.
            assertEquals(2_668L, installments[2].amountMinor)
            assertEquals(8_000L, installments.sumOf { it.amountMinor })
            assertTrue(installments.all { it.currency == "USD" })
            assertTrue(installments.all { it.txId == result.purchaseTransactionId })
        }
    }

    @Test
    fun `una compra escrita en bolivares se convierte a la moneda de la linea`() {
        runBlocking {
            val db = newDb()
            val result = createPurchase(db).execute(
                CreateCasheaPurchase.Request(
                    // 10.000 Bs. a 100 Bs. por dólar = 100 USD.
                    totalMinor = 1_000_000L,
                    installmentsCount = 3,
                    occurredAt = 1_000L,
                    description = "Audífonos",
                    inputCurrency = "VES",
                )
            )
            val casheaId = result.casheaAccountId
            assertEquals("USD", db.accountDao().getById(casheaId)!!.currency)
            val purchase = db.transactionDao().getById(result.purchaseTransactionId)!!
            assertEquals(-10_000L, purchase.amountMinor)
            assertEquals("USD", purchase.currency)
            assertEquals(
                10_000L,
                db.installmentDao().getByTxId(result.purchaseTransactionId).sumOf { it.amountMinor },
            )
        }
    }

    @Test
    fun `pagar una cuota es transferencia, marca PAID y se puede deshacer`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 2_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PENDING",
                )
            )
            val useCase = payInstallment(db)
            useCase.execute(installmentId, checkingId, 5_000L, 1_500L)

            assertEquals("PAID", db.installmentDao().getById(installmentId)!!.status)
            assertEquals(5_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)

            val transactions = db.transactionDao().observeAll().first()
            assertEquals(2, transactions.size)
            val pairId = assertNotNull(transactions.first().transferPairId)
            assertNotNull(db.transferPairDao().getById(pairId))
            assertTrue(transactions.all { it.category == TransactionCategory.TRANSFER.key })

            // Ni período ni presupuesto la cuentan como gasto.
            val metrics = PeriodMetricsCalculator(TotalsCalculator())
                .compute(transactions, mapOf("USD" to 1.0))
            assertEquals(0.0, metrics.expenseUsd)
            assertEquals(0.0, metrics.incomeUsd)
            val budget = BudgetCalculator(TotalsCalculator()).monthData(
                month = "2026-11",
                transactions = transactions.map { TransactionWithTags(it, emptyList()) },
                budgets = emptyList(),
                rates = mapOf("USD" to 1.0),
                categoryById = emptyMap(),
            )
            assertEquals(0.0, budget.totalSpentUsd)

            assertTrue(useCase.undoByInstallment(installmentId))

            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)
            assertEquals(10_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertNull(db.transferPairDao().getById(pairId))
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
        }
    }

    @Test
    fun `marcar pagada no registra movimiento`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -3_000L)
            val installmentId = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 2_000L,
                    amountMinor = 3_000L,
                    currency = "USD",
                    status = "PENDING",
                )
            )
            val useCase = payInstallment(db)
            assertTrue(useCase.markPaid(installmentId))
            assertEquals("PAID", db.installmentDao().getById(installmentId)!!.status)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
            assertEquals(-3_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `vincular un pago existente no toca su saldo y se deshace tras reiniciar`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 6_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val bankTx = bankTransaction(db, checkingId, -5_000L)

            payInstallment(db).linkExisting(installmentId, bankTx)

            val linked = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", linked.status)
            assertEquals(InstallmentPaymentKind.LINKED.key, linked.paymentKind)
            assertEquals(TransactionCategory.MERCHANT.key, linked.linkedPrevCategory)
            assertNotNull(linked.paymentTxId)

            val bank = assertNotNull(db.transactionDao().getById(bankTx))
            assertEquals(TransactionCategory.TRANSFER.key, bank.category)
            assertNotNull(bank.transferPairId)
            assertEquals(-5_000L, bank.amountMinor)
            assertEquals(6_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(2, db.transactionDao().observeAll().first().size)

            // Otro caso de uso lee la cuota de la base, como tras reiniciar la app.
            assertTrue(payInstallment(db).undoByInstallment(installmentId))

            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PENDING", restored.status)
            assertNull(restored.paymentTxId)
            assertNull(restored.paymentKind)
            assertNull(restored.linkedPrevCategory)
            val bankAfter = assertNotNull(db.transactionDao().getById(bankTx))
            assertEquals(TransactionCategory.MERCHANT.key, bankAfter.category)
            assertNull(bankAfter.transferPairId)
            assertEquals(-5_000L, bankAfter.amountMinor)
            assertEquals(6_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(1, db.transactionDao().observeAll().first().size)
        }
    }

    @Test
    fun `el pago registrado se deshace desde la base sin el objeto en memoria`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)

            assertTrue(payInstallment(db).undoByInstallment(installmentId))

            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)
            assertNull(db.installmentDao().getById(installmentId)!!.paymentKind)
            assertEquals(10_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
        }
    }

    @Test
    fun `marcar pagada guarda MARKED y se desmarca tras reiniciar`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -3_000L)
            val installmentId = installInstallment(db, casheaId, amount = 3_000L)
            payInstallment(db).markPaid(installmentId)

            val marked = db.installmentDao().getById(installmentId)!!
            assertEquals(InstallmentPaymentKind.MARKED.key, marked.paymentKind)
            assertNull(marked.paymentTxId)

            assertTrue(payInstallment(db).undoByInstallment(installmentId))
            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)
            assertNull(db.installmentDao().getById(installmentId)!!.paymentKind)
        }
    }

    @Test
    fun `un pago que no coincide exige confirmacion`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val useCase = payInstallment(db)

            assertFailsWith<IllegalArgumentException> {
                useCase.execute(installmentId, checkingId, 4_000L, 1_500L)
            }
            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)

            useCase.execute(installmentId, checkingId, 4_000L, 1_500L, allowMismatch = true)
            assertEquals("PAID", db.installmentDao().getById(installmentId)!!.status)
        }
    }

    @Test
    fun `anular una compra revierte compra inicial y pagos y se puede deshacer`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val result = createPurchase(db).execute(
                CreateCasheaPurchase.Request(
                    totalMinor = 10_000L,
                    initialMinor = 2_000L,
                    installmentsCount = 3,
                    occurredAt = 1_000L,
                    description = "Zapatos",
                    inputCurrency = "USD",
                    initialPaymentAccountId = checkingId,
                )
            )
            val casheaId = result.casheaAccountId
            payInstallment(db).execute(result.installmentIds.first(), checkingId, 2_666L, 2_000L)
            assertEquals(5_334L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_334L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)

            val cancel = CancelCasheaPurchase(
                accountRepository = accountRepository(db),
                transactionDao = db.transactionDao(),
                transferPairDao = db.transferPairDao(),
                installmentDao = db.installmentDao(),
                tagDao = db.tagDao(),
                splitDao = db.splitDao(),
                database = db,
            )
            val snapshot = assertNotNull(cancel.cancel(result.purchaseTransactionId))

            assertEquals(10_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
            assertTrue(
                db.installmentDao().getByTxId(result.purchaseTransactionId)
                    .all { it.status == "SKIPPED" }
            )

            transactionRepository(db).restore(snapshot)

            assertEquals(5_334L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_334L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(5, db.transactionDao().observeAll().first().size)
            val restored = db.installmentDao().getByTxId(result.purchaseTransactionId)
            assertEquals("PAID", restored.first { it.amountMinor == 2_666L }.status)
            assertEquals(2, restored.count { it.status == "PENDING" })
        }
    }

    @Test
    fun `anular una deuda importada con parte pagada deja la linea en cero y se restaura`() {
        runBlocking {
            val db = newDb()
            val import = ImportBnplDebt(
                accountRepository = accountRepository(db),
                transactionDao = db.transactionDao(),
                installmentDao = db.installmentDao(),
                database = db,
                converter = FixedConverter(),
            )
            val result = import.execute(
                provider = BnplProvider.CASHEA,
                merchant = "Zapatos",
                totalMinor = 10_000L,
                currencyCode = "USD",
                occurredAt = 1_000L,
                pendingInstallments = listOf(
                    PendingInstallment(dueAtMillis = 2_000L, amountMinor = 2_000L),
                    PendingInstallment(dueAtMillis = 3_000L, amountMinor = 2_000L),
                ),
            )
            val casheaId = result.accountId
            val paidId = assertNotNull(result.paidTransactionId)
            // 10.000 de deuda menos 6.000 de parte pagada.
            assertEquals(-4_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)

            val cancel = CancelCasheaPurchase(
                accountRepository = accountRepository(db),
                transactionDao = db.transactionDao(),
                transferPairDao = db.transferPairDao(),
                installmentDao = db.installmentDao(),
                tagDao = db.tagDao(),
                splitDao = db.splitDao(),
                database = db,
            )
            val snapshot = assertNotNull(cancel.cancel(result.purchaseTransactionId))

            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertNull(db.transactionDao().getById(paidId))
            assertTrue(db.transactionDao().observeAll().first().isEmpty())

            transactionRepository(db).restore(snapshot)

            assertEquals(-4_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertNotNull(db.transactionDao().getById(paidId))
            val restored = db.installmentDao().getByTxId(result.purchaseTransactionId)
            assertEquals(2, restored.count { it.status == "PENDING" })
        }
    }

    @Test
    fun `un pago de Cashea capturado vincula la cuota pendiente mas cercana`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -10_000L)
            val first = installInstallment(db, casheaId, amount = 5_000L)
            val second = db.installmentDao().insert(
                InstallmentEntity(
                    accountId = casheaId,
                    dueAt = 8_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    status = "PENDING",
                )
            )
            val txId = db.transactionDao().insert(
                TransactionEntity(
                    accountId = casheaId,
                    occurredAt = 7_000L,
                    amountMinor = 5_000L,
                    currency = "USD",
                    description = "Cashea · pago de cuota",
                    category = TransactionCategory.TRANSFER.key,
                    status = "CONFIRMED",
                    source = SourceType.NOTIFICATION.key,
                )
            )

            assertTrue(LinkCapturedCasheaPayment(db.installmentDao(), db.transactionDao()).link(txId))

            assertEquals("PENDING", db.installmentDao().getById(first)!!.status)
            val paid = db.installmentDao().getById(second)!!
            assertEquals("PAID", paid.status)
            assertEquals(InstallmentPaymentKind.CAPTURED.key, paid.paymentKind)
            assertEquals(txId, paid.paymentTxId)
        }
    }

    @Test
    fun `desmarcar un pago capturado conserva la transaccion y el saldo`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val txId = capturedPayment(db, casheaId, amount = 5_000L)
            assertTrue(LinkCapturedCasheaPayment(db.installmentDao(), db.transactionDao()).link(txId))
            assertEquals(InstallmentPaymentKind.CAPTURED.key, db.installmentDao().getById(installmentId)!!.paymentKind)

            assertTrue(payInstallment(db).undoByInstallment(installmentId))

            assertEquals("PENDING", db.installmentDao().getById(installmentId)!!.status)
            assertNull(db.installmentDao().getById(installmentId)!!.paymentKind)
            assertNotNull(db.transactionDao().getById(txId))
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `anular una compra con cuota capturada no borra la captura`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val result = createPurchase(db).execute(
                CreateCasheaPurchase.Request(
                    totalMinor = 10_000L,
                    installmentsCount = 3,
                    occurredAt = 1_000L,
                    description = "Zapatos",
                    inputCurrency = "USD",
                    initialPaymentAccountId = checkingId,
                )
            )
            val installment = db.installmentDao().getById(result.installmentIds.first())!!
            val txId = capturedPayment(db, result.casheaAccountId, installment.amountMinor)
            assertTrue(LinkCapturedCasheaPayment(db.installmentDao(), db.transactionDao()).link(txId))

            val cancel = CancelCasheaPurchase(
                accountRepository = accountRepository(db),
                transactionDao = db.transactionDao(),
                transferPairDao = db.transferPairDao(),
                installmentDao = db.installmentDao(),
                tagDao = db.tagDao(),
                splitDao = db.splitDao(),
                database = db,
            )
            assertNotNull(cancel.cancel(result.purchaseTransactionId))

            assertNotNull(db.transactionDao().getById(txId))
            assertEquals("SKIPPED", db.installmentDao().getById(installment.id)!!.status)
            assertTrue(db.transactionDao().observeAll().first().any { it.id == txId })
        }
    }

    @Test
    fun `editar monto de cuota pendiente ajusta cuota y saldo de la linea`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)

            val updated = updateInstallment(db)
                .execute(installmentId, amountMinor = 6_500L, dueAt = 9_000L)

            assertEquals(6_500L, updated.amountMinor)
            assertEquals(9_000L, updated.dueAt)
            assertEquals(6_500L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(-6_500L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar cuota rechaza monto no positivo y cuota inexistente`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val useCase = updateInstallment(db)

            assertFailsWith<IllegalArgumentException> {
                useCase.execute(installmentId, amountMinor = 0L)
            }
            assertFailsWith<IllegalArgumentException> {
                useCase.execute(installmentId = 9_999L, amountMinor = 1_000L)
            }
            assertEquals(5_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar el monto del movimiento de pago sincroniza la cuota`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val installment = db.installmentDao().getById(installmentId)!!
            val paymentTxId = assertNotNull(installment.paymentTxId)

            transactionRepository(db).updateMovement(
                id = paymentTxId,
                description = "Pago cuota",
                amountMinor = 6_000L,
                currencyCode = "USD",
                occurredAt = 1_500L,
                accountId = casheaId,
            )

            assertEquals(6_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(1_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar el monto del pago desde detalles tambien sincroniza la cuota`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val paymentTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)

            transactionRepository(db).updateDetails(
                id = paymentTxId,
                description = "Pago cuota",
                amountMinor = 6_000L,
                currencyCode = "USD",
            )

            assertEquals(6_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(1_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `eliminar el movimiento de pago devuelve la cuota a pendiente y deshacer la deja pagada`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val paymentTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)
            val repository = transactionRepository(db)

            val snapshot = assertNotNull(repository.snapshotForDelete(paymentTxId))
            repository.delete(paymentTxId)

            val pending = db.installmentDao().getById(installmentId)!!
            assertEquals("PENDING", pending.status)
            assertNull(pending.paymentTxId)
            assertNull(pending.paymentKind)
            assertEquals(10_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())

            repository.restore(snapshot)

            val restored = db.installmentDao().getById(installmentId)!!
            assertEquals("PAID", restored.status)
            assertEquals(paymentTxId, restored.paymentTxId)
            assertEquals(InstallmentPaymentKind.REGISTERED.key, restored.paymentKind)
            assertEquals(5_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar cuota pagada registrada actualiza pago y saldos`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val paymentInTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)
            val inTx = assertNotNull(db.transactionDao().getById(paymentInTxId))
            val pair = assertNotNull(db.transferPairDao().getById(assertNotNull(inTx.transferPairId)))
            val outTxId = pair.outTransactionId

            updateInstallment(db).execute(installmentId, amountMinor = 6_000L, dueAt = 9_000L)

            assertEquals(6_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(9_000L, db.installmentDao().getById(installmentId)!!.dueAt)
            assertEquals(6_000L, db.transactionDao().getById(paymentInTxId)!!.amountMinor)
            assertEquals(-6_000L, db.transactionDao().getById(outTxId)!!.amountMinor)
            assertEquals(1_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(4_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar cuota pagada vinculada actualiza pago bancario sin tocar saldo del banco`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 6_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val bankTxId = bankTransaction(db, checkingId, -5_000L)
            payInstallment(db).linkExisting(installmentId, bankTxId)
            val paymentInTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)

            updateInstallment(db).execute(installmentId, amountMinor = 6_000L)

            assertEquals(6_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(6_000L, db.transactionDao().getById(paymentInTxId)!!.amountMinor)
            assertEquals(-6_000L, db.transactionDao().getById(bankTxId)!!.amountMinor)
            assertEquals(1_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(6_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar cuota capturada se rechaza sin tocar nada`() {
        runBlocking {
            val db = newDb()
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            val txId = capturedPayment(db, casheaId, amount = 5_000L)
            assertTrue(LinkCapturedCasheaPayment(db.installmentDao(), db.transactionDao()).link(txId))

            val error = assertFailsWith<IllegalArgumentException> {
                updateInstallment(db).execute(installmentId, amountMinor = 6_000L)
            }
            assertTrue(error.message.orEmpty().contains("avisó el banco"))
            assertEquals(5_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(5_000L, db.transactionDao().getById(txId)!!.amountMinor)
            assertEquals(-5_000L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
        }
    }

    @Test
    fun `editar cuota pendiente ajusta tambien el total de la compra`() {
        runBlocking {
            val db = newDb()
            val result = createPurchase(db).execute(
                CreateCasheaPurchase.Request(
                    totalMinor = 10_000L,
                    installmentsCount = 3,
                    occurredAt = 1_000L,
                    description = "Zapatos",
                    inputCurrency = "USD",
                )
            )
            val purchaseBefore = assertNotNull(db.transactionDao().getById(result.purchaseTransactionId))
            val installmentId = result.installmentIds.first()

            updateInstallment(db).execute(installmentId, amountMinor = 3_000L)

            val purchaseAfter = assertNotNull(db.transactionDao().getById(result.purchaseTransactionId))
            assertEquals(-9_667L, purchaseAfter.amountMinor)
            assertEquals(-9_667L, purchaseAfter.usdEquivalentMinor)
            assertEquals(purchaseBefore.occurredAt, purchaseAfter.occurredAt)
            assertEquals(-9_667L, db.accountDao().getById(result.casheaAccountId)!!.lastBalanceMinor)
            assertEquals(3_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
        }
    }

    @Test
    fun `editar cuota pagada con moneda sin tasa revierte todo`() {
        runBlocking {
            val db = newDb()
            val checkingId = checking(db, balance = 10_000L)
            val casheaId = cashea(db, balance = -5_000L)
            val installmentId = installInstallment(db, casheaId, amount = 5_000L)
            payInstallment(db).execute(installmentId, checkingId, 5_000L, 1_500L)
            val paymentInTxId = assertNotNull(db.installmentDao().getById(installmentId)!!.paymentTxId)
            val inTx = assertNotNull(db.transactionDao().getById(paymentInTxId))
            val pair = assertNotNull(db.transferPairDao().getById(assertNotNull(inTx.transferPairId)))
            val outTx = assertNotNull(db.transactionDao().getById(pair.outTransactionId))
            db.transactionDao().update(outTx.copy(currency = "EUR"))

            assertFailsWith<IllegalArgumentException> {
                updateInstallment(db).execute(installmentId, amountMinor = 6_000L)
            }

            assertEquals(5_000L, db.installmentDao().getById(installmentId)!!.amountMinor)
            assertEquals(5_000L, db.transactionDao().getById(paymentInTxId)!!.amountMinor)
            assertEquals(-5_000L, db.transactionDao().getById(outTx.id)!!.amountMinor)
            assertEquals(0L, db.accountDao().getById(casheaId)!!.lastBalanceMinor)
            assertEquals(5_000L, db.accountDao().getById(checkingId)!!.lastBalanceMinor)
        }
    }

    private suspend fun capturedPayment(
        db: TubolsilloDatabase,
        accountId: Long,
        amount: Long,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = 2_000L,
            amountMinor = amount,
            currency = "USD",
            description = "Cashea · pago de cuota",
            category = TransactionCategory.TRANSFER.key,
            status = "CONFIRMED",
            source = SourceType.NOTIFICATION.key,
        )
    )

    private suspend fun installInstallment(
        db: TubolsilloDatabase,
        accountId: Long,
        amount: Long,
    ): Long = db.installmentDao().insert(
        InstallmentEntity(
            accountId = accountId,
            dueAt = 2_000L,
            amountMinor = amount,
            currency = "USD",
            status = "PENDING",
        )
    )

    private suspend fun bankTransaction(
        db: TubolsilloDatabase,
        accountId: Long,
        amountMinor: Long,
        category: TransactionCategory = TransactionCategory.MERCHANT,
    ): Long = db.transactionDao().insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = 1_500L,
            amountMinor = amountMinor,
            currency = "USD",
            description = "Pago en comercio",
            category = category.key,
            status = "CONFIRMED",
            source = SourceType.PORTAL.key,
        )
    )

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
}
