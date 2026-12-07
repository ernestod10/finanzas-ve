package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.repo.AccountRepository

/**
 * Transferencia entre dos cuentas propias: salida en la cuenta de origen y
 * entrada en la de destino, enlazadas por [TransferPairEntity] y creadas en
 * una sola transacción de base de datos.
 *
 * Las dos patas son MANUAL y TRANSFER: mueven saldos pero no cuentan como
 * ingreso ni gasto. Si las monedas difieren, el monto de entrada se convierte
 * con la tasa del día cuando no viene explícito.
 */
class CreateTransfer(
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val transferPairDao: TransferPairDao,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
) {

    data class Request(
        val fromAccountId: Long,
        val toAccountId: Long,
        /** Monto de salida en la moneda de la cuenta de origen. */
        val amountOutMinor: Long,
        /** Monto de entrada en la moneda de destino; null = convertir a la tasa del día. */
        val amountInMinor: Long? = null,
        val occurredAt: Long,
        val description: String? = null,
    )

    data class Result(
        val outTransactionId: Long,
        val inTransactionId: Long,
        val pairId: Long,
    )

    suspend fun execute(request: Request): Result {
        require(request.fromAccountId != request.toAccountId) {
            "La cuenta de destino debe ser distinta de la de origen."
        }
        require(request.amountOutMinor > 0L) { "El monto de salida debe ser mayor que cero." }

        val from = requireNotNull(accountRepository.getById(request.fromAccountId)) {
            "La cuenta de origen no existe."
        }
        val to = requireNotNull(accountRepository.getById(request.toAccountId)) {
            "La cuenta de destino no existe."
        }
        val amountOut = request.amountOutMinor
        val amountIn = if (from.currency.equals(to.currency, ignoreCase = true)) {
            amountOut
        } else {
            request.amountInMinor?.takeIf { it > 0L }
                ?: requireNotNull(
                    converter.convertMinor(amountOut, from.currency, to.currency, request.occurredAt)
                ) { "No hay tasa para convertir ${from.currency} a ${to.currency}." }
        }
        require(amountIn > 0L) { "El monto de entrada debe ser mayor que cero." }

        val custom = request.description?.trim()?.takeIf { it.isNotBlank() }
        val outDescription = custom ?: ("Transferencia a " + to.name)
        val inDescription = custom ?: ("Transferencia desde " + from.name)

        return inRoomTransaction {
            val outTxId = insertTransaction(
                accountId = from.id,
                occurredAt = request.occurredAt,
                amountMinor = -amountOut,
                currencyCode = from.currency,
                description = outDescription,
            )
            val inTxId = insertTransaction(
                accountId = to.id,
                occurredAt = request.occurredAt,
                amountMinor = amountIn,
                currencyCode = to.currency,
                description = inDescription,
            )
            val pairId = transferPairDao.insert(
                TransferPairEntity(
                    outTransactionId = outTxId,
                    inTransactionId = inTxId,
                    matchConfidence = 1.0,
                    isConfirmed = true,
                )
            )
            transactionDao.setTransferPair(outTxId, pairId)
            transactionDao.setTransferPair(inTxId, pairId)
            accountRepository.applyTransactionDelta(from.id, -amountOut, from.currency)
            accountRepository.applyTransactionDelta(to.id, amountIn, to.currency)
            Result(outTransactionId = outTxId, inTransactionId = inTxId, pairId = pairId)
        }
    }

    private suspend fun insertTransaction(
        accountId: Long,
        occurredAt: Long,
        amountMinor: Long,
        currencyCode: String,
        description: String,
    ): Long = transactionDao.insert(
        TransactionEntity(
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currencyCode,
            description = description,
            rawDescription = description,
            category = TransactionCategory.TRANSFER.key,
            status = TxStatus.CONFIRMED.key,
            source = SourceType.MANUAL.key,
            usdEquivalentMinor = converter.usdMinor(amountMinor, currencyCode, occurredAt),
        )
    )

    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }
}
