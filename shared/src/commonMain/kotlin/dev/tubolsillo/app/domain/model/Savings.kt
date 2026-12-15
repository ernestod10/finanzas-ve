package dev.tubolsillo.app.domain.model

import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.time.MonthBuckets
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Configuración del aporte automático mensual de una meta. */
@Serializable
data class SavingsAutoContribution(
    val goalId: Long,
    val amountMinor: Long,
    val currency: String,
    /** Día del mes (1..31); en meses cortos se recorta al último día. */
    val dayOfMonth: Int,
    val accountId: Long? = null,
    val enabled: Boolean = true,
    /** Último mes "yyyy-MM" en que el worker ya aplicó el aporte. */
    val lastAppliedMonth: String? = null,
) {
    /** Corresponde ejecutarlo hoy si el día configurado ya llegó y no se aplicó este mes. */
    fun isDue(nowMs: Long): Boolean {
        if (!enabled) return false
        val month = MonthBuckets.monthKey(nowMs)
        if (lastAppliedMonth == month) return false
        return MonthBuckets.dayOfMonthOf(nowMs) >= dayOfMonth.coerceIn(1, 31)
    }

    /** Próxima fecha en que se aplicará el aporte (o hoy si ya toca y falta ejecutarlo). */
    fun nextContributionAt(nowMs: Long): Long {
        val month = MonthBuckets.monthKey(nowMs)
        val today = MonthBuckets.startOfDay(nowMs)
        if (lastAppliedMonth != month) {
            val thisMonth = MonthBuckets.dateIn(month, dayOfMonth)
            if (thisMonth >= today) return thisMonth
            return today
        }
        return MonthBuckets.dateIn(MonthBuckets.plusMonths(month, 1), dayOfMonth)
    }
}

/** Un objetivo con su avance ya calculado. */
@androidx.compose.runtime.Immutable
data class SavingsGoalView(
    val id: Long,
    val name: String,
    val currency: String,
    val targetMinor: Long,
    val savedMinor: Long,
    val deadlineAt: Long?,
    val colorHex: String? = null,
) {
    val progress: Float
        get() = if (targetMinor <= 0) 0f else (savedMinor.toFloat() / targetMinor).coerceIn(0f, 1f)

    val remainingMinor: Long get() = (targetMinor - savedMinor).coerceAtLeast(0L)

    val isComplete: Boolean get() = savedMinor >= targetMinor

    /** Meses hasta la fecha límite (al menos 1 si aún no llegó). */
    fun monthsLeft(nowMs: Long): Int? {
        val deadline = deadlineAt ?: return null
        if (deadline <= nowMs) return 1
        val days = (deadline - nowMs) / 86_400_000L
        return ((days + 29) / 30).toInt().coerceAtLeast(1)
    }

    /** Cuánto habría que apartar por mes para llegar a tiempo. */
    fun perMonthNeeded(nowMs: Long): Long? {
        val months = monthsLeft(nowMs) ?: return null
        if (isComplete) return 0L
        return (remainingMinor + months - 1) / months
    }

    /** La fecha límite ya pasó y aún falta dinero. */
    fun isOverdue(nowMs: Long): Boolean =
        deadlineAt != null && deadlineAt < nowMs && !isComplete

    /**
     * Sugerencia de aporte mensual: faltante entre meses restantes, redondeado
     * hacia arriba. Sin fecha límite se reparte a [noDeadlineMonths] meses (6).
     * Devuelve null si la meta está vencida.
     */
    fun suggestedPerMonth(nowMs: Long, noDeadlineMonths: Int = 6): Long? {
        if (isComplete) return 0L
        if (isOverdue(nowMs)) return null
        val months = monthsLeft(nowMs) ?: noDeadlineMonths.coerceAtLeast(1)
        return (remainingMinor + months - 1) / months
    }
}

/** Arma los objetivos a partir de las filas y sus aportes. */
object SavingsBuilder {
    fun build(
        goals: List<SavingsGoalEntity>,
        contributions: List<SavingsContributionEntity>,
    ): List<SavingsGoalView> {
        val byGoal = contributions.groupBy { it.goalId }
        return goals
            .filter { it.isActive }
            .map { goal ->
                val saved = byGoal[goal.id].orEmpty().sumOf { abs(it.amountMinor) }
                SavingsGoalView(
                    id = goal.id,
                    name = goal.name,
                    currency = goal.currency,
                    targetMinor = abs(goal.targetMinor),
                    savedMinor = saved,
                    deadlineAt = goal.deadlineAt,
                    colorHex = goal.colorHex,
                )
            }
    }
}
