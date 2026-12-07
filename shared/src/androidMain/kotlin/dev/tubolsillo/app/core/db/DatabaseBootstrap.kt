package dev.tubolsillo.app.core.db

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.tubolsillo.app.core.crypto.AndroidSecretStore
import dev.tubolsillo.app.core.crypto.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Resultado de preparar el cifrado antes de que Room abra la base. */
sealed interface DatabaseStartup {
    data class Ready(val driver: SQLiteDriver) : DatabaseStartup
    data class Blocked(val message: String) : DatabaseStartup
}

class DatabaseKeyUnavailableException(message: String) : IllegalStateException(message)

/**
 * Decide con qué driver abre Room y, en la primera actualización, cifra la
 * base existente.
 *
 * [start] lanza el trabajo en [Dispatchers.IO] desde `TubolsilloApp.onCreate` y
 * devuelve un [Deferred]. Nadie abre la base antes de que ese deferred termine:
 * la UI muestra una pantalla de carga y el builder de Room espera el resultado.
 * Si algo falla, la base original queda intacta, se sigue sin cifrar y se
 * reintenta al próximo arranque.
 */
object DatabaseBootstrap {

    private const val TAG = "TuBolsilloDb"
    private const val DB_NAME = "tubolsillo.db"
    private const val KEY_SIZE = 32

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cached: DatabaseStartup? = null

    @Volatile
    private var deferred: Deferred<DatabaseStartup>? = null

    /** Arranca la preparación una sola vez; nunca bloquea al llamador. */
    fun start(context: Context): Deferred<DatabaseStartup> {
        deferred?.let { return it }
        return synchronized(this) {
            deferred ?: scope.async {
                runPrepare(context.applicationContext).also { cached = it }
            }.also { deferred = it }
        }
    }

    /** Espera la preparación desde una corrutina (nunca bloquea un hilo). */
    suspend fun await(context: Context): DatabaseStartup =
        cached ?: start(context).await()

    /**
     * Para el builder síncrono de Room. Normalmente el deferred ya terminó
     * porque la UI no compone la app hasta que [await] resuelve; si no, se
     * bloquea el hilo que construye la base (debe ser uno de fondo).
     */
    fun awaitBlocking(context: Context): DatabaseStartup =
        cached ?: runBlocking { await(context) }

    /** Reintento manual desde la pantalla de recuperación. */
    suspend fun retry(context: Context): DatabaseStartup {
        val next = synchronized(this) {
            cached = null
            scope.async {
                runPrepare(context.applicationContext).also { cached = it }
            }.also { deferred = it }
        }
        return next.await()
    }

    /**
     * Deja a un lado la base ilegible (sin borrarla), genera una clave nueva y
     * prepara una base nueva. No hace nada más: el llamador decide si importa
     * un respaldo o empieza vacío.
     */
    suspend fun resetForRecovery(context: Context): DatabaseStartup {
        val app = context.applicationContext
        return withContext(Dispatchers.IO) {
            val dbFile = app.getDatabasePath(DB_NAME)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
            moveUnreadable(dbFile, stamp)
            // Si el Keystore falla, se sigue con la clave existente o sin
            // cifrado (prepare lo marca como pendiente); la base movida queda
            // en .unreadable y no se borra.
            runCatching {
                AndroidSecretStore(app).saveDatabaseKey(DatabaseEncryption.newKey())
            }.onFailure {
                Log.e(TAG, "No se pudo guardar la clave nueva de la base", it)
            }
            retry(app)
        }
    }

    /**
     * Hoy no existe un proceso `:llm`; el chequeo queda preventivo para cuando
     * el modelo local se ejecute en un proceso aparte y no deba abrir la base.
     */
    fun isLlmProcess(context: Context): Boolean {
        val name = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            android.app.Application.getProcessName()
        } else {
            val pid = android.os.Process.myPid()
            context.getSystemService(android.app.ActivityManager::class.java)
                ?.runningAppProcesses
                ?.firstOrNull { it.pid == pid }
                ?.processName
        }
        return name?.endsWith(":llm") == true
    }

    private fun runPrepare(context: Context): DatabaseStartup =
        runCatching { prepare(context) }
            .getOrElse {
                Log.e(TAG, "Fallo inesperado preparando la base", it)
                DatabaseStartup.Blocked(UNEXPECTED_ERROR)
            }

    private fun prepare(context: Context): DatabaseStartup {
        val startedAt = SystemClock.elapsedRealtime()
        val dbFile = context.getDatabasePath(DB_NAME)
        val security = DatabaseSecurityStore(context)
        val secretStore = AndroidSecretStore(context)

        val nativeLoaded = runCatching { DatabaseEncryption.ensureNativeLoaded() }
            .onFailure { Log.e(TAG, "No se pudo cargar la librería de SQLCipher", it) }
            .isSuccess

        // Un cierre a mitad del reemplazo deja el original en .bak: se
        // restaura antes de clasificar el archivo.
        recoverInterruptedSwap(dbFile)

        val hasData = dbFile.exists() && dbFile.length() > 0
        val plaintext = hasData && DatabaseEncryption.isPlaintext(dbFile)

        val result = when {
            !hasData -> {
                val key = newOrExistingKey(secretStore)
                if (key == null || !nativeLoaded) {
                    security.markPending(if (key == null) KEY_ERROR else NATIVE_ERROR)
                    DatabaseStartup.Ready(plaintextFallback(nativeLoaded))
                } else {
                    security.markEncrypted()
                    DatabaseStartup.Ready(DatabaseEncryption.driver(key))
                }
            }

            plaintext -> {
                val key = newOrExistingKey(secretStore)
                if (key == null || !nativeLoaded) {
                    security.markPending(if (key == null) KEY_ERROR else NATIVE_ERROR)
                    DatabaseStartup.Ready(plaintextFallback(nativeLoaded))
                } else {
                    val migrated = runCatching {
                        DatabaseEncryption.migratePlaintextToEncrypted(dbFile, key)
                    }.getOrElse {
                        Log.e(TAG, "Falló la migración a SQLCipher", it)
                        false
                    }
                    if (migrated) {
                        security.markEncrypted()
                        DatabaseStartup.Ready(DatabaseEncryption.driver(key))
                    } else {
                        security.markPending(MIGRATION_ERROR)
                        DatabaseStartup.Ready(plaintextFallback(nativeLoaded = true))
                    }
                }
            }

            else -> {
                val key = existingKey(secretStore)
                if (key == null || !nativeLoaded) {
                    security.markBlocked(BLOCKED_ERROR)
                    DatabaseStartup.Blocked(BLOCKED_ERROR)
                } else if (!canReadEncrypted(dbFile, key)) {
                    security.markBlocked(BLOCKED_ERROR)
                    DatabaseStartup.Blocked(BLOCKED_ERROR)
                } else {
                    cleanStaleFiles(dbFile)
                    security.markEncrypted()
                    DatabaseStartup.Ready(DatabaseEncryption.driver(key))
                }
            }
        }

        Log.i(
            TAG,
            "Base preparada (${dbFile.name}): ${result.javaClass.simpleName} en " +
                "${SystemClock.elapsedRealtime() - startedAt} ms",
        )
        return result
    }

    /** Abre con la clave y comprueba que el esquema se puede leer. */
    private fun canReadEncrypted(dbFile: File, key: ByteArray): Boolean = runCatching {
        DatabaseEncryption.driver(key).open(dbFile.absolutePath).use { connection ->
            connection.prepare("SELECT count(*) FROM sqlite_master").use { it.step() }
        }
    }.isSuccess

    /**
     * Sin cifrado se sigue usando SQLCipher sin contraseña cuando su librería
     * cargó, para no abrir dos SQLite nativos en el mismo proceso.
     */
    private fun plaintextFallback(nativeLoaded: Boolean): SQLiteDriver =
        if (nativeLoaded) DatabaseEncryption.plaintextDriver() else BundledSQLiteDriver()

    private fun newOrExistingKey(secretStore: SecretStore): ByteArray? = runCatching {
        val existing = secretStore.databaseKey()
        if (existing != null && existing.size == KEY_SIZE) {
            existing
        } else {
            DatabaseEncryption.newKey().also { secretStore.saveDatabaseKey(it) }
        }
    }.onFailure {
        Log.e(TAG, "No se pudo obtener o crear la clave de la base", it)
    }.getOrNull()

    private fun existingKey(secretStore: SecretStore): ByteArray? = runCatching {
        secretStore.databaseKey()?.takeIf { it.size == KEY_SIZE }
    }.onFailure {
        Log.e(TAG, "No se pudo leer la clave de la base", it)
    }.getOrNull()

    private fun recoverInterruptedSwap(dbFile: File) {
        val backup = File(dbFile.parentFile, dbFile.name + ".bak")
        if (!dbFile.exists() && backup.exists()) {
            if (!moveFile(backup, dbFile)) {
                Log.e(TAG, "No se pudo restaurar la base desde .bak")
            }
        }
    }

    private fun moveUnreadable(dbFile: File, stamp: String) {
        val parent = dbFile.parentFile ?: return
        val suffix = ".unreadable-$stamp"
        listOf(
            dbFile,
            File(dbFile.absolutePath + "-wal"),
            File(dbFile.absolutePath + "-shm"),
            File(dbFile.absolutePath + "-journal"),
            File(dbFile.absolutePath + ".bak"),
            File(dbFile.absolutePath + ".enc.tmp"),
        ).forEach { source ->
            if (!source.exists()) return@forEach
            val target = File(parent, source.name + suffix)
            if (!moveFile(source, target)) {
                throw IllegalStateException(
                    "No se pudo mover ${source.name} a ${target.name}; no se borró nada."
                )
            }
        }
    }

    /**
     * Rename atómico cuando el sistema lo permite; si no, copia con fsync y
     * rename por un temporal en el mismo directorio.
     */
    private fun moveFile(source: File, target: File): Boolean {
        if (!source.exists()) return true
        target.parentFile?.mkdirs()
        target.delete()
        if (source.renameTo(target)) return true
        val tmp = File(target.parentFile, target.name + ".move.tmp")
        return runCatching {
            tmp.delete()
            FileInputStream(source).use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                false
            } else {
                source.delete()
                true
            }
        }.getOrElse {
            tmp.delete()
            Log.e(TAG, "No se pudo mover ${source.name} a ${target.name}", it)
            false
        }
    }

    private fun cleanStaleFiles(dbFile: File) {
        File(dbFile.parentFile, dbFile.name + ".bak").delete()
        val temp = File(dbFile.parentFile, dbFile.name + ".enc.tmp")
        temp.delete()
        File(temp.absolutePath + "-wal").delete()
        File(temp.absolutePath + "-shm").delete()
        File(temp.absolutePath + "-journal").delete()
    }

    /** Mensajes visibles al usuario, en español neutro y sin detalles técnicos. */
    private const val KEY_ERROR =
        "No se pudo crear la clave de cifrado. Tus datos siguen guardados; " +
            "se reintentará al volver a abrir la app."
    private const val MIGRATION_ERROR =
        "No se pudo cifrar la base de datos. Tus datos siguen guardados sin " +
            "cifrar; se reintentará al volver a abrir la app."
    private const val NATIVE_ERROR =
        "No se pudo activar el cifrado de la base de datos. Tus datos siguen " +
            "guardados sin cifrar; se reintentará al volver a abrir la app."
    private const val BLOCKED_ERROR =
        "No se pudo acceder a la clave de la base de datos. Tus datos no se " +
            "borraron; reintenta o restaura un respaldo."
    private const val UNEXPECTED_ERROR =
        "No se pudo preparar la base de datos. Tus datos no se borraron; reintenta."
}
