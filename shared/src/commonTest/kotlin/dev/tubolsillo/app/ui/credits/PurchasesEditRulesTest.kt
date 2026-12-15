package dev.tubolsillo.app.ui.credits

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PurchasesEditRulesTest {

    @Test
    fun `compra con cuotas bloquea editar el monto`() {
        val reason = movementAmountEditBlockedReason(
            savingsMessage = null,
            loanMessage = null,
            hasInstallments = true,
            isTransferLeg = false,
        )
        assertEquals("Es la compra: edita sus cuotas en Compras.", reason)
    }

    @Test
    fun `pata de pago o transferencia bloquea editar el monto`() {
        val reason = movementAmountEditBlockedReason(
            savingsMessage = null,
            loanMessage = null,
            hasInstallments = false,
            isTransferLeg = true,
        )
        assertEquals("Es parte de un pago o transferencia; edita el monto desde la cuota.", reason)
    }

    @Test
    fun `ahorro y prestamo tienen prioridad sobre los demas bloqueos`() {
        assertEquals(
            "Es un aporte",
            movementAmountEditBlockedReason(
                savingsMessage = "Es un aporte",
                loanMessage = "Prestamo",
                hasInstallments = true,
                isTransferLeg = true,
            ),
        )
        assertEquals(
            "Prestamo",
            movementAmountEditBlockedReason(
                savingsMessage = null,
                loanMessage = "Prestamo",
                hasInstallments = false,
                isTransferLeg = true,
            ),
        )
        assertNull(
            movementAmountEditBlockedReason(
                savingsMessage = null,
                loanMessage = null,
                hasInstallments = false,
                isTransferLeg = false,
            )
        )
    }
}
