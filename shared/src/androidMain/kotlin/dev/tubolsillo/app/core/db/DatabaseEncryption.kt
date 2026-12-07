package dev.tubolsillo.app.core.db

import android.util.Base64
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import java.io.File

/**
 * Cifra una base SQLite existente con SQLCipher.
 *
 * La receta es la oficial: abrir el archivo sin contraseña (SQLCipher sin clave
 * se comporta como SQLite), exportar a un archivo nuevo con `sqlcipher_export`
 * y reemplazar el original sólo si la copia valida (misma `user_version` y
 * mismas filas en todas las tablas). Ante cualquier error el archivo original
 * queda intacto.
 */
object DatabaseEncryption {

    private const val NATIVE_LIBRARY = "sqlcipher"
    private const val KEY_BYTES = 32
    private const val SIDECAR_WAL = "-wal"
    private const val SIDECAR_SHM = "-shm"
    private const val SIDECAR_JOURNAL = "-journal"

    fun isPlaintext(dbFile: File): Boolean {
        if (!dbFile.isFile || dbFile.length() < SQLITE_PLAINTEXT_HEADER.size) return false
        val header = ByteArray(SQLITE_PLAINTEXT_HEADER.size)
        val read = dbFile.inputStream().use { it.read(header) }
        return read == header.size && hasPlaintextSqliteHeader(header)
    }

    /** Clave de 32 bytes aleatoria, una única vez por instalación. */
    fun newKey(): ByteArray = ByteArray(KEY_BYTES).also {
        java.security.SecureRandom().nextBytes(it)
    }

    /**
     * SQLCipher recibe una passphrase de texto. Se usa el Base64 de los 32
     * bytes tanto al exportar (ATTACH ... KEY) como al abrir con el driver, así
     * el archivo exportado y la app derivan exactamente la misma clave.
     */
    fun passphrase(key: ByteArray): ByteArray =
        Base64.encodeToString(key, Base64.NO_WRAP).toByteArray(Charsets.UTF_8)

    fun ensureNativeLoaded() {
        System.loadLibrary(NATIVE_LIBRARY)
    }

    /** Driver de Room para las conexiones cifradas. */
    fun driver(key: ByteArray): SQLCipherDriver =
        SQLCipherDriver(passphrase(key), null, null, false)

    /**
     * SQLCipher sin contraseña se comporta como SQLite: sirve para abrir la
     * base plana sin cargar en el proceso una segunda librería SQLite.
     */
    fun plaintextDriver(): SQLCipherDriver =
        SQLCipherDriver(ByteArray(0), null, null, false)

    /**
     * Migra `dbFile` (sin cifrar) a SQLCipher en el mismo path. Devuelve true
     * sólo si el archivo final abre con la clave y tiene los mismos datos.
     *
     * No se puede probar en la JVM: SQLCipher trae binarios Android. La
     * verificación de esta función vive en el test instrumentado de :app.
     */
    fun migratePlaintextToEncrypted(dbFile: File, key: ByteArray): Boolean {
        if (!isPlaintext(dbFile)) return false
        ensureNativeLoaded()

        val directory = dbFile.parentFile ?: return false
        val temp = File(directory, dbFile.name + ".enc.tmp")
        val backup = File(directory, dbFile.name + ".bak")
        temp.delete()

        return try {
            val sourceSnapshot = snapshotPlaintext(dbFile) ?: return false
            backup.delete()

            exportPlaintext(dbFile, temp, key, sourceSnapshot.userVersion)
            val encryptedSnapshot = snapshotEncrypted(temp, key)
            if (encryptedSnapshot == null || !encryptedSnapshot.matches(sourceSnapshot)) {
                return failWithRollback(dbFile, backup, temp)
            }

            // Los -wal/-shm del archivo plano no deben sobrevivir al reemplazo:
            // SQLite intentaría aplicarlos sobre la base cifrada.
            deleteSidecars(dbFile)
            deleteSidecars(temp)
            // Intercambio atómico: el original pasa a .bak y el temporal ocupa
            // su lugar. Si el segundo rename falla, se restaura el original.
            if (!dbFile.renameTo(backup) || !temp.renameTo(dbFile)) {
                return failWithRollback(dbFile, backup, temp)
            }

            val finalSnapshot = snapshotEncrypted(dbFile, key)
            if (finalSnapshot == null || !finalSnapshot.matches(sourceSnapshot)) {
                // La copia de seguridad todavía está intacta: se restaura.
                dbFile.delete()
                backup.renameTo(dbFile)
                false
            } else {
                backup.delete()
                true
            }
        } catch (_: Throwable) {
            runCatching {
                if (!dbFile.exists() && backup.exists()) backup.renameTo(dbFile)
            }
            temp.delete()
            false
        }
    }

    private fun snapshotPlaintext(dbFile: File): DatabaseSnapshot? = runCatching {
        plaintextDriver().open(dbFile.absolutePath).use { connection ->
            // Vacía el WAL antes de copiar el archivo para que el respaldo y la
            // exportación vean exactamente los mismos datos confirmados.
            connection.prepare("PRAGMA wal_checkpoint(TRUNCATE)").use { it.step() }
            // Si el archivo plano ya está dañado no se migra nada.
            if (!isDatabaseIntegrityOk(connection)) return@use null
            readDatabaseSnapshot(connection)
        }
    }.getOrNull()

    private fun exportPlaintext(dbFile: File, target: File, key: ByteArray, userVersion: Int) {
        // ATTACH hereda los flags de la conexión principal. Sin CREATE el
        // archivo de destino todavía no existe y ATTACH falla con ENOENT; hay
        // que abrir con CREATE_IF_NECESSARY aunque el archivo origen exista.
        val database = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            ByteArray(0),
            null as SQLiteDatabase.CursorFactory?,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY,
            null as DatabaseErrorHandler?,
            null,
        )
        try {
            val passphrase = passphrase(key).toString(Charsets.UTF_8)
            database.rawExecSQL(
                "ATTACH DATABASE '${escapeSql(target.absolutePath)}' AS encrypted " +
                    "KEY '${escapeSql(passphrase)}'"
            )
            try {
                database.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                database.rawExecSQL("PRAGMA encrypted.user_version = $userVersion")
            } finally {
                database.rawExecSQL("DETACH DATABASE encrypted")
            }
        } finally {
            database.close()
        }
    }

    private fun snapshotEncrypted(dbFile: File, key: ByteArray): DatabaseSnapshot? {
        if (!dbFile.isFile || dbFile.length() == 0L) return null
        return runCatching {
            driver(key).open(dbFile.absolutePath).use { connection ->
                if (!isDatabaseIntegrityOk(connection)) return@use null
                readDatabaseSnapshot(connection)
            }
        }.getOrNull()
    }

    private fun failWithRollback(dbFile: File, backup: File, temp: File): Boolean {
        runCatching {
            if (!dbFile.exists() && backup.exists()) backup.renameTo(dbFile)
        }
        temp.delete()
        return false
    }

    private fun deleteSidecars(dbFile: File) {
        File(dbFile.absolutePath + SIDECAR_WAL).delete()
        File(dbFile.absolutePath + SIDECAR_SHM).delete()
        File(dbFile.absolutePath + SIDECAR_JOURNAL).delete()
    }

    private fun escapeSql(value: String): String = value.replace("'", "''")
}
