package dev.tubolsillo.app.core.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Cobro o pago de un préstamo personal. [amountMinor] ya está en la moneda del
 * préstamo (se convierte con la tasa del día al registrarlo).
 *
 * Sin FK declarada (el esquema KMP no las usa): el borrado del préstamo elimina
 * sus pagos desde [dev.tubolsillo.app.domain.usecase.DeletePersonalLoan].
 */
@Entity(
    tableName = "personal_loan_payments",
    indices = [Index("loanId")],
)
@Serializable
data class PersonalLoanPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val loanId: Long,
    val amountMinor: Long,
    val currency: String,
    val paidAt: Long,
    /** Movimiento con el que se cobró o pagó, si se registró. */
    val txId: Long? = null,
    val note: String? = null,
    /** Categoría previa del movimiento vinculado; permite revertir. */
    val linkedPrevCategory: String? = null,
)
