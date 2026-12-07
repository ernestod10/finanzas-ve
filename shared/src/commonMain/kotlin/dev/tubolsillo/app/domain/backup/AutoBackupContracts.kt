package dev.tubolsillo.app.domain.backup

import dev.tubolsillo.app.core.crypto.BackupCipher

/** Fuente del JSON completo para el respaldo automático. */
interface AutoBackupExporter {
    suspend fun exportJson(): String
}

/** Cifra el JSON con la contraseña del respaldo. */
interface AutoBackupEncryptor {
    fun encrypt(json: String, password: String): String
}

/** Ajustes que el respaldo automático necesita actualizar al terminar. */
interface AutoBackupSettings {
    suspend fun setLastAutoBackupAt(epochMs: Long)
}

/** Implementación real: AES-256-GCM del respaldo cifrado existente. */
object BackupCipherEncryptor : AutoBackupEncryptor {
    override fun encrypt(json: String, password: String): String =
        BackupCipher.encrypt(json, password)
}

/** Resultado que la UI muestra por snackbar. */
data class AutoBackupOutcome(
    val success: Boolean,
    val message: String,
    val needsFolderPermission: Boolean = false,
)
