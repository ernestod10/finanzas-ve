@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Feriados nacionales de fecha fija de Venezuela, como "MM-dd". */
object VenezuelaHolidays {
    /**
     * Solo las fechas fijas. Los feriados movibles (Carnaval, Semana Santa,
     * traslados decretados) no están en la app: no hay calendario oficial.
     */
    val FIXED: Set<String> = setOf(
        "01-01",
        "04-19",
        "05-01",
        "06-24",
        "07-05",
        "07-24",
        "10-12",
        "12-24",
        "12-25",
        "12-31",
    )
}

/**
 * Vigencia de una tasa guardada. La del BCV se publica por día valor y no se
 * actualiza sábados, domingos ni feriados: la del viernes vale hasta el lunes.
 * Por eso se cuentan días hábiles y no horas corridas. Paralelo y manual usan
 * la regla simple de 24 horas.
 */
object RateFreshness {

    const val STALE_AFTER_MS = 24L * 60 * 60 * 1000

    fun isStale(
        nowMs: Long,
        updatedAt: Long,
        source: RateSource,
        effectiveDate: LocalDate? = null,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        holidays: Set<String> = VenezuelaHolidays.FIXED,
    ): Boolean {
        if (updatedAt <= 0L || nowMs <= 0L) return true
        if (source != RateSource.BCV) return nowMs - updatedAt > STALE_AFTER_MS

        val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
        val effective = effectiveDate
            ?: Instant.fromEpochMilliseconds(updatedAt).toLocalDateTime(zone).date
        if (effective > today) return false
        return businessDaysBetween(effective, today, holidays) > 1
    }

    /** Días hábiles estrictamente posteriores a [from] y hasta [to]. */
    fun businessDaysBetween(
        from: LocalDate,
        to: LocalDate,
        holidays: Set<String> = VenezuelaHolidays.FIXED,
    ): Int {
        if (to <= from) return 0
        var days = 0
        var cursor = from
        while (cursor < to) {
            cursor = cursor.plus(1, DateTimeUnit.DAY)
            if (isBusinessDay(cursor, holidays)) days++
        }
        return days
    }

    fun isBusinessDay(
        date: LocalDate,
        holidays: Set<String> = VenezuelaHolidays.FIXED,
    ): Boolean {
        if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) {
            return false
        }
        val key = date.monthNumber.toString().padStart(2, '0') + "-" +
            date.dayOfMonth.toString().padStart(2, '0')
        return key !in holidays
    }
}
