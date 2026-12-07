package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallmentPaymentMatcherTest {

    private val day = 86_400_000L
    private val today = 100L * day
    private val dueAt = today

    private fun source(
        id: Long,
        amount: Long,
        at: Long = today - day,
        currency: String = "USD",
    ) = InstallmentPaymentMatcher.Source(
        transactionId = id,
        accountId = 1L,
        accountName = "Cuenta",
        occurredAt = at,
        description = "Pago",
        amountMinor = -amount,
        currency = currency,
        amountInInstallmentCurrencyMinor = amount,
    )

    @Test
    fun `ordena por cercania de monto y despues por fecha`() {
        val ranked = InstallmentPaymentMatcher.rank(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            sources = listOf(
                source(1, 11_000, at = today - 2 * day),
                source(2, 10_100, at = today - 3 * day),
                source(3, 10_100, at = today - day),
            ),
        )
        assertEquals(listOf(3L, 2L, 1L), ranked.map { it.transactionId })
        assertTrue(ranked[0].matches)
        assertFalse(ranked[2].matches)
    }

    @Test
    fun `coincide con dos por ciento o una unidad`() {
        val ranked = InstallmentPaymentMatcher.rank(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            sources = listOf(
                source(1, 10_200),
                source(2, 10_201),
                source(3, 10_100),
            ),
        )
        val byId = ranked.associateBy { it.transactionId }
        assertTrue(byId.getValue(1).matches)
        assertFalse(byId.getValue(2).matches)
        assertTrue(byId.getValue(3).matches)
    }

    @Test
    fun `respeta la ventana de veinte o treinta dias`() {
        val old = source(1, 10_000, at = today - 25 * day)
        val normal = InstallmentPaymentMatcher.rank(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            sources = listOf(old),
        )
        val expanded = InstallmentPaymentMatcher.rank(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            sources = listOf(old),
            windowDays = 30,
        )
        assertTrue(normal.isEmpty())
        assertEquals(1, expanded.size)
    }

    @Test
    fun `limita a ocho candidatos y descarta montos fuera de fecha`() {
        val sources = (1L..12L).map { id -> source(id, 10_000, at = today - (id % 5) * day) } +
            source(99, 10_000, at = today + day)
        val ranked = InstallmentPaymentMatcher.rank(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            sources = sources,
        )
        assertEquals(8, ranked.size)
        assertTrue(ranked.none { it.transactionId == 99L })
    }

    @Test
    fun `find descarta deuda transferencias y movimientos ya vinculados`() = runTest {
        val accounts = mapOf(
            1L to account(1L, "CHECKING"),
            2L to account(2L, "CREDIT_CARD"),
        )
        val transactions = listOf(
            tx(1, accountId = 1, amount = -10_000, category = "MERCHANT"),
            tx(2, accountId = 2, amount = -10_000, category = "MERCHANT"),
            tx(3, accountId = 1, amount = -10_000, category = "TRANSFER"),
            tx(4, accountId = 1, amount = -10_000, category = "MERCHANT", pairId = 9L),
            tx(5, accountId = 1, amount = 10_000, category = "MERCHANT"),
            tx(6, accountId = 1, amount = -10_000, category = "LOAN"),
        )
        val found = InstallmentPaymentMatcher.find(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            transactions = transactions,
            accountsById = accounts,
            converter = FixedConverter,
            linkedTxIds = setOf(2L),
        )
        assertEquals(listOf(1L), found.map { it.transactionId })
    }

    @Test
    fun `find convierte el monto con la tasa de la fecha`() = runTest {
        val accounts = mapOf(1L to account(1L, "CHECKING"))
        val found = InstallmentPaymentMatcher.find(
            installmentAmountMinor = 10_000,
            installmentCurrency = "USD",
            dueAt = dueAt,
            todayMs = today,
            transactions = listOf(
                tx(1, accountId = 1, amount = -1_000_000, category = "MERCHANT", currency = "VES"),
            ),
            accountsById = accounts,
            converter = FixedConverter,
        )
        assertEquals(1, found.size)
        assertEquals(10_000L, found.single().amountInInstallmentCurrencyMinor)
    }

    private fun account(id: Long, kind: String) = AccountEntity(
        id = id,
        institution = "BANCARIBE",
        name = "Cuenta " + id,
        currency = "USD",
        kind = kind,
    )

    private fun tx(
        id: Long,
        accountId: Long,
        amount: Long,
        category: String,
        pairId: Long? = null,
        currency: String = "USD",
    ) = TransactionEntity(
        id = id,
        accountId = accountId,
        occurredAt = today - day,
        amountMinor = amount,
        currency = currency,
        description = "Movimiento " + id,
        category = category,
        status = "CONFIRMED",
        source = "MANUAL",
        transferPairId = pairId,
    )

    private object FixedConverter : CurrencyConverter {
        override suspend fun usdMinor(
            amountMinor: Long,
            currencyCode: String,
            epochMs: Long,
        ): Long? = amountMinor

        override suspend fun convertMinor(
            amountMinor: Long,
            fromCurrency: String,
            toCurrency: String,
            epochMs: Long,
        ): Long? = when {
            fromCurrency == toCurrency -> amountMinor
            fromCurrency == "VES" && toCurrency == "USD" -> amountMinor / 100
            else -> null
        }
    }
}
