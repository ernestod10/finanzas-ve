package dev.tubolsillo.app.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PurchasesBuilderTest {

    private fun line(
        id: Long,
        purchaseTxId: Long?,
        purchaseAt: Long?,
        dueAt: Long,
        amount: Long,
        isPaid: Boolean = false,
        description: String = "Compra a cuotas",
        currency: String = "USD",
        numberInGroup: Int = 1,
        groupSize: Int = 1,
        purchaseTotalMinor: Long? = null,
        paymentAt: Long? = null,
        overdueDays: Int? = null,
    ) = InstallmentLine(
        id = id,
        dueAt = dueAt,
        amountMinor = amount,
        currency = currency,
        isPaid = isPaid,
        purchaseTxId = purchaseTxId,
        purchaseAt = purchaseAt,
        description = description,
        overdueDays = overdueDays,
        numberInGroup = numberInGroup,
        groupSize = groupSize,
        paymentAt = paymentAt,
        purchaseTotalMinor = purchaseTotalMinor,
    )

    private fun item(lines: List<InstallmentLine>) = CreditItem(
        accountId = 1,
        institutionKey = "CASHEA",
        name = "Cashea",
        kind = AccountKind.BNPL,
        currency = "USD",
        debtMinor = lines.filter { !it.isPaid }.sumOf { it.amountMinor },
        installmentLines = lines,
    )

    @Test
    fun `agrupa las cuotas por compra`() {
        val groups = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 2_000, 30_000),
                    line(2, 10, 1_000, 3_000, 30_000),
                    line(3, 20, 5_000, 6_000, 50_000),
                )
            )
        )
        assertEquals(2, groups.size)
        assertEquals(
            mapOf<Long?, Int>(10L to 2, 20L to 1),
            groups.associate { it.purchaseTxId to it.totalCount },
        )
    }

    @Test
    fun `el total sale del movimiento original aunque la inicial no este en las cuotas`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 2_000, 30_000, purchaseTotalMinor = 100_000),
                    line(2, 10, 1_000, 3_000, 30_000, purchaseTotalMinor = 100_000),
                )
            )
        ).single()
        assertEquals(100_000, group.totalMinor)
        assertEquals(0, group.paidCount)
        assertEquals(60_000, group.remainingMinor)
        assertEquals(0, group.paidMinor)
        assertTrue(!group.allPaid)
    }

    @Test
    fun `una compra toda pagada no tiene proximo vencimiento`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(
                        1, 10, 1_000, 2_000, 30_000, isPaid = true,
                        purchaseTotalMinor = 60_000, paymentAt = 4_000,
                    ),
                    line(
                        2, 10, 1_000, 3_000, 30_000, isPaid = true,
                        purchaseTotalMinor = 60_000, paymentAt = 5_000,
                    ),
                )
            )
        ).single()
        assertTrue(group.allPaid)
        assertEquals(2, group.paidCount)
        assertEquals(0, group.remainingMinor)
        assertEquals(60_000, group.paidMinor)
        assertNull(group.nextDueAt)
        assertNull(group.overdueDays)
    }

    @Test
    fun `ordena las compras por fecha descendente y deja las sin fecha al final`() {
        val groups = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 2_000, 10_000),
                    line(2, 20, 5_000, 6_000, 20_000),
                    line(3, 30, null, 7_000, 30_000),
                )
            )
        )
        assertEquals(listOf(20L, 10L, 30L), groups.map { it.purchaseTxId })
    }

    @Test
    fun `las cuotas pendientes van antes que las pagadas`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 5_000, 10_000, isPaid = true, paymentAt = 6_000),
                    line(2, 10, 1_000, 3_000, 10_000),
                    line(3, 10, 1_000, 2_000, 10_000),
                )
            )
        ).single()
        assertEquals(listOf(3L, 2L, 1L), group.lines.map { it.id })
        assertEquals(2_000, group.nextDueAt)
        assertEquals(20_000, group.remainingMinor)
    }

    @Test
    fun `las cuotas sin txId forman el grupo sin compra`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, null, null, 2_000, 10_000, numberInGroup = 1, groupSize = 2),
                    line(2, null, null, 3_000, 10_000, numberInGroup = 2, groupSize = 2),
                )
            )
        ).single()
        assertEquals("sin-compra", group.lines.first().groupKey)
        assertNull(group.purchaseTxId)
        assertNull(group.purchaseAt)
        assertEquals(2, group.totalCount)
        assertEquals(20_000, group.totalMinor)
        assertEquals(20_000, group.remainingMinor)
    }

    @Test
    fun `sin total de compra el total es la suma de las cuotas`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 2_000, 15_000),
                    line(2, 10, 1_000, 3_000, 15_000),
                )
            )
        ).single()
        assertEquals(30_000, group.totalMinor)
    }

    @Test
    fun `la moneda del grupo es la de sus cuotas`() {
        val group = PurchasesBuilder.build(
            item(
                listOf(
                    line(1, 10, 1_000, 2_000, 30_000, currency = "VES"),
                )
            )
        ).single()
        assertEquals("VES", group.currency)
    }
}
