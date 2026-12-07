package dev.tubolsillo.app.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import dev.tubolsillo.app.domain.ai.LocalModel
import dev.tubolsillo.app.domain.ai.LocalModelCatalog
import dev.tubolsillo.app.domain.ai.LocalModelCrashGuard
import dev.tubolsillo.app.domain.ai.LocalModelManager
import dev.tubolsillo.app.domain.ai.LocalModelSafety
import dev.tubolsillo.app.domain.ai.LocalModelStatus
import dev.tubolsillo.app.domain.ai.ProcessExit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Guarda el modelo `.task` importado por el usuario en el almacenamiento
 * privado de la app y recuerda cuál es. La RAM del teléfono decide qué modelo
 * se recomienda.
 */
class AndroidLocalModelManager(
    private val context: Context,
) : LocalModelManager {

    private val prefs = context.getSharedPreferences("local_model", Context.MODE_PRIVATE)
    /** Distingue el marcador que dejó este proceso del de una sesión anterior. */
    private val sessionId = java.util.UUID.randomUUID().toString()
    private val _state = MutableStateFlow(readState())
    override val state: StateFlow<LocalModelStatus> = _state.asStateFlow()

    /** Carpeta donde el picker deja los `.task`. */
    fun modelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    /** El archivo importado, si sigue existiendo. */
    fun modelFile(): File? = prefs.getString(KEY_PATH, null)
        ?.let(::File)
        ?.takeIf { it.isFile && it.length() > MIN_BYTES }

    /** El modelo local quedó desactivado tras cerrar la app. */
    fun isDisabled(): Boolean = prefs.getBoolean(KEY_DISABLED, false)

    fun disabledReason(): String? = prefs.getString(KEY_DISABLED_REASON, null)

    /**
     * Marca que una carga o generación está en curso. Se usa `commit()` a
     * propósito: si el motor aborta el proceso, el marcador tiene que quedar en
     * disco para detectarlo en el siguiente arranque.
     */
    fun markInFlight(operation: String) {
        prefs.edit()
            .putBoolean(KEY_IN_FLIGHT, true)
            .putString(KEY_IN_FLIGHT_SESSION, sessionId)
            .putString(KEY_IN_FLIGHT_MODEL, prefs.getString(KEY_ID, null))
            .putString(KEY_IN_FLIGHT_OP, operation)
            .putLong(KEY_IN_FLIGHT_AT, System.currentTimeMillis())
            .commit()
    }

    fun clearInFlight() {
        if (!prefs.getBoolean(KEY_IN_FLIGHT, false)) return
        prefs.edit()
            .putBoolean(KEY_IN_FLIGHT, false)
            .remove(KEY_IN_FLIGHT_SESSION)
            .remove(KEY_IN_FLIGHT_MODEL)
            .remove(KEY_IN_FLIGHT_OP)
            .remove(KEY_IN_FLIGHT_AT)
            .commit()
    }

    /**
     * Si la sesión anterior murió durante una inferencia, desactiva el modelo
     * local (sin borrarlo) para que la app no entre en un bucle de cierres.
     * Es barato cuando no hay marcador: no consulta el historial del sistema.
     */
    fun recoverFromCrashIfNeeded() {
        val wasInFlight = prefs.getBoolean(KEY_IN_FLIGHT, false)
        if (!wasInFlight) return
        // Si el marcador lo escribió este mismo proceso, la operación sigue
        // viva: no es una sesión que murió y no hay que tocarla.
        if (prefs.getString(KEY_IN_FLIGHT_SESSION, null) == sessionId) return
        val inFlightAt = prefs.getLong(KEY_IN_FLIGHT_AT, 0L)
        // getHistoricalProcessExitReasons exige Android 11 (API 30).
        val exitsAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val exits = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) readExits() else emptyList()
        val disable = LocalModelCrashGuard.shouldDisable(
            wasInFlight = wasInFlight,
            inFlightAtMillis = inFlightAt,
            exits = exits,
            exitsAvailable = exitsAvailable,
        )
        if (disable) {
            val memory = exits.any {
                it.occurredAtMillis >= inFlightAt && LocalModelCrashGuard.isMemoryReason(it.reason)
            }
            val failures = prefs.getInt(KEY_FAILURES, 0) + 1
            prefs.edit()
                .putBoolean(KEY_DISABLED, true)
                .putInt(KEY_FAILURES, failures)
                .putString(KEY_DISABLED_REASON, if (memory) "falta de memoria" else "error del motor")
                .apply()
        }
        prefs.edit()
            .putBoolean(KEY_IN_FLIGHT, false)
            .remove(KEY_IN_FLIGHT_SESSION)
            .remove(KEY_IN_FLIGHT_MODEL)
            .remove(KEY_IN_FLIGHT_OP)
            .remove(KEY_IN_FLIGHT_AT)
            .commit()
        _state.value = readState()
    }

    /** Memoria que ve el sistema ahora mismo, para decidir si cargar el motor. */
    fun memoryInfo(): ActivityManager.MemoryInfo? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readExits(): List<ProcessExit> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
        return runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 0)
                .map { ProcessExit(it.reason, it.timestamp) }
        }.getOrDefault(emptyList())
    }

    override suspend fun refresh() {
        withContext(Dispatchers.IO) {
            recoverFromCrashIfNeeded()
            _state.value = readState()
        }
    }

    override suspend fun installFromFile(path: String, modelId: String?): Result<Unit> = runCatching {
        val file = File(path)
        require(file.isFile) { "El archivo no existe" }
        require(file.length() > MIN_BYTES) { "El archivo no parece un modelo (menos de 50 MB)" }
        val id = modelId ?: guessModelId(file.name)
        // Un modelo nuevo puede ser más chico: se vuelve a confiar en el local.
        prefs.edit()
            .putString(KEY_PATH, file.absolutePath)
            .putString(KEY_ID, id)
            .putBoolean(KEY_DISABLED, false)
            .putInt(KEY_FAILURES, 0)
            .remove(KEY_DISABLED_REASON)
            .apply()
        _state.value = readState()
    }

    override suspend fun downloadModel(
        model: LocalModel,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Result<Unit> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dir = modelsDir()
        val target = File(dir, model.id + ".task")
        val partial = File(dir, model.id + ".task.part")
        runCatching {
            val connection = (java.net.URL(model.downloadUrl).openConnection() as java.net.HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("Accept", "application/octet-stream")
            }
            try {
                val code = connection.responseCode
                when {
                    code == 401 || code == 403 -> error(
                        "Ese modelo pide iniciar sesión en Hugging Face. Descárgalo en el navegador y usa 'Importar archivo .task'."
                    )
                    code !in 200..299 -> error("La descarga falló (HTTP " + code + ").")
                }
                val total = connection.contentLengthLong
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var downloaded = 0L
                        var lastNotified = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            // Avisar cada 4 MB: suficiente para la barra y barato.
                            if (downloaded - lastNotified >= 4L * 1024 * 1024) {
                                lastNotified = downloaded
                                onProgress(downloaded, total)
                            }
                        }
                    }
                }
                onProgress(partial.length(), partial.length())
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                installFromFile(target.absolutePath, model.id).getOrThrow()
            } finally {
                connection.disconnect()
            }
        }.onFailure {
            partial.delete()
            target.delete()
        }
    }

    override suspend fun remove() {
        prefs.edit()
            .remove(KEY_PATH)
            .remove(KEY_ID)
            .remove(KEY_DISABLED)
            .remove(KEY_DISABLED_REASON)
            .remove(KEY_FAILURES)
            .remove(KEY_IN_FLIGHT)
            .remove(KEY_IN_FLIGHT_SESSION)
            .remove(KEY_IN_FLIGHT_MODEL)
            .remove(KEY_IN_FLIGHT_OP)
            .remove(KEY_IN_FLIGHT_AT)
            .apply()
        modelsDir().listFiles()?.forEach { it.delete() }
        _state.value = readState()
    }

    override suspend fun reenableLocalModel() {
        // No se resetea el contador de fallos: sirve para contar dos cierres.
        prefs.edit()
            .putBoolean(KEY_DISABLED, false)
            .remove(KEY_DISABLED_REASON)
            .apply()
        _state.value = readState()
    }

    private fun readState(): LocalModelStatus {
        val ram = totalRamGb()
        val id = prefs.getString(KEY_ID, null)
        val file = modelFile()
        val model = when {
            file == null -> null
            else -> LocalModelCatalog.byId(id)
                ?: LocalModelCatalog.ALL.firstOrNull { file.name.contains(it.id, ignoreCase = true) }
                ?: LocalModelCatalog.QWEN_0_5B
        }
        return LocalModelStatus(
            totalRamGb = ((ram * 10).toInt()) / 10.0,
            recommended = LocalModelCatalog.recommend(ram),
            installedModel = model,
            installedSizeMb = (((file?.length() ?: 0L) / (1024 * 1024)).toInt()),
            localDisabled = prefs.getBoolean(KEY_DISABLED, false),
            localDisabledReason = prefs.getString(KEY_DISABLED_REASON, null),
            localFailureCount = prefs.getInt(KEY_FAILURES, 0),
        )
    }

    private fun totalRamGb(): Double {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 4.0
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return info.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
    }

    private fun guessModelId(fileName: String): String =
        LocalModelCatalog.ALL.firstOrNull { fileName.contains(it.id, ignoreCase = true) }?.id
            ?: when {
                fileName.contains("gemma", ignoreCase = true) -> LocalModelCatalog.GEMMA_3_1B.id
                fileName.contains("1.5", ignoreCase = true) -> LocalModelCatalog.QWEN_1_5B.id
                else -> LocalModelCatalog.QWEN_0_5B.id
            }

    /** Copia el `.task` elegido en el selector de archivos a la carpeta privada. */
    fun copyIntoModels(open: () -> java.io.InputStream?, name: String?): File? {
        val stream = open() ?: return null
        val safeName = (name ?: "modelo.task").substringAfterLast('/').ifBlank { "modelo.task" }
        val target = File(modelsDir(), if (safeName.endsWith(".task", true)) safeName else "$safeName.task")
        stream.use { input -> target.outputStream().use { input.copyTo(it) } }
        return target.takeIf { it.length() > MIN_BYTES }
    }

    companion object {
        private const val KEY_PATH = "model_path"
        private const val KEY_ID = "model_id"
        private const val KEY_DISABLED = "disabled"
        private const val KEY_DISABLED_REASON = "disabled_reason"
        private const val KEY_FAILURES = "failure_count"
        private const val KEY_IN_FLIGHT = "in_flight"
        private const val KEY_IN_FLIGHT_SESSION = "in_flight_session"
        private const val KEY_IN_FLIGHT_MODEL = "in_flight_model"
        private const val KEY_IN_FLIGHT_OP = "in_flight_operation"
        private const val KEY_IN_FLIGHT_AT = "in_flight_at"

        /** Por debajo de esto no es un modelo (evita registrar un archivo equivocado). */
        private const val MIN_BYTES = 50L * 1024 * 1024
    }
}
