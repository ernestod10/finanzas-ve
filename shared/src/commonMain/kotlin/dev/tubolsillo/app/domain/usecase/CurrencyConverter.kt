package dev.tubolsillo.app.domain.usecase

/**
 * Conversión de montos con la tasa del día de la operación. La implementación
 * real es [UsdEquivalence]; los casos de uso dependen de esta interfaz para
 * poder probarse con tasas fijas.
 */
interface CurrencyConverter {
    suspend fun usdMinor(amountMinor: Long, currencyCode: String, epochMs: Long): Long?

    suspend fun convertMinor(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        epochMs: Long,
    ): Long?
}
