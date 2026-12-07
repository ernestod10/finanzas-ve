package dev.tubolsillo.app.core.money

/**
 * Validaciones de entrada comunes a los formularios. El parseo de montos es-VE
 * lo resuelve [AmountNormalizer]; aquí se agrega la regla de "mayor que cero"
 * y el día del mes de los cobros recurrentes.
 */
object AmountValidation {

    /** Monto válido en minor units, o null si no se puede parsear o es <= 0. */
    fun parsePositive(text: String, currencyCode: String): Long? =
        AmountNormalizer.parseMinor(text, currencyCode)?.takeIf { it > 0 }

    /** Día de cobro válido: entero entre 1 y 31. */
    fun isValidDayOfMonth(text: String): Boolean =
        text.toIntOrNull()?.let { it in 1..31 } == true

    /** Mensaje para el campo del día, o null si está en rango. */
    fun dayOfMonthError(text: String): String? = when {
        text.isBlank() -> "Indica el día del cobro."
        !isValidDayOfMonth(text) -> "El día debe estar entre 1 y 31."
        else -> null
    }
}
