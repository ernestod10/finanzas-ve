package dev.tubolsillo.app.ui.dashboard

import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RepeatExpenseTest {

    private fun tx(
        source: String = SourceType.MANUAL.key,
        amountMinor: Long = -1_500L,
        category: String = TransactionCategory.MERCHANT.key,
        transferPairId: Long? = null,
    ) = TransactionEntity(
        id = 1,
        accountId = 1,
        occurredAt = 1_000L,
        amountMinor = amountMinor,
        currency = "USD",
        description = "Café",
        category = category,
        status = TxStatus.CONFIRMED.key,
        source = source,
        transferPairId = transferPairId,
    )

    @Test
    fun `un gasto manual comun se puede repetir`() {
        assertTrue(isRepeatableManualExpense(tx()))
    }

    @Test
    fun `no se repiten ingresos, transferencias, prestamos ni capturas`() {
        assertFalse(isRepeatableManualExpense(tx(amountMinor = 1_500L)))
        assertFalse(
            isRepeatableManualExpense(
                tx(category = TransactionCategory.TRANSFER.key, transferPairId = 9L),
            )
        )
        assertFalse(isRepeatableManualExpense(tx(category = TransactionCategory.LOAN.key)))
        assertFalse(isRepeatableManualExpense(tx(source = SourceType.PORTAL.key)))
    }
}
