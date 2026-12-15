package dev.tubolsillo.app.domain.repo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecordDraftTest {

    @Test
    fun `el borrador se serializa y se recupera igual`() {
        val draft = RecordDraft(
            isTransfer = true,
            income = false,
            accountId = 3,
            toAccountId = 7,
            amountText = "125,50",
            amountInText = "4.520,00",
            description = "Pago de servicio",
            categoryId = 2,
            occurredAt = 1_700_000_000_000L,
        )
        assertEquals(draft, decodeRecordDraft(encodeRecordDraft(draft)))
    }

    @Test
    fun `un borrador invalido o vacio no rompe la lectura`() {
        assertNull(decodeRecordDraft(null))
        assertNull(decodeRecordDraft(""))
        assertNull(decodeRecordDraft("{no-json"))
    }

    @Test
    fun `el tipo del borrador separa gasto, ingreso y transferencia`() {
        assertEquals("expense", RecordDraft.kindOf(isTransfer = false, income = false))
        assertEquals("income", RecordDraft.kindOf(isTransfer = false, income = true))
        assertEquals("transfer", RecordDraft.kindOf(isTransfer = true, income = false))
    }

    @Test
    fun `las categorias recientes se guardan como csv de ids`() {
        assertEquals(listOf(4L, 2L, 9L), parseRecentCategoryIds("4,2,9"))
        assertEquals(listOf(4L, 2L), parseRecentCategoryIds("4, x, 2, -1, 4"))
        assertEquals("4,2", encodeRecentCategoryIds(listOf(4L, 2L)))
    }

    @Test
    fun `la categoria nueva pasa al frente y se limita a seis`() {
        val current = listOf(1L, 2L, 3L, 4L, 5L, 6L)
        assertEquals(listOf(3L, 1L, 2L, 4L, 5L, 6L), mergeRecentCategoryIds(current, 3L))
        assertEquals(listOf(9L, 1L, 2L, 3L, 4L, 5L), mergeRecentCategoryIds(current, 9L))
        assertEquals(6, mergeRecentCategoryIds(current, 9L).size)
    }
}
