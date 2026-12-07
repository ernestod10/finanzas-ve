package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import kotlin.math.abs

/** Dirección del préstamo personal. */
enum class LoanDirection(val key: String, val displayName: String) {
    LENT("LENT", "Presté"),
    BORROWED("BORROWED", "Me prestaron");

    companion object {
        fun fromKey(key: String?): LoanDirection =
            entries.firstOrNull { it.key == key } ?: LENT
    }
}

/** Estado del préstamo. */
enum class LoanStatus(val key: String, val displayName: String) {
    OPEN("OPEN", "Abierto"),
    SETTLED("SETTLED", "Saldado"),
    FORGIVEN("FORGIVEN", "Perdonado");

    companion object {
        fun fromKey(key: String?): LoanStatus =
            entries.firstOrNull { it.key == key } ?: OPEN
    }
}

/** Un cobro o pago concreto del historial. */
data class LoanPaymentView(
    val id: Long,
    val loanId: Long,
    val amountMinor: Long,
    val currency: String,
    val paidAt: Long,
    val note: String? = null,
)

/** Un préstamo con su saldo y su historial ya calculados. */
@androidx.compose.runtime.Immutable
data class PersonalLoanView(
    val id: Long,
    val direction: LoanDirection,
    val personName: String,
    val principalMinor: Long,
    val currency: String,
    val startedAt: Long,
    val dueAt: Long? = null,
    val note: String? = null,
    val status: LoanStatus = LoanStatus.OPEN,
    val paidMinor: Long = 0,
    val payments: List<LoanPaymentView> = emptyList(),
) {
    /** Saldo pendiente, nunca negativo. Un préstamo cerrado ya no se debe. */
    val remainingMinor: Long
        get() = if (status == LoanStatus.OPEN) {
            (principalMinor - paidMinor).coerceAtLeast(0L)
        } else {
            0L
        }

    val progress: Float
        get() = if (principalMinor <= 0L) 0f
        else (paidMinor.toFloat() / principalMinor).coerceIn(0f, 1f)

    val isOpen: Boolean get() = status == LoanStatus.OPEN

    val isLent: Boolean get() = direction == LoanDirection.LENT
}

/** Arma los préstamos con sus pagos. */
object LoansBuilder {
    fun build(
        loans: List<PersonalLoanEntity>,
        payments: List<PersonalLoanPaymentEntity>,
    ): List<PersonalLoanView> {
        val byLoan = payments.groupBy { it.loanId }
        return loans
            .filter { !it.archived }
            .map { loan ->
                val rows = byLoan[loan.id].orEmpty()
                val paid = rows.sumOf { abs(it.amountMinor) }
                PersonalLoanView(
                    id = loan.id,
                    direction = LoanDirection.fromKey(loan.direction),
                    personName = loan.personName,
                    principalMinor = abs(loan.principalMinor),
                    currency = loan.currency,
                    startedAt = loan.startedAt,
                    dueAt = loan.dueAt,
                    note = loan.note,
                    status = LoanStatus.fromKey(loan.status),
                    paidMinor = paid,
                    payments = rows.sortedBy { it.paidAt }.map { payment ->
                        LoanPaymentView(
                            id = payment.id,
                            loanId = payment.loanId,
                            amountMinor = abs(payment.amountMinor),
                            currency = payment.currency,
                            paidAt = payment.paidAt,
                            note = payment.note,
                        )
                    },
                )
            }
            .sortedWith(compareBy({ it.status != LoanStatus.OPEN }, { -it.startedAt }))
    }
}
