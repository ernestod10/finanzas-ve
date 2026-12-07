package dev.tubolsillo.app.domain.usecase

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.abs

/** Brecha cambiaria de un día: (paralelo / oficial − 1) × 100. */
data class ExchangeGapPoint(
    val date: LocalDate,
    val percent: Double,
)

/**
 * Brecha actual, variación contra 7 y 30 días (en puntos porcentuales) y la
 * serie de los últimos [ExchangeGap.DEFAULT_HISTORY_DAYS] días con dato.
 */
data class ExchangeGapSummary(
    val current: ExchangeGapPoint?,
    val change7Days: Double?,
    val change30Days: Double?,
    val series: List<ExchangeGapPoint>,
) {
    val isEmpty: Boolean get() = current == null
}

/**
 * Cálculo puro de la brecha cambiaria entre la tasa oficial y la paralela.
 * Ambas series llegan en bolívares por dólar, indexadas por fecha. Cuando una
 * fecha no tiene ambos valores se usa el más cercano dentro de
 * [DEFAULT_TOLERANCE_DAYS] días; si no hay ninguno, ese día no tiene brecha.
 */
object ExchangeGap {

    const val DEFAULT_TOLERANCE_DAYS = 3
    const val DEFAULT_HISTORY_DAYS = 30

    fun percent(officialBsPerUsd: Double, parallelBsPerUsd: Double): Double? {
        if (officialBsPerUsd <= 0.0 || parallelBsPerUsd <= 0.0) return null
        if (!officialBsPerUsd.isFinite() || !parallelBsPerUsd.isFinite()) return null
        return (parallelBsPerUsd / officialBsPerUsd - 1.0) * 100.0
    }

    /** Brecha del [date] con el valor más cercano de cada serie dentro de la tolerancia. */
    fun gapAt(
        date: LocalDate,
        officialByDay: Map<LocalDate, Double>,
        parallelByDay: Map<LocalDate, Double>,
        toleranceDays: Int = DEFAULT_TOLERANCE_DAYS,
    ): Double? {
        val official = nearest(officialByDay, date, toleranceDays) ?: return null
        val parallel = nearest(parallelByDay, date, toleranceDays) ?: return null
        return percent(official, parallel)
    }

    fun summary(
        officialByDay: Map<LocalDate, Double>,
        parallelByDay: Map<LocalDate, Double>,
        today: LocalDate,
        historyDays: Int = DEFAULT_HISTORY_DAYS,
        toleranceDays: Int = DEFAULT_TOLERANCE_DAYS,
    ): ExchangeGapSummary {
        val currentGap = gapAt(today, officialByDay, parallelByDay, toleranceDays)
        val current = currentGap?.let { ExchangeGapPoint(today, it) }

        val change7Days = currentGap?.let { gap ->
            gapAt(today.minus(7, DateTimeUnit.DAY), officialByDay, parallelByDay, toleranceDays)
                ?.let { gap - it }
        }
        val change30Days = currentGap?.let { gap ->
            gapAt(today.minus(30, DateTimeUnit.DAY), officialByDay, parallelByDay, toleranceDays)
                ?.let { gap - it }
        }

        val series = buildList {
            for (offset in historyDays - 1 downTo 0) {
                val date = today.minus(offset, DateTimeUnit.DAY)
                gapAt(date, officialByDay, parallelByDay, toleranceDays)?.let {
                    add(ExchangeGapPoint(date, it))
                }
            }
        }
        return ExchangeGapSummary(
            current = current,
            change7Days = change7Days,
            change30Days = change30Days,
            series = series,
        )
    }

    /**
     * Valor más cercano a [date]. En empate de distancia se prefiere la fecha
     * anterior: la tasa vigente antes del día es la que el usuario vio.
     */
    private fun nearest(
        values: Map<LocalDate, Double>,
        date: LocalDate,
        toleranceDays: Int,
    ): Double? {
        if (values.isEmpty()) return null
        val target = date.toEpochDays()
        return values.entries
            .filter { abs(it.key.toEpochDays() - target) <= toleranceDays.toLong() }
            .minWithOrNull(
                compareBy<Map.Entry<LocalDate, Double>> {
                    abs(it.key.toEpochDays() - target)
                }.thenBy { if (it.key <= date) 0 else 1 }
                    .thenByDescending { it.key.toEpochDays() },
            )
            ?.value
    }
}
