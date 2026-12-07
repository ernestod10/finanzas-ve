package dev.tubolsillo.app.domain.backup

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Nombres y rotación de los respaldos automáticos:
 * `tubolsillo-auto-YYYYMMDD-HHmm.tub`. El nombre ordena en el tiempo, así que
 * los más viejos se pueden borrar solo con ordenar la lista.
 */
object BackupRotation {

    const val DEFAULT_KEEP = 5

    private val NAME_REGEX = Regex("""tubolsillo-auto-\d{8}-\d{4}\.tub""")

    /** Nombre del respaldo para un instante dado. */
    fun nameFor(
        epochMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        val at = kotlinx.datetime.Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
        return buildString {
            append("tubolsillo-auto-")
            append(at.year.toString().padStart(4, '0'))
            append(at.monthNumber.toString().padStart(2, '0'))
            append(at.dayOfMonth.toString().padStart(2, '0'))
            append('-')
            append(at.hour.toString().padStart(2, '0'))
            append(at.minute.toString().padStart(2, '0'))
            append(".tub")
        }
    }

    /**
     * Nombres que sobran para conservar los [keep] respaldos más recientes.
     * Ignora cualquier archivo que no tenga el formato del respaldo automático.
     */
    fun namesToDelete(existing: List<String>, keep: Int = DEFAULT_KEEP): List<String> {
        require(keep >= 0) { "keep no puede ser negativo" }
        val backups = existing.filter(NAME_REGEX::matches).sorted()
        if (backups.size <= keep) return emptyList()
        return backups.take(backups.size - keep)
    }
}
