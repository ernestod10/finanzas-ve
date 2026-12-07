package dev.tubolsillo.app.core.db.entity

import kotlinx.serialization.Serializable

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Cuota BNPL (Cashea: pagos quincenales). Desglose de la deuda de la línea. */
@Entity(
    tableName = "installments",
    indices = [Index("accountId")],
)
@Serializable
data class InstallmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val dueAt: Long,
    val amountMinor: Long,
    val currency: String,
    val status: String,
    val txId: Long? = null,
    /** Pata en la línea BNPL del pago que marcó la cuota; null si es solo estado. */
    val paymentTxId: Long? = null,
    /** LINKED, REGISTERED o MARKED. Null en cuotas pagadas antes de este campo. */
    val paymentKind: String? = null,
    /** Categoría del movimiento bancario antes de vincularlo; permite revertir. */
    val linkedPrevCategory: String? = null,
)
