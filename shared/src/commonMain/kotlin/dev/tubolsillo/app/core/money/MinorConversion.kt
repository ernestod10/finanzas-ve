package dev.tubolsillo.app.core.money

import kotlin.math.roundToLong

/**
 * Convierte un monto menor entre monedas con la tasa vigente. [usdPerUnit] es
 * cuántos dólares vale una unidad de cada moneda (el mapa de [RateProvider]);
 * USD y USDT valen 1.
 */
object MinorConversion {

    fun convert(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        usdPerUnit: Map<String, Double>,
    ): Long? {
        val from = fromCurrency.uppercase()
        val to = toCurrency.uppercase()
        if (from == to) return amountMinor

        val fromRate = rateOf(from, usdPerUnit) ?: return null
        val toRate = rateOf(to, usdPerUnit) ?: return null
        if (toRate <= 0.0) return null

        val fromDecimals = Currency.of(from).decimals
        val toDecimals = Currency.of(to).decimals
        val usdMajor = amountMinor.toDouble() / Money.pow10(fromDecimals) * fromRate
        return (usdMajor / toRate * Money.pow10(toDecimals)).roundToLong()
    }

    private fun rateOf(code: String, usdPerUnit: Map<String, Double>): Double? {
        if (code == "USD" || code == "USDT") return 1.0
        return usdPerUnit[code]?.takeIf { it > 0.0 && !it.isNaN() && !it.isInfinite() }
    }
}
