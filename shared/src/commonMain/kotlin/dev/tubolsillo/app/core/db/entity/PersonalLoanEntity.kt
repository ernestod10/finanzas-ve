package dev.tubolsillo.app.core.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Préstamo personal cargado a mano: lo que presté (LENT) o lo que me prestaron
 * (BORROWED). Los montos van siempre positivos en la moneda del préstamo.
 */
@Entity(
    tableName = "personal_loans",
    indices = [Index("personName")],
)
@Serializable
data class PersonalLoanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** LENT: presté (me deben). BORROWED: me prestaron (debo). */
    val direction: String,
    val personName: String,
    val principalMinor: Long,
    val currency: String,
    val startedAt: Long,
    val dueAt: Long? = null,
    val note: String? = null,
    /** OPEN | SETTLED | FORGIVEN. */
    val status: String,
    val createdAt: Long,
    val archived: Boolean = false,
    /** Movimiento con el que salió o entró el dinero, si se registró. */
    val txId: Long? = null,
    /** Categoría previa del movimiento vinculado; permite revertir. */
    val linkedPrevCategory: String? = null,
)
