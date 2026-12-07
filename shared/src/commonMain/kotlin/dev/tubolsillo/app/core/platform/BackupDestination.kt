package dev.tubolsillo.app.core.platform

/**
 * Carpeta elegida por el usuario donde se escriben los respaldos automáticos.
 * Android: árbol SAF con permiso persistente sobre DocumentFile.
 */
interface BackupDestination {
    suspend fun write(name: String, content: String)
    suspend fun list(): List<String>
    suspend fun delete(name: String)
}

/** El permiso de la carpeta elegida dejó de ser válido (revocado o borrada). */
class BackupPermissionLostException :
    Exception("Se perdió el permiso de la carpeta de respaldo. Elige la carpeta de nuevo.")
