package dev.tubolsillo.app.ui.loans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.LoanDirection
import dev.tubolsillo.app.domain.model.PersonalLoanView
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.PersonalLoanRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.CreatePersonalLoan
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.DeletePersonalLoan
import dev.tubolsillo.app.domain.usecase.DeletedLoanPayment
import dev.tubolsillo.app.domain.usecase.DeletedPersonalLoan
import dev.tubolsillo.app.domain.usecase.RecordLoanPayment
import dev.tubolsillo.app.domain.usecase.UpdatePersonalLoanStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Préstamos personales: alta, cobros, pagos y deshacer. */
class LoansViewModel(
    private val repository: PersonalLoanRepository,
    private val createPersonalLoan: CreatePersonalLoan,
    private val recordLoanPayment: RecordLoanPayment,
    private val updateStatus: UpdatePersonalLoanStatus,
    private val deletePersonalLoan: DeletePersonalLoan,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val converter: CurrencyConverter,
) : ViewModel() {

    val loans: StateFlow<List<PersonalLoanView>> = repository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Solo cuentas líquidas: el dinero sale o entra de una cuenta real. */
    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeActive()
        .map { list -> list.filter { !AccountKind.fromKey(it.kind).isDebt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val personNames: StateFlow<List<String>> = repository.observePersonNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Movimientos recientes para la opción "Ya lo registré". */
    val recentTransactions: StateFlow<List<TransactionEntity>> =
        transactionRepository.observeRecent(200)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val linkedTxIds: StateFlow<Set<Long>> = repository.observeLinkedTxIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var lastDeletedLoan: DeletedPersonalLoan? = null
    private var lastDeletedPayment: DeletedLoanPayment? = null

    fun clearMessage() {
        _message.value = null
    }

    fun now(): Long = nowMillis()

    fun create(
        direction: LoanDirection,
        personName: String,
        amountText: String,
        currency: String,
        startedAt: Long,
        dueAt: Long?,
        note: String,
        accountId: Long?,
        existingTxId: Long?,
    ) {
        if (personName.isBlank()) {
            _message.value = "Escribe el nombre de la persona."
            return
        }
        viewModelScope.launch {
            val principal = if (existingTxId != null) {
                val tx = transactionRepository.getById(existingTxId)
                if (tx == null) {
                    _message.value = "El movimiento no existe."
                    return@launch
                }
                converted(abs(tx.amountMinor), tx.currency, currency, tx.occurredAt)
            } else {
                AmountNormalizer.parseMinor(amountText, currency)
            }
            if (principal == null || principal <= 0L) {
                _message.value = "Escribe un monto mayor que cero."
                return@launch
            }
            runCatching {
                createPersonalLoan.execute(
                    direction = direction,
                    personName = personName,
                    principalMinor = principal,
                    currency = currency,
                    startedAt = startedAt,
                    dueAt = dueAt,
                    note = note,
                    accountId = accountId,
                    existingTxId = existingTxId,
                )
            }.onSuccess {
                _message.value = "Préstamo con $personName registrado."
            }.onFailure {
                _message.value = it.message ?: "No se pudo registrar el préstamo."
            }
        }
    }

    suspend fun recordPayment(
        loan: PersonalLoanView,
        amountText: String,
        currency: String,
        paidAt: Long,
        accountId: Long?,
        existingTxId: Long?,
        note: String,
        allowOverpayment: Boolean = false,
    ): Boolean {
        val amount = AmountNormalizer.parseMinor(amountText, currency) ?: 0L
        return runCatching {
            recordLoanPayment.execute(
                loanId = loan.id,
                amountMinor = amount,
                currency = currency,
                paidAt = paidAt,
                accountId = accountId,
                existingTxId = existingTxId,
                note = note,
                allowOverpayment = allowOverpayment,
            )
            _message.value = if (loan.isLent) {
                "Cobro registrado a ${loan.personName}."
            } else {
                "Pago registrado a ${loan.personName}."
            }
            true
        }.getOrElse {
            _message.value = it.message ?: "No se pudo registrar el movimiento."
            false
        }
    }

    fun markSettled(loan: PersonalLoanView) {
        viewModelScope.launch {
            runCatching { updateStatus.markSettled(loan.id) }
                .onSuccess {
                    _message.value = "Préstamo con ${loan.personName} marcado como saldado."
                }
                .onFailure {
                    _message.value = it.message ?: "No se pudo cerrar el préstamo."
                }
        }
    }

    fun forgive(loan: PersonalLoanView) {
        viewModelScope.launch {
            runCatching { updateStatus.forgive(loan.id) }
                .onSuccess {
                    _message.value = "Perdonaste lo que te debía ${loan.personName}."
                }
                .onFailure {
                    _message.value = it.message ?: "No se pudo perdonar el préstamo."
                }
        }
    }

    fun reopen(loan: PersonalLoanView) {
        viewModelScope.launch {
            runCatching { updateStatus.reopen(loan.id) }
                .onSuccess { _message.value = "Préstamo con ${loan.personName} reabierto." }
                .onFailure {
                    _message.value = it.message ?: "No se pudo reabrir el préstamo."
                }
        }
    }

    suspend fun deleteLoan(loan: PersonalLoanView): Boolean = runCatching {
        lastDeletedLoan = deletePersonalLoan.execute(loan.id)
        true
    }.getOrElse {
        _message.value = it.message ?: "No se pudo borrar el préstamo."
        false
    }

    suspend fun undoDeleteLoan(): Boolean = runCatching {
        lastDeletedLoan?.let { deletePersonalLoan.undo(it) }
        lastDeletedLoan = null
        true
    }.getOrElse {
        _message.value = it.message ?: "No se pudo deshacer."
        false
    }

    suspend fun deletePayment(loan: PersonalLoanView, paymentId: Long): Boolean = runCatching {
        lastDeletedPayment = deletePersonalLoan.deletePayment(loan.id, paymentId)
        true
    }.getOrElse {
        _message.value = it.message ?: "No se pudo borrar el pago."
        false
    }

    suspend fun undoDeletePayment(): Boolean = runCatching {
        lastDeletedPayment?.let { deletePersonalLoan.undoDeletePayment(it) }
        lastDeletedPayment = null
        true
    }.getOrElse {
        _message.value = it.message ?: "No se pudo deshacer."
        false
    }

    /** Equivalente de [amountMinor] con la tasa del día. */
    suspend fun previewAmount(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        at: Long,
    ): Long? = runCatching {
        converter.convertMinor(amountMinor, fromCurrency, toCurrency, at)
    }.getOrNull()

    private suspend fun converted(amountMinor: Long, from: String, to: String, at: Long): Long? =
        if (from.equals(to, ignoreCase = true)) amountMinor
        else converter.convertMinor(amountMinor, from, to, at)
}
