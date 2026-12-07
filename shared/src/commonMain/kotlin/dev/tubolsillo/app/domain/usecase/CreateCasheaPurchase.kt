package dev.tubolsillo.app.domain.usecase

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import kotlinx.coroutines.flow.first

/**
 * Compra en Cashea con devengo: el gasto cuenta UNA vez por el total en la
 * línea BNPL y la inicial es un pago (transferencia o reducción directa de la
 * deuda). El resto se reparte en cuotas quincenales que son el desglose de esa
 * deuda, nunca un segundo gasto.
 */
class CreateCasheaPurchase(
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val transferPairDao: TransferPairDao,
    private val installmentDao: InstallmentDao,
    private val database: TubolsilloDatabase,
    private val converter: CurrencyConverter,
) {

    data class Request(
        /** Monto total en [inputCurrency] (la moneda en la que escribió el usuario). */
        val totalMinor: Long,
        /** Inicial en [inputCurrency]; 0 si no hubo. */
        val initialMinor: Long = 0L,
        val installmentsCount: Int,
        val occurredAt: Long,
        val description: String,
        val category: TransactionCategory = TransactionCategory.MERCHANT,
        val userCategoryId: Long? = null,
        /** Moneda de los montos recibidos: USD para Cashea, VES si el usuario escribió en bolívares. */
        val inputCurrency: String,
        /** Cuenta líquida desde la que se pagó la inicial; null = ya pagada. */
        val initialPaymentAccountId: Long? = null,
        /** Línea BNPL a usar; null = buscar/crear la de Cashea. */
        val casheaAccountId: Long? = null,
    )

    data class Result(
        val purchaseTransactionId: Long,
        val casheaAccountId: Long,
        val installmentIds: List<Long>,
        val initialTransactionId: Long? = null,
    )

    suspend fun execute(request: Request): Result {
        require(request.totalMinor > 0L) { "El total debe ser mayor que cero." }
        require(request.initialMinor >= 0L) { "La inicial no puede ser negativa." }
        require(request.initialMinor < request.totalMinor) { "La inicial debe ser menor que el total." }
        require(request.installmentsCount in INSTALLMENT_OPTIONS) { "Elige 3, 6, 9 o 12 cuotas." }

        val merchant = request.description.ifBlank { "Compra en Cashea" }
        val account = casheaAccount(request.casheaAccountId)
        val total = convert(request.totalMinor, request.inputCurrency, account.currency, request.occurredAt)
        val initial = convert(request.initialMinor, request.inputCurrency, account.currency, request.occurredAt)

        return inRoomTransaction {
            val purchaseTxId = insertTransaction(
                accountId = account.id,
                occurredAt = request.occurredAt,
                amountMinor = -total,
                currencyCode = account.currency,
                description = merchant,
                category = request.category,
                userCategoryId = request.userCategoryId,
            )
            accountRepository.applyTransactionDelta(account.id, -total, account.currency)

            val initialTxId = if (initial > 0L) {
                payInitial(account.id, account.currency, initial, request, merchant, purchaseTxId)
            } else {
                null
            }

            val financed = total - initial
            val per = financed / request.installmentsCount
            val remainder = financed - per * request.installmentsCount
            val ids = (0 until request.installmentsCount).map { index ->
                installmentDao.insert(
                    InstallmentEntity(
                        accountId = account.id,
                        dueAt = request.occurredAt + (index + 1) * 15L * DAY_MS,
                        // La última absorbe el redondeo para que sumen exacto.
                        amountMinor = per + if (index == request.installmentsCount - 1) remainder else 0L,
                        currency = account.currency,
                        status = InstallmentStatus.PENDING.key,
                        txId = purchaseTxId,
                    )
                )
            }

            Result(
                purchaseTransactionId = purchaseTxId,
                casheaAccountId = account.id,
                installmentIds = ids,
                initialTransactionId = initialTxId,
            )
        }
    }

    private suspend fun payInitial(
        casheaAccountId: Long,
        casheaCurrency: String,
        initialInCashea: Long,
        request: Request,
        merchant: String,
        purchaseTxId: Long,
    ): Long {
        val marker = INITIAL_MARKER_PREFIX + purchaseTxId
        val sourceId = request.initialPaymentAccountId
            ?: return insertTransaction(
                accountId = casheaAccountId,
                occurredAt = request.occurredAt,
                amountMinor = initialInCashea,
                currencyCode = casheaCurrency,
                description = "Inicial · " + merchant,
                category = TransactionCategory.TRANSFER,
                rawDescription = marker,
            ).also { txId ->
                // Ya se pagó: la deuda de la línea baja sin sacar dinero de una cuenta.
                accountRepository.applyTransactionDelta(casheaAccountId, initialInCashea, casheaCurrency)
                txId
            }

        val source = requireNotNull(accountRepository.getById(sourceId)) { "La cuenta de pago no existe." }
        require(!AccountKind.fromKey(source.kind).isDebt) {
            "La inicial debe pagarse desde una cuenta líquida."
        }
        val amountInSource = convert(initialInCashea, casheaCurrency, source.currency, request.occurredAt)
        val outTxId = insertTransaction(
            accountId = source.id,
            occurredAt = request.occurredAt,
            amountMinor = -amountInSource,
            currencyCode = source.currency,
            description = "Inicial · " + merchant,
            category = TransactionCategory.TRANSFER,
            rawDescription = marker,
        )
        val inTxId = insertTransaction(
            accountId = casheaAccountId,
            occurredAt = request.occurredAt,
            amountMinor = initialInCashea,
            currencyCode = casheaCurrency,
            description = "Inicial · " + merchant,
            category = TransactionCategory.TRANSFER,
            rawDescription = marker,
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
        accountRepository.applyTransactionDelta(source.id, -amountInSource, source.currency)
        accountRepository.applyTransactionDelta(casheaAccountId, initialInCashea, casheaCurrency)
        return inTxId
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
            status = dev.tubolsillo.app.domain.model.TxStatus.CONFIRMED.key,
            source = SourceType.MANUAL.key,
            usdEquivalentMinor = converter.usdMinor(amountMinor, currencyCode, occurredAt),
            categoryId = userCategoryId,
        )
    )

    private suspend fun casheaAccount(preferredId: Long?): dev.tubolsillo.app.core.db.entity.AccountEntity {
        if (preferredId != null) {
            accountRepository.getById(preferredId)?.let { return it }
        }
        accountRepository.observeActive().first()
            .firstOrNull {
                it.institution == Institution.CASHEA.key && it.kind == AccountKind.BNPL.key
            }
            ?.let { return it }
        val id = accountRepository.create(
            institution = Institution.CASHEA,
            name = "Cashea",
            kind = AccountKind.BNPL,
            currencyCode = "USD",
            initialBalanceMinor = null,
            creditLimitMinor = null,
        )
        return requireNotNull(accountRepository.getById(id)) { "No se pudo crear la línea de Cashea." }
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
        val INSTALLMENT_OPTIONS = setOf(3, 6, 9, 12)
        const val DAY_MS = 86_400_000L
        /** Marca las patas de la inicial sin agregar columnas al esquema. */
        const val INITIAL_MARKER_PREFIX = "cashea-inicial:"
    }
}
