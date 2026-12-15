package dev.tubolsillo.app.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface InstallmentDao {

    @Query("SELECT * FROM installments WHERE accountId = :accountId ORDER BY dueAt")
    fun observeByAccount(accountId: Long): Flow<List<InstallmentEntity>>

    @Query("SELECT * FROM installments WHERE status = 'PENDING' ORDER BY dueAt")
    fun observePending(): Flow<List<InstallmentEntity>>

    @Query("SELECT * FROM installments ORDER BY dueAt")
    fun observeAll(): Flow<List<InstallmentEntity>>

    @Query("SELECT * FROM installments WHERE id = :id")
    suspend fun getById(id: Long): InstallmentEntity?

    @Query("SELECT * FROM installments WHERE txId = :txId ORDER BY dueAt")
    suspend fun getByTxId(txId: Long): List<InstallmentEntity>

    @Insert
    suspend fun insert(installment: InstallmentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(installments: List<InstallmentEntity>)

    @Query("SELECT * FROM installments WHERE paymentTxId = :txId")
    suspend fun getByPaymentTxId(txId: Long): List<InstallmentEntity>

    @Query("UPDATE installments SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query(
        "UPDATE installments SET status = :status, paymentTxId = :paymentTxId, " +
            "paymentKind = :paymentKind, linkedPrevCategory = :linkedPrevCategory WHERE id = :id"
    )
    suspend fun updatePayment(
        id: Long,
        status: String,
        paymentTxId: Long?,
        paymentKind: String?,
        linkedPrevCategory: String?,
    )

    @Query(
        "UPDATE installments SET status = 'PENDING', paymentTxId = NULL, " +
            "paymentKind = NULL, linkedPrevCategory = NULL WHERE id = :id"
    )
    suspend fun clearPayment(id: Long)

    @Query("UPDATE installments SET status = 'PAID' WHERE id = :id")
    suspend fun markPaid(id: Long)

    @Query("UPDATE installments SET amountMinor = :amountMinor WHERE id = :id")
    suspend fun updateAmount(id: Long, amountMinor: Long)

    @Query("UPDATE installments SET amountMinor = :amountMinor, dueAt = :dueAt WHERE id = :id")
    suspend fun updateAmountAndDue(id: Long, amountMinor: Long, dueAt: Long)

    @Query("DELETE FROM installments WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM installments")
    suspend fun getAllForExport(): List<InstallmentEntity>
}
