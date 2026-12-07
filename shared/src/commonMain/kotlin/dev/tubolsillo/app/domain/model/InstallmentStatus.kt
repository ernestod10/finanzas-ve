package dev.tubolsillo.app.domain.model

/**
 * Estado de una cuota BNPL. La columna sigue siendo un String en la base
 * (sin migración); este enum es la única fuente de las claves.
 */
enum class InstallmentStatus(val key: String) {
    PENDING("PENDING"),
    PAID("PAID"),
    SKIPPED("SKIPPED");

    companion object {
        fun fromKey(key: String?): InstallmentStatus =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: PENDING
    }
}
