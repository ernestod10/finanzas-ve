package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.receipts.BnplProvider
import dev.tubolsillo.app.domain.receipts.PendingInstallment
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlinx.coroutines.flow.first

/**
 * Importa una deuda BNPL leída de una captura de Cashea o Ubii con el mismo
 * devengo que [CreateCasheaPurchase]: un único gasto por el total en la línea
 * BNPL, la parte ya pagada como transferencia que reduce la deuda y las cuotas
 * pendientes como desglose (nunca un segundo gasto).
 */
class ImportBnplDebt(
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val installmentDao: InstallmentDao,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
) {

    data class Result(
        val purchaseTransactionId: Long,
        val accountId: Long,
        val installmentIds: List<Long>,
        val paidTransactionId: Long? = null,
    )

    suspend fun execute(
        provider: BnplProvider,
        merchant: String,
        totalMinor: Long,
        currencyCode: String,
        occurredAt: Long,
        pendingInstallments: List<PendingInstallment>,
        userCategoryId: Long? = null,
    ): Result {
        require(totalMinor > 0L) { "El total debe ser mayor que cero." }
        val institution = when (provider) {
            BnplProvider.CASHEA -> Institution.CASHEA
            BnplProvider.UBII -> Institution.UBII
        }
        val account = bnplAccount(institution)
        val total = convert(totalMinor, currencyCode, account.currency, occurredAt)
        val pending = pendingInstallments.map {
            convert(it.amountMinor, currencyCode, account.currency, occurredAt) to it.dueAtMillis
        }
        val pendingTotal = pending.sumOf { it.first }.coerceAtMost(total)
        val paidPortion = (total - pendingTotal).coerceAtLeast(0L)

        return inRoomTransaction {
            val purchaseId = insertTransaction(
                accountId = account.id,
                occurredAt = occurredAt,
                amountMinor = -total,
                currencyCode = account.currency,
                description = merchant.ifBlank { "Compra en " + institution.displayName },
                category = TransactionCategory.MERCHANT,
                userCategoryId = userCategoryId,
            )
            accountRepository.applyTransactionDelta(account.id, -total, account.currency)

            val paidId = if (paidPortion > 0L) {
                insertTransaction(
                    accountId = account.id,
                    occurredAt = occurredAt,
                    amountMinor = paidPortion,
                    currencyCode = account.currency,
                    description = "Parte pagada · " + merchant.ifBlank { institution.displayName },
                    category = TransactionCategory.TRANSFER,
                    rawDescription = PAID_MARKER_PREFIX + purchaseId,
                ).also { txId ->
                    accountRepository.applyTransactionDelta(account.id, paidPortion, account.currency)
                    txId
                }
            } else {
                null
            }

            val installmentIds = pending.map { (amount, dueAt) ->
                installmentDao.insert(
                    InstallmentEntity(
                        accountId = account.id,
                        dueAt = dueAt,
                        amountMinor = amount,
                        currency = account.currency,
                        status = InstallmentStatus.PENDING.key,
                        txId = purchaseId,
                    )
                )
            }

            Result(
                purchaseTransactionId = purchaseId,
                accountId = account.id,
                installmentIds = installmentIds,
                paidTransactionId = paidId,
            )
        }
    }

    /**
     * Deshace una importación: borra las cuotas, la compra y su parte pagada y
     * revierte los saldos. Solo toca los ids que devolvió [execute]; no toca
     * capturas externas.
     */
    suspend fun undo(result: Result): Boolean = inRoomTransaction {
        val purchase = transactionDao.getById(result.purchaseTransactionId) ?: return@inRoomTransaction false

        result.installmentIds.forEach { installmentDao.deleteById(it) }

        result.paidTransactionId?.let { paidId ->
            transactionDao.getById(paidId)?.let { paid ->
                if (paid.source == SourceType.MANUAL.key) {
                    accountRepository.applyTransactionDelta(paid.accountId, -paid.amountMinor, paid.currency)
                }
                transactionDao.deleteById(paid.id)
            }
        }

        if (purchase.source == SourceType.MANUAL.key) {
            accountRepository.applyTransactionDelta(purchase.accountId, -purchase.amountMinor, purchase.currency)
        }
        transactionDao.deleteById(purchase.id)
        true
    }

    private suspend fun insertTransaction(
        accountId: Long,
        occurredAt: Long,
        amountMinor: Long,
        currencyCode: String,
        description: String,
        category: TransactionCategory,
        userCategoryId: Long? = null,
        rawDescription: String = description,
    ): Long = transactionDao.insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currencyCode,
            description = description,
            rawDescription = rawDescription,
            category = category.key,
            status = TxStatus.CONFIRMED.key,
            source = SourceType.MANUAL.key,
            usdEquivalentMinor = converter.usdMinor(amountMinor, currencyCode, occurredAt),
            categoryId = userCategoryId,
        )
    )

    private suspend fun bnplAccount(institution: Institution): AccountEntity {
        accountRepository.observeActive().first()
            .firstOrNull { it.institution == institution.key && it.kind == AccountKind.BNPL.key }
            ?.let { return it }
        val id = accountRepository.create(
            institution = institution,
            name = institution.displayName,
            kind = AccountKind.BNPL,
            currencyCode = "USD",
            initialBalanceMinor = null,
            creditLimitMinor = null,
        )
        return requireNotNull(accountRepository.getById(id)) {
            "No se pudo crear la línea de " + institution.displayName + "."
        }
    }

    private suspend fun convert(amountMinor: Long, from: String, to: String, at: Long): Long {
        if (amountMinor == 0L || from.equals(to, ignoreCase = true)) return amountMinor
        return requireNotNull(converter.convertMinor(amountMinor, from, to, at)) {
            "No hay tasa para convertir $from a $to."
        }
    }

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }

    companion object {
        /** Marca la pata de la parte ya pagada de una deuda importada. */
        const val PAID_MARKER_PREFIX = "bnpl-importe:"
    }
}
