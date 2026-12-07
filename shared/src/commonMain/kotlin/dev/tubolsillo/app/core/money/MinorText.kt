package dev.tubolsillo.app.core.money

import kotlin.math.abs

/**
 * Convierte minor units a texto editable para campos de monto: sin agrupación
 * y con coma decimal, usando los decimales de la moneda (2 para fiat, 8 para
 * cripto). El resultado se puede volver a parsear con [AmountNormalizer].
 */
object MinorText {

    fun of(minor: Long, decimals: Int): String {
        val sign = if (minor < 0) "-" else ""
        val unsigned = abs(minor)
        if (decimals <= 0) return sign + unsigned.toString()
        val pow = Money.pow10Long(decimals)
        val whole = unsigned / pow
        val frac = (unsigned % pow).toString().padStart(decimals, '0')
        return "$sign$whole,$frac"
    }

    fun of(minor: Long, currency: Currency): String = of(minor, currency.decimals)
}
