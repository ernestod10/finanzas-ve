package dev.tubolsillo.app.data.parse.rules

import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.data.parse.InstitutionParser
import dev.tubolsillo.app.data.parse.ParserSupport
import dev.tubolsillo.app.data.parse.ParserTemplate
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.ParsedTransaction
import dev.tubolsillo.app.domain.model.TransactionCategory

/**
 * Push de Cashea (com.cashea.app). Cashea opera TODO en USD (el Bs. es solo
 * el medio de pago al cobrar, al cambio BCV), así que los montos se parsean
 * en USD.
 *
 * Un recordatorio ("recuerda pagar tu cuota", "tu cuota vence") NO es un
 * movimiento: se devuelve null para que el pipeline no cree transacción ni
 * cuenta. Un pago ("pago recibido", "abono", "pagaste tu cuota") sí es un
 * movimiento, pero entra y reduce la deuda, nunca como gasto.
 */
class CasheaParser() : InstitutionParser {

    override val institution = Institution.CASHEA
    override val version = 2

    private val purchaseTemplates = listOf(
        // "Tu compra en FARMACIA X fue aprobada por Bs. 100,00"
        ParserTemplate(
            regex = Regex(
                "(?i)compra\\s+(?:en\\s+)?(?<merchant>.+?)\\s+(?:fue\\s+)?aprobada.*?(?:por\\s+)?(?:bs\\.?)?\\s*(?<amount>\\d+(?:[.,]\\d+)*)"
            ),
            category = TransactionCategory.MERCHANT,
            amountSign = -1,
        ),
        // Genérico: "Cashea ... Bs. X"
        ParserTemplate(
            regex = Regex("(?i)cashea.*?(?:bs\\.?)?\\s*(?<amount>\\d+(?:[.,]\\d+)*)"),
            category = TransactionCategory.OTHER,
            amountSign = -1,
        ),
    )

    private val paymentRegex = Regex(
        "(?i)(?:pago\\s+recibido|abono|pagaste(?:\\s+tu\\s+cuota)?).*?(?:bs\\.?)?\\s*(?<amount>\\d+(?:[.,]\\d+)*)"
    )

    override fun parse(text: String, occurredAt: Long): ParsedTransaction? {
        if (!text.contains("Cashea", ignoreCase = true)) return null
        // Primero el pago: un aviso puede decir "pago recibido ... tu próxima
        // cuota vence el 15" y sigue siendo un movimiento, no un recordatorio.
        if (isPayment(text)) return payment(text, occurredAt)
        if (isReminder(text)) return null

        for (template in purchaseTemplates) {
            val match = template.regex.find(text) ?: continue
            val currency = currencyOf(match.value)
            val amountMinor = AmountNormalizer.parseMinor(match.groups["amount"]!!.value, currency)
                ?: continue
            val merchant = ParserSupport.groupOrNull(match, "merchant")?.let { ParserSupport.cleanMerchant(it) }
                ?: "Cashea"
            val signed = if (template.amountSign < 0) -kotlin.math.abs(amountMinor)
            else kotlin.math.abs(amountMinor)
            return ParsedTransaction(
                institution = institution,
                occurredAt = occurredAt,
                amountMinor = signed,
                currency = currency,
                merchant = merchant,
                description = "Cashea · $merchant",
                category = template.category,
                parserVersion = version,
                raw = text,
            )
        }
        return null
    }

    private fun payment(text: String, occurredAt: Long): ParsedTransaction? {
        val match = paymentRegex.find(text) ?: return null
        val currency = currencyOf(match.value)
        val amountMinor = AmountNormalizer.parseMinor(match.groups["amount"]!!.value, currency)
            ?: return null
        return ParsedTransaction(
            institution = institution,
            occurredAt = occurredAt,
            // Entra a la línea: la deuda baja. La categoría TRANSFER la saca de
            // gastos, ingresos y presupuesto.
            amountMinor = kotlin.math.abs(amountMinor),
            currency = currency,
            merchant = "Cashea",
            description = "Cashea · pago de cuota",
            category = TransactionCategory.TRANSFER,
            parserVersion = version,
            raw = text,
        )
    }

    /** Avisos: no son movimientos y no deben crear ni transacción ni cuenta. */
    private fun isReminder(text: String): Boolean {
        val lower = text.lowercase()
        return REMINDER_WORDS.any { lower.contains(it) }
    }

    private fun isPayment(text: String): Boolean {
        val lower = text.lowercase()
        return PAYMENT_WORDS.any { lower.contains(it) }
    }

    private fun currencyOf(fragment: String): String {
        val lower = fragment.lowercase()
        return when {
            Regex("bsd?\\.?\\s*\\d").containsMatchIn(lower) || lower.contains("bs.") -> "VES"
            else -> "USD"
        }
    }

    private companion object {
        val REMINDER_WORDS = listOf(
            "recuerda pagar",
            "recuerda tu",
            "no olvides",
            "vence",
            "vencimiento",
            "por vencer",
            "pago pendiente",
            "cuota pendiente",
        )
        val PAYMENT_WORDS = listOf("pago recibido", "abono", "pagaste")
    }
}
