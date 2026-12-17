package dev.tubolsillo.app.ui.home

/** Separa el símbolo de moneda del número para que la cifra de la tasa no se parta. */
internal data class RateTileParts(
    val symbol: String?,
    val number: String,
)

internal fun rateTileParts(formatted: String): RateTileParts {
    val trimmed = formatted.trim()
    val space = trimmed.indexOf(' ')
    if (space <= 0) return RateTileParts(symbol = null, number = trimmed)
    val symbol = trimmed.substring(0, space).trim()
    val number = trimmed.substring(space + 1).trim()
    if (symbol.isEmpty() || number.isEmpty() || number.none { it.isDigit() }) {
        return RateTileParts(symbol = null, number = trimmed)
    }
    return RateTileParts(symbol = symbol, number = number)
}
