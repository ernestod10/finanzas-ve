package dev.tubolsillo.app.data.parse.rules

import dev.tubolsillo.app.domain.model.TransactionCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CasheaParserTest {

    private val parser = CasheaParser()

    @Test
    fun `una compra en bolivares se registra en VES`() {
        val tx = parser.parse("Cashea: Tu compra en FARMACIA X fue aprobada por Bs. 100,00", 1_000L)
        assertEquals(-10_000L, tx?.amountMinor)
        assertEquals("VES", tx?.currency)
        assertEquals("FARMACIA X", tx?.merchant)
        assertEquals(TransactionCategory.MERCHANT, tx?.category)
    }

    @Test
    fun `una compra en dolares se registra en USD`() {
        val tx = parser.parse("Cashea: Tu compra en TIENDA Y fue aprobada por \$25,50", 1_000L)
        assertEquals(-2_550L, tx?.amountMinor)
        assertEquals("USD", tx?.currency)
    }

    @Test
    fun `el recordatorio de cuota no crea movimiento`() {
        assertNull(parser.parse("Cashea: recuerda pagar la cuota de Bs. 50,00 antes del 15", 1_000L))
        assertNull(parser.parse("Cashea: tu cuota vence en 2 días", 1_000L))
        assertNull(parser.parse("Cashea: no olvides tu cuota pendiente", 1_000L))
    }

    @Test
    fun `un pago recibido entra a la linea y no es gasto`() {
        val tx = parser.parse("Cashea: pago recibido de Bs. 50,00", 1_000L)
        assertEquals(5_000L, tx?.amountMinor)
        assertEquals("VES", tx?.currency)
        assertEquals(TransactionCategory.TRANSFER, tx?.category)
    }

    @Test
    fun `un abono o pagaste tu cuota tambien es pago`() {
        val abono = parser.parse("Cashea: abono de \$10,00", 1_000L)
        assertEquals(1_000L, abono?.amountMinor)
        assertEquals(TransactionCategory.TRANSFER, abono?.category)

        val pago = parser.parse("Cashea: pagaste tu cuota de \$5,50", 1_000L)
        assertEquals(550L, pago?.amountMinor)
        assertEquals(TransactionCategory.TRANSFER, pago?.category)
    }

    @Test
    fun `un pago con aviso de vencimiento se evalua como pago`() {
        val tx = parser.parse(
            "Cashea: pago recibido de Bs. 50,00. Tu próxima cuota vence el 15",
            1_000L,
        )
        assertEquals(5_000L, tx?.amountMinor)
        assertEquals(TransactionCategory.TRANSFER, tx?.category)
    }

    @Test
    fun `un texto que no menciona Cashea no se parsea`() {
        assertNull(parser.parse("Compra por Bs. 10,00 en PANADERIA", 1_000L))
    }
}
