package dev.tubolsillo.app.ui.widget

import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.domain.model.RateFreshness
import dev.tubolsillo.app.domain.model.RateSource
import dev.tubolsillo.app.domain.model.SafeToSpend
import dev.tubolsillo.app.domain.repo.RatesSnapshot
import dev.tubolsillo.app.domain.usecase.ExchangeGap
import dev.tubolsillo.app.ui.components.monthLabel
import dev.tubolsillo.app.ui.components.relativeTime
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Texto ya formateado del widget de tasas. */
data class RatesWidgetUi(
    val ratesText: String,
    val statusText: String,
    val stale: Boolean,
    val hasData: Boolean,
)

/** Texto ya formateado del widget "Disponible para gastar". */
data class SafeToSpendWidgetUi(
    val hidden: Boolean,
    val blocked: Boolean,
    val availableText: String,
    val detailText: String,
    val budgetProgressPercent: Int?,
    val budgetText: String,
    val hasSafeAmount: Boolean,
    /** "julio 2026": el monto disponible es del mes en curso. */
    val monthText: String = "",
)

/**
 * Formato y estado de los widgets, sin Android ni Compose. Las mismas reglas
 * se usan en el RemoteViews y en los tests: el widget nunca decide por su
 * cuenta cuándo ocultar un monto o cuándo marcar una tasa desactualizada.
 */
object WidgetUi {

    fun rates(snapshot: RatesSnapshot?, nowMs: Long): RatesWidgetUi {
        if (snapshot == null || snapshot.bcvUsdBs <= 0.0) {
            return RatesWidgetUi(
                ratesText = "BCV — · P2P —",
                statusText = "Sin tasas guardadas",
                stale = false,
                hasData = false,
            )
        }
        val bcv = snapshot.bcvUsdBs
        val p2p = snapshot.p2pUsdtVes.takeIf { it > 0.0 }
        val ratesText = "BCV " + rate(bcv) + " · P2P " + (p2p?.let(::rate) ?: "—")

        val bcvEffective = snapshot.bcvEffectiveDate
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val bcvStale = RateFreshness.isStale(
            nowMs = nowMs,
            updatedAt = snapshot.bcvFetchedAt,
            source = RateSource.BCV,
            effectiveDate = bcvEffective,
        )
        val p2pStale = p2p != null && RateFreshness.isStale(
            nowMs = nowMs,
            updatedAt = snapshot.p2pFetchedAt,
            source = RateSource.PARALLEL,
        )
        val stale = bcvStale || p2pStale
        val updatedAt = listOfNotNull(
            snapshot.bcvFetchedAt.takeIf { bcvStale },
            snapshot.p2pFetchedAt.takeIf { p2pStale },
        ).minOrNull() ?: maxOf(snapshot.bcvFetchedAt, snapshot.p2pFetchedAt)
        val freshness = when {
            stale && updatedAt <= 0L -> "sin fecha (desactualizada)"
            stale -> "última conocida " + relativeTime(updatedAt, nowMs) + " (desactualizada)"
            updatedAt <= 0L -> "sin fecha"
            else -> "actualizada " + relativeTime(updatedAt, nowMs)
        }
        val gap = p2p?.let { ExchangeGap.percent(bcv, it) }
            ?.let { "Brecha " + percent(it) }
        return RatesWidgetUi(
            ratesText = ratesText,
            statusText = listOfNotNull(gap, freshness).joinToString(" · "),
            stale = stale,
            hasData = true,
        )
    }

    fun safeToSpend(
        safe: SafeToSpend?,
        budgetProgress: Float?,
        budgetLimitUsd: Double?,
        budgetSpentUsd: Double?,
        showAmounts: Boolean,
        databaseBlocked: Boolean,
        monthKey: String? = null,
    ): SafeToSpendWidgetUi {
        val monthText = monthKey?.let(::monthLabel).orEmpty()
        if (databaseBlocked) {
            return SafeToSpendWidgetUi(
                hidden = false,
                blocked = true,
                availableText = "Abre la app",
                detailText = "No se pudieron leer tus datos",
                budgetProgressPercent = null,
                budgetText = "",
                hasSafeAmount = false,
                monthText = monthText,
            )
        }
        if (!showAmounts) {
            return SafeToSpendWidgetUi(
                hidden = true,
                blocked = false,
                availableText = "Oculto",
                detailText = "Actívalo en Menú · Privacidad",
                budgetProgressPercent = null,
                budgetText = "",
                hasSafeAmount = false,
                monthText = monthText,
            )
        }
        val progress = budgetProgress
            ?.let { (it.coerceIn(0f, 1.5f) * 100f).roundToInt().coerceIn(0, 100) }
        val budgetText = when {
            budgetLimitUsd == null || budgetLimitUsd <= 0.0 -> "Sin presupuesto del mes"
            budgetSpentUsd != null && budgetSpentUsd > budgetLimitUsd -> "Presupuesto superado"
            else -> "Presupuesto del mes: " +
                ((budgetSpentUsd ?: 0.0) / budgetLimitUsd * 100.0).roundToInt() + " %"
        }
        if (safe == null) {
            return SafeToSpendWidgetUi(
                hidden = false,
                blocked = false,
                availableText = "—",
                detailText = "Sin datos todavía",
                budgetProgressPercent = progress,
                budgetText = budgetText,
                hasSafeAmount = false,
                monthText = monthText,
            )
        }
        val days = if (safe.daysLeft == 1) "queda 1 día" else "quedan ${safe.daysLeft} días"
        return SafeToSpendWidgetUi(
            hidden = false,
            blocked = false,
            availableText = MoneyFormatter.formatUsd(safe.freeUsd),
            detailText = MoneyFormatter.formatUsd(safe.perDayUsd) + " por día · " + days,
            budgetProgressPercent = progress,
            budgetText = budgetText,
            hasSafeAmount = true,
            monthText = monthText,
        )
    }

    /**
     * Sin elección explícita, los montos se ocultan cuando el bloqueo de la app
     * está activo. El usuario puede forzar cualquiera de las dos opciones.
     */
    fun showAmounts(explicit: Boolean?, appLockEnabled: Boolean): Boolean =
        explicit ?: !appLockEnabled

    /** Tasa sin símbolo: "36,50" para la línea explicativa del widget. */
    private fun rate(value: Double): String =
        MoneyFormatter.formatMinor((value * 100).roundToLong(), "VES", withSymbol = false)

    /** Brecha con un decimal y coma: "9,9 %". */
    private fun percent(value: Double): String {
        val scaled = round(value * 10.0).toLong()
        val sign = if (scaled < 0) "-" else ""
        val absolute = abs(scaled)
        return sign + (absolute / 10) + "," + (absolute % 10) + " %"
    }
}
