package dev.tubolsillo.app.core.db

/** Estado del cifrado de la base local, para mostrarlo sin datos sensibles. */
enum class DatabaseProtection {
    ENCRYPTED,
    PENDING,
    BLOCKED,
}

data class DatabaseSecurityState(
    val protection: DatabaseProtection,
    val message: String? = null,
)

/**
 * Consulta el estado del cifrado para la pantalla de salud. La implementación
 * Android lo lee de un archivo de preferencias privado; nunca expone la clave.
 */
interface DatabaseSecurityStatus {
    fun read(): DatabaseSecurityState
}
