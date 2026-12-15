package dev.tubolsillo.app.ui.settings

import dev.tubolsillo.app.domain.repo.SourceHealth
import dev.tubolsillo.app.ui.components.relativeTime

/** Estado del respaldo automático listo para mostrar en Inicio y en Menú. */
data class AutoBackupStatus(
    val enabled: Boolean,
    val message: String,
    val warning: Boolean,
)

/**
 * Texto corto del respaldo automático. Avisa cuando está activo pero nunca se
 * hizo o lleva más tiempo que la frecuencia elegida.
 */
fun autoBackupStatusText(
    enabled: Boolean,
    lastAutoBackupAt: Long?,
    frequency: String,
    nowMs: Long,
): AutoBackupStatus {
    if (!enabled) {
        return AutoBackupStatus(
            enabled = false,
            message = "Respaldo automático desactivado",
            warning = false,
        )
    }
    if (lastAutoBackupAt == null) {
        return AutoBackupStatus(
            enabled = true,
            message = "Respaldo automático: nunca se ha hecho",
            warning = true,
        )
    }
    val maxAgeMs = if (frequency == "DAILY") {
        2L * 86_400_000L
    } else {
        8L * 86_400_000L
    }
    val stale = nowMs - lastAutoBackupAt > maxAgeMs
    return AutoBackupStatus(
        enabled = true,
        message = "Respaldo automático: " + relativeTime(lastAutoBackupAt, nowMs),
        warning = stale,
    )
}

/** Línea de salud del último intento de respaldo, o null si no hay registro. */
fun backupHealthLine(health: SourceHealth?, nowMs: Long): String? {
    if (health == null) return null
    health.lastError?.let { error ->
        return "Último intento: error · $error"
    }
    health.lastSuccessAt?.let { successAt ->
        return "Último intento: éxito · " + relativeTime(successAt, nowMs)
    }
    health.lastAttemptAt?.let { attemptAt ->
        return "Último intento: " + relativeTime(attemptAt, nowMs)
    }
    return null
}
