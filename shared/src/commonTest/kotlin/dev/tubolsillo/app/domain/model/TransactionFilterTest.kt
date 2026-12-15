package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransactionFilterTest {

    private fun item(
        id: Long = 1,
        accountId: Long = 1,
        amountMinor: Long = -25_00,
        currency: String = "USD",
        description: String = "Café",
        rawDescription: String? = null,
        category: String = "MERCHANT",
        categoryId: Long? = null,
        occurredAt: Long = BASE,
        transferPairId: Long? = null,
        usdEquivalentMinor: Long? = null,
        tags: List<TagEntity> = emptyList(),
    ) = TransactionWithTags(
        transaction = TransactionEntity(
            id = id,
            accountId = accountId,
            occurredAt = occurredAt,
            amountMinor = amountMinor,
            currency = currency,
            description = description,
            rawDescription = rawDescription,
            category = category,
            status = "CONFIRMED",
            source = "MANUAL",
            transferPairId = transferPairId,
            categoryId = categoryId,
            usdEquivalentMinor = usdEquivalentMinor,
        ),
        tags = tags,
    )

    private val categoryNames = mapOf(10L to "Comida", 20L to "Transporte")

    @Test
    fun `texto ignora mayusculas y acentos y tambien busca rawDescription`() {
        val cafe = item(id = 1, description = "Café con leche")
        val banco = item(id = 2, description = "Pago", rawDescription = "SUPERMERCADO ÉXITO")
        val tag = item(id = 3, description = "Algo", tags = listOf(TagEntity(1, "Niños")))
        val cat = item(id = 4, description = "Algo", categoryId = 10L)
        val list = listOf(cafe, banco, tag, cat)

        fun ids(query: String) = TransactionFilters.apply(
            list,
            TransactionFilter(query = query),
            categoryNames,
        ).map { it.transaction.id }

        assertEquals(listOf(1L), ids("cafe"))
        assertEquals(listOf(2L), ids("exito"))
        assertEquals(listOf(3L), ids("ninos"))
        assertEquals(listOf(4L), ids("comida"))
        assertTrue(TransactionFilters.normalizeText("ÁÉÍÓÚÜÑÇ").contains("aeiouun"))
    }

    @Test
    fun `tipo separa gastos ingresos y transferencias`() {
        val expense = item(id = 1, amountMinor = -100)
        val income = item(id = 2, amountMinor = 100)
        val transferCat = item(id = 3, amountMinor = -100, category = "TRANSFER")
        val transferPair = item(id = 4, amountMinor = 100, transferPairId = 9L)
        val list = listOf(expense, income, transferCat, transferPair)

        fun ids(kind: TransactionKindFilter) = TransactionFilters.apply(
            list,
            TransactionFilter(kind = kind),
            categoryNames,
        ).map { it.transaction.id }

        assertEquals(listOf(1L, 2L, 3L, 4L), ids(TransactionKindFilter.ALL))
        assertEquals(listOf(1L), ids(TransactionKindFilter.EXPENSE))
        assertEquals(listOf(2L), ids(TransactionKindFilter.INCOME))
        assertEquals(listOf(3L, 4L), ids(TransactionKindFilter.TRANSFER))
    }

    @Test
    fun `filtra por cuenta y categoria incluyendo sin categoria`() {
        val a1 = item(id = 1, accountId = 1, categoryId = 10L)
        val a2 = item(id = 2, accountId = 2, categoryId = 20L)
        val uncategorized = item(id = 3, accountId = 1, categoryId = null)
        val orphan = item(id = 4, accountId = 1, categoryId = 999L)
        val list = listOf(a1, a2, uncategorized, orphan)

        fun ids(filter: TransactionFilter) = TransactionFilters.apply(
            list,
            filter,
            categoryNames,
        ).map { it.transaction.id }

        assertEquals(listOf(1L, 3L, 4L), ids(TransactionFilter(accountId = 1)))
        assertEquals(listOf(1L), ids(TransactionFilter(categoryId = 10L)))
        assertEquals(
            listOf(3L, 4L),
            ids(TransactionFilter(categoryId = UNCATEGORIZED_CATEGORY_ID)),
        )
    }

    @Test
    fun `rango de fechas incluye desde y excluye hasta`() {
        val before = item(id = 1, occurredAt = BASE - 1)
        val from = item(id = 2, occurredAt = BASE)
        val middle = item(id = 3, occurredAt = BASE + 500)
        val to = item(id = 4, occurredAt = BASE + 1_000)
        val list = listOf(before, from, middle, to)

        val result = TransactionFilters.apply(
            list,
            TransactionFilter(fromMs = BASE, toMs = BASE + 1_000),
            categoryNames,
        ).map { it.transaction.id }

        assertEquals(listOf(2L, 3L), result)
    }

    @Test
    fun `totales suman en moneda comun y excluyen transferencias`() {
        val list = listOf(
            item(id = 1, amountMinor = 100_00),
            item(id = 2, amountMinor = -30_00),
            item(id = 3, amountMinor = -20_00),
            item(id = 4, amountMinor = -500_00, category = "TRANSFER"),
            item(id = 5, amountMinor = 500_00, transferPairId = 2L),
        )

        val totals = TransactionFilters.totals(list)

        assertEquals(5, totals.count)
        assertEquals(100_00L, totals.incomeMinor)
        assertEquals(50_00L, totals.expenseMinor)
        assertEquals(50_00L, totals.netMinor)
        assertEquals("USD", totals.currency)
        assertFalse(totals.inUsd)
    }

    @Test
    fun `totales con monedas mixtas usan el equivalente USD congelado`() {
        val list = listOf(
            item(id = 1, amountMinor = 100_00, currency = "USD", usdEquivalentMinor = 100_00),
            item(
                id = 2,
                amountMinor = -2_000_00,
                currency = "VES",
                usdEquivalentMinor = -40_00,
            ),
        )

        val totals = TransactionFilters.totals(list)

        assertTrue(totals.inUsd)
        assertEquals("USD", totals.currency)
        assertEquals(100_00L, totals.incomeMinor)
        assertEquals(40_00L, totals.expenseMinor)
        assertEquals(60_00L, totals.netMinor)
    }

    @Test
    fun `hasAnyFilter detecta cada criterio`() {
        assertFalse(TransactionFilter().hasAnyFilter)
        assertTrue(TransactionFilter(query = "cafe").hasAnyFilter)
        assertTrue(TransactionFilter(kind = TransactionKindFilter.EXPENSE).hasAnyFilter)
        assertTrue(TransactionFilter(accountId = 1).hasAnyFilter)
        assertTrue(TransactionFilter(categoryId = UNCATEGORIZED_CATEGORY_ID).hasAnyFilter)
        assertTrue(TransactionFilter(fromMs = BASE).hasAnyFilter)
        assertTrue(TransactionFilter(toMs = BASE).hasAnyFilter)
    }

    private companion object {
        const val BASE = 1_700_000_000_000L
    }
}
