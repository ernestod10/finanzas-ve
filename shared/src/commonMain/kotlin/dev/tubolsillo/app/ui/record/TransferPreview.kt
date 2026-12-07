package dev.tubolsillo.app.ui.record

import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.core.money.MoneyFormatter
import kotlin.math.roundToLong

/**
 * Cuentas de la vista previa de una transferencia entre cuentas propias.
 * Convierte el monto de salida a la moneda de destino con las tasas vigentes
 * (USD por unidad) y calcula la tasa implícita de los dos montos escritos.
 */
object TransferPreview {

    /** Monto en minor units de [to] equivalente a [amountMinor] de [from]. */
    fun convertMinor(
        amountMinor: Long,
        from: Currency,
        to: Currency,
        rates: Map<String, Double>,
    ): Long? {
        if (from.code.equals(to.code, ignoreCase = true)) return amountMinor
        val fromUsd = usdPerUnit(from, rates) ?: return null
        val toUsd = usdPerUnit(to, rates) ?: return null
        if (toUsd <= 0.0) return null
        val usd = amountMinor.toDouble() / Money.pow10(from.decimals) * fromUsd
        return (usd / toUsd * Money.pow10(to.decimals)).roundToLong()
    }

    /** Unidades de [to] por cada unidad de [from] según los dos montos. */
    fun implicitRate(
        amountOutMinor: Long,
        from: Currency,
        amountInMinor: Long,
        to: Currency,
    ): Double? {
        if (amountOutMinor <= 0L) return null
        val out = amountOutMinor.toDouble() / Money.pow10(from.decimals)
        val inn = amountInMinor.toDouble() / Money.pow10(to.decimals)
        return if (out > 0.0) inn / out else null
    }

    /** "36,50" o "0,0274" según la magnitud, sin agrupar miles. */
    fun formatRate(rate: Double): String {
        val decimals = if (rate >= 1.0) 2 else 4
        val factor = Money.pow10Long(decimals)
        val minor = (rate * factor).roundToLong()
        val whole = minor / factor
        val frac = (minor % factor).toString().padStart(decimals, '0')
        return "$whole,$frac"
    }

    /**
     * Sublínea del monto: la otra cara de la moneda con la tasa vigente.
     * Cuenta en USD → "≈ Bs. 1.234,56"; en VES → "≈ $ 12,34".
     * Null cuando no hay tasa suficiente para no inventar una equivalencia.
     */
    fun equivalentLine(
        amountMinor: Long,
        currency: Currency,
        rates: Map<String, Double>,
    ): String? {
        if (amountMinor == 0L) return null
        val usdPerUnit = usdPerUnit(currency, rates) ?: return null
        val usdMajor = amountMinor.toDouble() / Money.pow10(currency.decimals) * usdPerUnit
        if (currency.code.equals("VES", ignoreCase = true)) {
            return "≈ " + MoneyFormatter.formatUsd(usdMajor)
        }
        val vesPerUnit = rates["VES"]?.takeIf { it > 0.0 && it != 1.0 } ?: return null
        val bsPerUsd = 1.0 / vesPerUnit
        val vesMinor = (usdMajor * bsPerUsd * Money.pow10(2)).roundToLong()
        return "≈ " + MoneyFormatter.formatMinor(vesMinor, "VES")
    }

    private fun usdPerUnit(currency: Currency, rates: Map<String, Double>): Double? {
        val code = currency.code.uppercase()
        if (code == "USD" || code == "USDT") return 1.0
        return rates[code]?.takeIf { it > 0.0 }
    }
}
