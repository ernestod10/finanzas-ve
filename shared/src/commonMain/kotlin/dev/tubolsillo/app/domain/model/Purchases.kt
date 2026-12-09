package dev.tubolsillo.app.domain.model

/**
 * Una compra a cuotas vista como unidad: sus líneas y el resumen que necesita
 * la pantalla de compras.
 */
data class PurchaseGroup(
    val purchaseTxId: Long?,
    val merchant: String,
    val purchaseAt: Long?,
    val currency: String,
    val totalMinor: Long,
    val paidCount: Int,
    val totalCount: Int,
    val paidMinor: Long,
    val remainingMinor: Long,
    val lines: List<InstallmentLine>,
    val nextDueAt: Long?,
    val overdueDays: Int?,
    val allPaid: Boolean,
)

/**
 * Agrupa las cuotas de una línea BNPL por compra. El total de la compra sale
 * del movimiento original (incluye la inicial); si no hay transacción, se cae a
 * la suma de las cuotas.
 */
object PurchasesBuilder {

    fun build(item: CreditItem): List<PurchaseGroup> =
        item.installmentLines
            .groupBy { it.groupKey }
            .map { (_, lines) -> groupOf(lines) }
            // Más recientes primero; las compras sin fecha van al final.
            .sortedByDescending { it.purchaseAt ?: Long.MIN_VALUE }

    private fun groupOf(lines: List<InstallmentLine>): PurchaseGroup {
        val first = lines.first()
        val pending = lines.filter { !it.isPaid }.sortedBy { it.dueAt }
        val paid = lines.filter { it.isPaid }
            .sortedByDescending { it.paymentAt ?: it.dueAt }
        val next = pending.firstOrNull()
        return PurchaseGroup(
            purchaseTxId = first.purchaseTxId,
            merchant = first.description,
            purchaseAt = first.purchaseAt,
            currency = first.currency,
            totalMinor = lines.firstNotNullOfOrNull { it.purchaseTotalMinor }
                ?: lines.sumOf { it.amountMinor },
            paidCount = paid.size,
            totalCount = lines.size,
            paidMinor = paid.sumOf { it.amountMinor },
            remainingMinor = pending.sumOf { it.amountMinor },
            lines = pending + paid,
            nextDueAt = next?.dueAt,
            overdueDays = next?.overdueDays,
            allPaid = lines.isNotEmpty() && paid.size == lines.size,
        )
    }
}
