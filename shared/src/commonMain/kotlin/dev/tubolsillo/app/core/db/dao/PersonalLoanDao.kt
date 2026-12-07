package dev.tubolsillo.app.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonalLoanDao {

    @Query("SELECT * FROM personal_loans WHERE archived = 0 ORDER BY startedAt DESC")
    fun observeLoans(): Flow<List<PersonalLoanEntity>>

    @Query("SELECT * FROM personal_loans WHERE id = :id")
    fun observeLoan(id: Long): Flow<PersonalLoanEntity?>

    @Query("SELECT * FROM personal_loan_payments ORDER BY paidAt")
    fun observePayments(): Flow<List<PersonalLoanPaymentEntity>>

    @Query("SELECT * FROM personal_loan_payments WHERE loanId = :loanId ORDER BY paidAt")
    fun observePaymentsByLoan(loanId: Long): Flow<List<PersonalLoanPaymentEntity>>

    @Query("SELECT * FROM personal_loans WHERE id = :id")
    suspend fun getLoan(id: Long): PersonalLoanEntity?

    @Query("SELECT * FROM personal_loans WHERE txId = :txId LIMIT 1")
    suspend fun getLoanByTxId(txId: Long): PersonalLoanEntity?

    @Query("SELECT * FROM personal_loan_payments WHERE id = :id")
    suspend fun getPayment(id: Long): PersonalLoanPaymentEntity?

    @Query("SELECT * FROM personal_loan_payments WHERE txId = :txId LIMIT 1")
    suspend fun getPaymentByTxId(txId: Long): PersonalLoanPaymentEntity?

    @Query("SELECT * FROM personal_loan_payments WHERE loanId = :loanId")
    suspend fun getPayments(loanId: Long): List<PersonalLoanPaymentEntity>

    @Query("SELECT DISTINCT personName FROM personal_loans ORDER BY personName")
    fun observePersonNames(): Flow<List<String>>

    @Insert
    suspend fun insertLoan(loan: PersonalLoanEntity): Long

    @Insert
    suspend fun insertPayment(payment: PersonalLoanPaymentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLoans(loans: List<PersonalLoanEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayments(payments: List<PersonalLoanPaymentEntity>)

    @Query("UPDATE personal_loans SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE personal_loans SET txId = :txId, linkedPrevCategory = :previous WHERE id = :id")
    suspend fun updateMovement(id: Long, txId: Long?, previous: String?)

    @Query("UPDATE personal_loan_payments SET txId = :txId, linkedPrevCategory = :previous WHERE id = :id")
    suspend fun updatePaymentMovement(id: Long, txId: Long?, previous: String?)

    @Query("UPDATE personal_loans SET archived = 1 WHERE id = :id")
    suspend fun archiveLoan(id: Long)

    @Query("UPDATE personal_loans SET archived = 0 WHERE id = :id")
    suspend fun restoreLoan(id: Long)

    @Query("DELETE FROM personal_loan_payments WHERE id = :id")
    suspend fun deletePayment(id: Long)

    @Query("DELETE FROM personal_loans WHERE id = :id")
    suspend fun deleteLoan(id: Long)

    @Query("SELECT * FROM personal_loans")
    suspend fun getAllForExport(): List<PersonalLoanEntity>

    @Query("SELECT * FROM personal_loan_payments")
    suspend fun getAllPaymentsForExport(): List<PersonalLoanPaymentEntity>
}
