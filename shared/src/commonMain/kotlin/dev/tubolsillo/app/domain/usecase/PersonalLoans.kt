package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.LoanDirection
import dev.tubolsillo.app.domain.model.LoanStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlin.math.abs

/** Movimiento existente que puede ser el alta de un préstamo o un cobro/pago. */
data class LoanMovementCandidate(
    val transactionId: Long,
    val accountName: String,
    val occurredAt: Long,
    val amountMinor: Long,
    val currency: String,
    val description: String,
)

/**
 * Filtra movimientos bancarios que pueden vincularse a un préstamo: signo
 * correcto, cuenta líquida, sin par de transferencia y que no sea ya otro
 * movimiento de préstamo. Puro para poder probarlo sin base de datos.
 */
object LoanMovementMatcher {

    private const val DAY_MS = 86_400_000L

    /**
     * [expectedSign] es el signo que tiene el dinero en la cuenta: -1 cuando
     * sale (prestar o pagar) y +1 cuando entra (cobrar o recibir prestado).
     */
    fun candidates(
        transactions: List<TransactionEntity>,
        accountsById: Map<Long, AccountEntity>,
        expectedSign: Int,
        linkedTxIds: Set<Long> = emptySet(),
        nowMs: Long = nowMillis(),
        windowDays: Int = 60,
        limit: Int = 10,
    ): List<LoanMovementCandidate> {
        val from = nowMs - windowDays * DAY_MS
        return transactions
            .asSequence()
            .filter { it.id !in linkedTxIds }
            .filter { it.amountMinor != 0L && if (expectedSign > 0) it.amountMinor > 0 else it.amountMinor < 0 }
            .filter { it.transferPairId == null }
            .filter { it.occurredAt in from..nowMs }
            .filter {
                val category = TransactionCategory.fromKey(it.category)
                category != TransactionCategory.TRANSFER && category != TransactionCategory.LOAN
            }
            .mapNotNull { tx ->
                val account = accountsById[tx.accountId] ?: return@mapNotNull null
                if (AccountKind.fromKey(account.kind).isDebt) return@mapNotNull null
                LoanMovementCandidate(
                    transactionId = tx.id,
                    accountName = account.name,
                    occurredAt = tx.occurredAt,
                    amountMinor = tx.amountMinor,
                    currency = tx.currency,
                    description = tx.description,
                )
            }
            .sortedByDescending { it.occurredAt }
            .take(limit)
            .toList()
    }
}

/** Préstamo borrado, con lo necesario para deshacer desde la snackbar. */
data class DeletedPersonalLoan(
    val loan: PersonalLoanEntity,
    val payments: List<PersonalLoanPaymentEntity>,
    val deletedTransactions: List<TransactionEntity>,
    val linkedTransactions: List<TransactionEntity>,
)

/** Cobro o pago borrado. */
data class DeletedLoanPayment(
    val payment: PersonalLoanPaymentEntity,
    val deletedTransaction: TransactionEntity?,
    val linkedTransaction: TransactionEntity?,
)

/**
 * Alta de un préstamo personal. Opcionalmente mueve el dinero: lo saca de una
 * cuenta líquida al prestar o lo deposita al recibir un préstamo. La categoría
 * LOAN no cuenta como gasto ni ingreso (ver PeriodMetrics).
 */
class CreatePersonalLoan(
    private val loanDao: PersonalLoanDao,
    private val transactionDao: TransactionDao,
    private val accountRepository: AccountRepository,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
) {

    suspend fun execute(
        direction: LoanDirection,
        personName: String,
        principalMinor: Long,
        currency: String,
        startedAt: Long = nowMillis(),
        dueAt: Long? = null,
        note: String? = null,
        accountId: Long? = null,
        existingTxId: Long? = null,
    ): Long {
        require(personName.isNotBlank()) { "Escribe el nombre de la persona." }
        require(principalMinor > 0L) { "El monto debe ser mayor que cero." }
        return inRoomTransaction {
            var txId: Long? = null
            var previousCategory: String? = null
            when {
                existingTxId != null -> {
                    val tx = requireNotNull(transactionDao.getById(existingTxId)) {
                        "El movimiento no existe."
                    }
                    requireLiquid(tx.accountId)
                    require(!isLoanMovement(tx.id)) {
                        "Ese movimiento ya está vinculado a un préstamo."
                    }
                    require(tx.transferPairId == null) {
                        "El movimiento ya es parte de una transferencia."
                    }
                    val expectedPositive = direction == LoanDirection.BORROWED
                    require((tx.amountMinor > 0) == expectedPositive) {
                        if (direction == LoanDirection.LENT) {
                            "Para un préstamo que diste, el movimiento debe ser una salida."
                        } else {
                            "Para un préstamo que recibiste, el movimiento debe ser una entrada."
                        }
                    }
                    previousCategory = tx.category
                    transactionDao.updateCategory(tx.id, TransactionCategory.LOAN.key)
                    txId = tx.id
                }

                accountId != null -> {
                    val account = requireLiquid(accountId)
                    val moved = convert(principalMinor, currency, account.currency, startedAt)
                    val signed = if (direction == LoanDirection.LENT) -moved else moved
                    txId = insertMovement(
                        account = account,
                        occurredAt = startedAt,
                        amountMinor = signed,
                        description = loanDescription(direction, personName),
                    )
                }
            }
            loanDao.insertLoan(
                PersonalLoanEntity(
                    direction = direction.key,
                    personName = personName.trim(),
                    principalMinor = principalMinor,
                    currency = currency,
                    startedAt = startedAt,
                    dueAt = dueAt,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    status = LoanStatus.OPEN.key,
                    createdAt = nowMillis(),
                    txId = txId,
                    linkedPrevCategory = previousCategory,
                )
            )
        }
    }

    private suspend fun insertMovement(
        account: AccountEntity,
        occurredAt: Long,
        amountMinor: Long,
        description: String,
    ): Long {
        val id = transactionDao.insert(
            TransactionEntity(
                accountId = account.id,
                occurredAt = occurredAt,
                amountMinor = amountMinor,
                currency = account.currency,
                description = description,
                rawDescription = description,
                category = TransactionCategory.LOAN.key,
                status = TxStatus.CONFIRMED.key,
                source = SourceType.MANUAL.key,
                usdEquivalentMinor = converter.usdMinor(amountMinor, account.currency, occurredAt),
            )
        )
        accountRepository.applyTransactionDelta(account.id, amountMinor, account.currency)
        return id
    }

    private suspend fun requireLiquid(accountId: Long): AccountEntity {
        val account = requireNotNull(accountRepository.getById(accountId)) {
            "La cuenta no existe."
        }
        require(!AccountKind.fromKey(account.kind).isDebt) {
            "Solo se puede mover dinero desde una cuenta líquida."
        }
        return account
    }

    private suspend fun isLoanMovement(transactionId: Long): Boolean =
        loanDao.getLoanByTxId(transactionId) != null ||
            loanDao.getPaymentByTxId(transactionId) != null

    private suspend fun convert(amountMinor: Long, from: String, to: String, at: Long): Long =
        if (from.equals(to, ignoreCase = true)) {
            amountMinor
        } else {
            requireNotNull(converter.convertMinor(amountMinor, from, to, at)) {
                "No hay tasa para convertir de $from a $to."
            }
        }

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}

/**
 * Cobro (préstamo LENT) o pago (BORROWED). El monto se guarda convertido a la
 * moneda del préstamo con la tasa del día; el movimiento usa la moneda de la
 * cuenta. Al llegar al total, el préstamo queda saldado.
 */
class RecordLoanPayment(
    private val loanDao: PersonalLoanDao,
    private val transactionDao: TransactionDao,
    private val accountRepository: AccountRepository,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
) {

    suspend fun execute(
        loanId: Long,
        amountMinor: Long,
        currency: String,
        paidAt: Long = nowMillis(),
        accountId: Long? = null,
        existingTxId: Long? = null,
        note: String? = null,
        allowOverpayment: Boolean = false,
    ): Long {
        return inRoomTransaction {
            val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
            val direction = LoanDirection.fromKey(loan.direction)
            require(LoanStatus.fromKey(loan.status) == LoanStatus.OPEN) {
                "El préstamo ya está cerrado."
            }
            val alreadyPaid = loanDao.getPayments(loanId).sumOf { abs(it.amountMinor) }
            val remaining = (loan.principalMinor - alreadyPaid).coerceAtLeast(0L)

            var amountInLoanCurrency = convert(amountMinor, currency, loan.currency, paidAt)
            var txId: Long? = null
            var previousCategory: String? = null
            when {
                existingTxId != null -> {
                    val tx = requireNotNull(transactionDao.getById(existingTxId)) {
                        "El movimiento no existe."
                    }
                    requireLiquid(tx.accountId)
                    require(!isLoanMovement(tx.id)) {
                        "Ese movimiento ya está vinculado a un préstamo."
                    }
                    require(tx.transferPairId == null) {
                        "El movimiento ya es parte de una transferencia."
                    }
                    // Prestar sale de la cuenta; cobrar entra. Devolver un
                    // préstamo sale; recibir la devolución entra.
                    val expectedPositive = direction == LoanDirection.LENT
                    require((tx.amountMinor > 0) == expectedPositive) {
                        if (direction == LoanDirection.LENT) {
                            "Un cobro debe ser una entrada de dinero."
                        } else {
                            "Un pago debe ser una salida de dinero."
                        }
                    }
                    amountInLoanCurrency = convert(
                        abs(tx.amountMinor),
                        tx.currency,
                        loan.currency,
                        tx.occurredAt,
                    )
                    previousCategory = tx.category
                    transactionDao.updateCategory(tx.id, TransactionCategory.LOAN.key)
                    txId = tx.id
                }

                accountId != null -> {
                    require(amountMinor > 0L) { "El monto debe ser mayor que cero." }
                    val account = requireLiquid(accountId)
                    amountInLoanCurrency = convert(amountMinor, currency, loan.currency, paidAt)
                    val accountAmount = convert(amountMinor, currency, account.currency, paidAt)
                    val signed = if (direction == LoanDirection.LENT) accountAmount else -accountAmount
                    txId = insertMovement(
                        account = account,
                        occurredAt = paidAt,
                        amountMinor = signed,
                        description = paymentDescription(direction, loan.personName),
                    )
                }
            }
            require(amountInLoanCurrency > 0L) { "El monto debe ser mayor que cero." }
            require(allowOverpayment || amountInLoanCurrency <= remaining) {
                "El monto supera el saldo pendiente del préstamo."
            }

            val paymentId = loanDao.insertPayment(
                PersonalLoanPaymentEntity(
                    loanId = loan.id,
                    amountMinor = amountInLoanCurrency,
                    currency = loan.currency,
                    paidAt = paidAt,
                    txId = txId,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    linkedPrevCategory = previousCategory,
                )
            )
            if (alreadyPaid + amountInLoanCurrency >= loan.principalMinor) {
                loanDao.updateStatus(loan.id, LoanStatus.SETTLED.key)
            }
            paymentId
        }
    }

    private suspend fun insertMovement(
        account: AccountEntity,
        occurredAt: Long,
        amountMinor: Long,
        description: String,
    ): Long {
        val id = transactionDao.insert(
            TransactionEntity(
                accountId = account.id,
                occurredAt = occurredAt,
                amountMinor = amountMinor,
                currency = account.currency,
                description = description,
                rawDescription = description,
                category = TransactionCategory.LOAN.key,
                status = TxStatus.CONFIRMED.key,
                source = SourceType.MANUAL.key,
                usdEquivalentMinor = converter.usdMinor(amountMinor, account.currency, occurredAt),
            )
        )
        accountRepository.applyTransactionDelta(account.id, amountMinor, account.currency)
        return id
    }

    private suspend fun requireLiquid(accountId: Long): AccountEntity {
        val account = requireNotNull(accountRepository.getById(accountId)) {
            "La cuenta no existe."
        }
        require(!AccountKind.fromKey(account.kind).isDebt) {
            "Solo se puede mover dinero desde una cuenta líquida."
        }
        return account
    }

    private suspend fun isLoanMovement(transactionId: Long): Boolean =
        loanDao.getLoanByTxId(transactionId) != null ||
            loanDao.getPaymentByTxId(transactionId) != null

    private suspend fun convert(amountMinor: Long, from: String, to: String, at: Long): Long =
        if (from.equals(to, ignoreCase = true)) {
            amountMinor
        } else {
            requireNotNull(converter.convertMinor(amountMinor, from, to, at)) {
                "No hay tasa para convertir de $from a $to."
            }
        }

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}

/** Marcar saldado o perdonar un préstamo sin registrar movimientos. */
class UpdatePersonalLoanStatus(
    private val loanDao: PersonalLoanDao,
) {

    suspend fun markSettled(loanId: Long) {
        val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
        loanDao.updateStatus(loan.id, LoanStatus.SETTLED.key)
    }

    suspend fun forgive(loanId: Long) {
        val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
        require(LoanDirection.fromKey(loan.direction) == LoanDirection.LENT) {
            "Solo puedes perdonar lo que te deben."
        }
        loanDao.updateStatus(loan.id, LoanStatus.FORGIVEN.key)
    }

    /** Reabre un préstamo cerrado por error. */
    suspend fun reopen(loanId: Long) {
        val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
        loanDao.updateStatus(loan.id, LoanStatus.OPEN.key)
    }
}

/**
 * Borra un préstamo (o uno de sus cobros) y revierte lo que hizo la app: los
 * movimientos MANUAL se borran y devuelven el saldo; los movimientos que se
 * habían vinculado vuelven a su categoría anterior. Las capturas del banco
 * nunca se borran. [undo] reconstruye exactamente lo borrado.
 */
class DeletePersonalLoan(
    private val loanDao: PersonalLoanDao,
    private val transactionDao: TransactionDao,
    private val accountRepository: AccountRepository,
    private val database: TubolsilloDatabase,
) {

    suspend fun execute(loanId: Long): DeletedPersonalLoan {
        return inRoomTransaction {
            val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
            val payments = loanDao.getPayments(loanId)
            val deleted = mutableListOf<TransactionEntity>()
            val linked = mutableListOf<TransactionEntity>()
            loan.txId?.let { id ->
                removeMovement(id, loan.linkedPrevCategory, deleted, linked)
            }
            payments.forEach { payment ->
                payment.txId?.let { id ->
                    removeMovement(id, payment.linkedPrevCategory, deleted, linked)
                }
                loanDao.deletePayment(payment.id)
            }
            loanDao.deleteLoan(loan.id)
            DeletedPersonalLoan(
                loan = loan,
                payments = payments,
                deletedTransactions = deleted,
                linkedTransactions = linked,
            )
        }
    }

    suspend fun undo(deleted: DeletedPersonalLoan) {
        inRoomTransaction {
            deleted.deletedTransactions.forEach { restoreTransaction(it) }
            loanDao.insertLoan(deleted.loan)
            deleted.payments.forEach { loanDao.insertPayment(it) }
            deleted.linkedTransactions.forEach {
                transactionDao.updateCategory(it.id, TransactionCategory.LOAN.key)
            }
        }
    }

    suspend fun deletePayment(loanId: Long, paymentId: Long): DeletedLoanPayment {
        val payment = requireNotNull(loanDao.getPayment(paymentId)) { "El pago no existe." }
        require(payment.loanId == loanId) { "El pago no pertenece a ese préstamo." }
        val loan = requireNotNull(loanDao.getLoan(loanId)) { "El préstamo no existe." }
        return inRoomTransaction {
            val deleted = mutableListOf<TransactionEntity>()
            val linked = mutableListOf<TransactionEntity>()
            payment.txId?.let { removeMovement(it, payment.linkedPrevCategory, deleted, linked) }
            loanDao.deletePayment(payment.id)
            val paid = loanDao.getPayments(loanId).sumOf { abs(it.amountMinor) }
            if (LoanStatus.fromKey(loan.status) == LoanStatus.SETTLED &&
                paid < loan.principalMinor
            ) {
                loanDao.updateStatus(loanId, LoanStatus.OPEN.key)
            }
            DeletedLoanPayment(
                payment = payment,
                deletedTransaction = deleted.firstOrNull(),
                linkedTransaction = linked.firstOrNull(),
            )
        }
    }

    suspend fun undoDeletePayment(deleted: DeletedLoanPayment) {
        inRoomTransaction {
            deleted.deletedTransaction?.let { restoreTransaction(it) }
            loanDao.insertPayment(deleted.payment)
            deleted.linkedTransaction?.let {
                transactionDao.updateCategory(it.id, TransactionCategory.LOAN.key)
            }
            val loan = loanDao.getLoan(deleted.payment.loanId) ?: return@inRoomTransaction
            if (LoanStatus.fromKey(loan.status) == LoanStatus.FORGIVEN) return@inRoomTransaction
            val paid = loanDao.getPayments(loan.id).sumOf { abs(it.amountMinor) }
            if (paid >= loan.principalMinor) {
                loanDao.updateStatus(loan.id, LoanStatus.SETTLED.key)
            }
        }
    }

    private suspend fun removeMovement(
        transactionId: Long,
        previousCategory: String?,
        deleted: MutableList<TransactionEntity>,
        linked: MutableList<TransactionEntity>,
    ) {
        val tx = transactionDao.getById(transactionId) ?: return
        if (previousCategory != null) {
            transactionDao.updateCategory(tx.id, previousCategory)
            linked.add(tx)
            return
        }
        if (tx.source != SourceType.MANUAL.key) return
        accountRepository.applyTransactionDelta(tx.accountId, -tx.amountMinor, tx.currency)
        transactionDao.deleteById(tx.id)
        deleted.add(tx)
    }

    private suspend fun restoreTransaction(tx: TransactionEntity) {
        transactionDao.insert(tx)
        accountRepository.applyTransactionDelta(tx.accountId, tx.amountMinor, tx.currency)
    }

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}

private fun loanDescription(direction: LoanDirection, personName: String): String =
    if (direction == LoanDirection.LENT) "Préstamo a $personName" else "Préstamo de $personName"

private fun paymentDescription(direction: LoanDirection, personName: String): String =
    if (direction == LoanDirection.LENT) "Cobro a $personName" else "Pago a $personName"
