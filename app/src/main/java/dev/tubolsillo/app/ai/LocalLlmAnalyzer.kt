package dev.tubolsillo.app.ai

import android.content.Context
import android.os.SystemClock
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import dev.tubolsillo.app.domain.ai.AiPrompts
import dev.tubolsillo.app.domain.ai.AiResponseParser
import dev.tubolsillo.app.domain.ai.AnalyzerAvailability
import dev.tubolsillo.app.domain.ai.CaptureAnalyzer
import dev.tubolsillo.app.domain.ai.CaptureReading
import dev.tubolsillo.app.domain.ai.CsvColumnMapping
import dev.tubolsillo.app.domain.ai.CsvMappingParser
import dev.tubolsillo.app.domain.ai.LocalModelSafety
import dev.tubolsillo.app.domain.ai.SearchFilter
import dev.tubolsillo.app.domain.ai.SearchQueryParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lector con un modelo `.task` que el usuario importó (LiteRT + MediaPipe).
 *
 * Es el camino alternativo a Gemini Nano: mismos prompts y mismo contrato, así
 * el resto de la app no sabe cuál de los dos respondió. Cargar el modelo ocupa
 * cientos de MB y tarda unos segundos; se mantiene en memoria y se recarga solo
 * si cambia el archivo.
 *
 * Todas las operaciones del motor (cargar, generar y liberar) pasan por el mismo
 * [lock]: MediaPipe no soporta dos `generateResponse` a la vez y un `close()`
 * en medio de una generación aborta el proceso de forma nativa (no hay
 * excepción que atrapar).
 */
class LocalLlmAnalyzer(
    private val context: Context,
    private val manager: AndroidLocalModelManager,
) : CaptureAnalyzer {

    private val lock = Mutex()
    private var engine: LlmInference? = null
    private var loadedPath: String? = null
    private var lastError: String? = null
    private var lastUsedAt = 0L
    private var idleJob: Job? = null
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override suspend fun availability(): AnalyzerAvailability = withContext(Dispatchers.IO) {
        manager.recoverFromCrashIfNeeded()
        if (!manager.isDisabled() && manager.modelFile() != null) {
            AnalyzerAvailability.AVAILABLE
        } else {
            AnalyzerAvailability.UNAVAILABLE
        }
    }

    override suspend fun statusDetail(): String? = withContext(Dispatchers.IO) {
        manager.recoverFromCrashIfNeeded()
        when {
            manager.isDisabled() ->
                "El modelo local está desactivado (" +
                    (manager.disabledReason() ?: "error del motor") + ")."
            lastError != null -> lastError
            else -> manager.modelFile()?.let { "Modelo local: " + it.name }
                ?: "Sin modelo local importado."
        }
    }

    override suspend fun ensureModel(onProgress: (Long, Long) -> Unit): Boolean = model() != null

    private suspend fun model(): LlmInference? = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = manager.modelFile() ?: return@withLock null
            loadLocked(file)
        }
    }

    /**
     * Requiere tener [lock] tomado y estar fuera del hilo principal. Reutiliza el
     * motor si el archivo no cambió.
     */
    private fun loadLocked(file: File): LlmInference? {
        // Nunca cargar si la sesión anterior murió generando: el aviso de
        // Ajustes ya puede estar disponible y evita el bucle de cierres.
        manager.recoverFromCrashIfNeeded()
        if (manager.isDisabled()) {
            lastError = "El modelo local está desactivado. Vuelve a activarlo en Ajustes."
            return null
        }
        engine?.let { if (loadedPath == file.absolutePath) return it }
        closeLocked()

        // La memoria nativa no la cubre `largeHeap`: si no hay lugar para el
        // archivo y su caché, se evita cargar y se explica en vez de morir.
        manager.memoryInfo()?.let { memory ->
            if (!LocalModelSafety.canLoadModel(memory.availMem, file.length(), memory.lowMemory)) {
                val requiredMb = (LocalModelSafety.requiredLoadBytes(file.length()) + (1024 * 1024 - 1)) /
                    (1024 * 1024)
                lastError = "No hay memoria libre para cargar el modelo (necesita unos " +
                    requiredMb + " MB). Cierra otras apps o usa un modelo más chico."
                return null
            }
        }

        val maxTokens = LocalModelSafety.maxTokensFor(file.name)
        val created = try {
            manager.markInFlight("cargar")
            val backends = if (preferGpu()) {
                listOf(LlmInference.Backend.GPU, LlmInference.Backend.CPU)
            } else {
                listOf(LlmInference.Backend.CPU)
            }
            var attempt: LlmInference? = null
            var lastFailure: Throwable? = null
            for (backend in backends) {
                try {
                    attempt = create(file.absolutePath, backend, maxTokens)
                    break
                } catch (t: Throwable) {
                    rethrowIfCancellation(t)
                    lastFailure = t
                }
            }
            if (attempt == null) {
                lastError = "No se pudo cargar el modelo: " + describe(lastFailure)
            }
            attempt
        } catch (t: Throwable) {
            rethrowIfCancellation(t)
            lastError = "No se pudo cargar el modelo: " + describe(t)
            null
        } finally {
            manager.clearInFlight()
        }

        engine = created
        loadedPath = if (created != null) file.absolutePath else null
        if (created != null) lastError = null
        return created
    }

    private fun closeLocked() {
        engine?.let { runCatching { it.close() } }
        engine = null
        loadedPath = null
    }

    /** GPU solo si el usuario lo pidió: en varios Snapdragon el backend GPU mata el proceso. */
    private fun preferGpu(): Boolean =
        context.getSharedPreferences("local_model", Context.MODE_PRIVATE)
            .getBoolean("prefer_gpu", false)

    private fun create(
        path: String,
        backend: LlmInference.Backend,
        maxTokens: Int,
    ): LlmInference {
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(path)
            .setMaxTokens(maxTokens)
            .setMaxTopK(40)
            .setPreferredBackend(backend)
            .build()
        return LlmInference.createFromOptions(context, options)
    }

    /**
     * Libera el modelo si pasa un rato sin usarse. Cargado ocupa entre 500 MB
     * y 1,5 GB: en segundo plano no tiene por qué seguir residente. El cierre
     * toma el mismo [lock], así que nunca interrumpe una generación; si hubo
     * una justo antes, se reprograma en vez de cerrar.
     */
    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        idleJob = idleScope.launch {
            delay(IDLE_RELEASE_MS)
            withContext(Dispatchers.IO) {
                lock.withLock {
                    if (engine == null) return@withLock
                    val idleFor = SystemClock.elapsedRealtime() - lastUsedAt
                    if (idleFor < IDLE_RELEASE_MS) return@withLock
                    closeLocked()
                    android.util.Log.d("LocalLlm", "modelo liberado por inactividad")
                }
            }
        }
    }

    private suspend fun generate(prompt: String): String? = withContext(Dispatchers.IO) {
        try {
            lock.withLock {
                val file = manager.modelFile() ?: return@withLock null
                val model = loadLocked(file) ?: return@withLock null
                val maxTokens = LocalModelSafety.maxTokensFor(file.name)
                val fitted = fitPrompt(model, prompt, LocalModelSafety.inputBudget(maxTokens))
                    ?: return@withLock null

                manager.markInFlight("generar")
                try {
                    val response = model.generateResponse(fitted)
                    lastError = null
                    lastUsedAt = SystemClock.elapsedRealtime()
                    response.takeIf { it.isNotBlank() }
                } catch (t: Throwable) {
                    rethrowIfCancellation(t)
                    lastError = "El modelo no pudo responder: " + describe(t)
                    android.util.Log.w("LocalLlm", "generate falló", t)
                    null
                } finally {
                    lastUsedAt = SystemClock.elapsedRealtime()
                    manager.clearInFlight()
                    scheduleIdleRelease()
                }
            }
        } catch (t: Throwable) {
            rethrowIfCancellation(t)
            lastError = "El modelo no pudo responder: " + describe(t)
            android.util.Log.w("LocalLlm", "generate falló", t)
            null
        }
    }

    /**
     * MediaPipe cuenta entrada y salida en el mismo `maxTokens`. Se mide con el
     * tokenizador del modelo y, si el prompt no entra dejando margen para la
     * respuesta, se recorta por el medio (instrucciones al inicio, datos al
     * final); si ni así entra, se rechaza sin llamar al motor.
     */
    private fun fitPrompt(model: LlmInference, prompt: String, inputBudget: Int): String? {
        val promptTokens = try {
            model.sizeInTokens(prompt)
        } catch (t: Throwable) {
            rethrowIfCancellation(t)
            lastError = "No se pudo medir el texto para el modelo: " + describe(t)
            return null
        }
        if (promptTokens <= inputBudget) return prompt

        var maxChars = (prompt.length.toDouble() * inputBudget / promptTokens)
            .toInt()
            .coerceAtLeast(64)
        repeat(6) {
            val candidate = truncateMiddle(prompt, maxChars)
            val tokens = try {
                model.sizeInTokens(candidate)
            } catch (t: Throwable) {
                rethrowIfCancellation(t)
                return null
            }
            if (tokens <= inputBudget) return candidate
            maxChars = (maxChars * 0.85).toInt()
            if (maxChars < 64) {
                lastError = "El texto es demasiado largo para el modelo local. " +
                    "Acórtalo o usa un modelo más grande."
                return null
            }
        }
        lastError = "El texto es demasiado largo para el modelo local. " +
            "Acórtalo o usa un modelo más grande."
        return null
    }

    private fun truncateMiddle(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val head = (maxChars * 0.4).toInt()
        val tail = (maxChars - head).coerceAtLeast(0)
        return text.take(head) + "\n...\n" + text.takeLast(tail)
    }

    private fun describe(t: Throwable?): String =
        t?.let { it.message ?: it.javaClass.simpleName } ?: "error desconocido"

    private fun rethrowIfCancellation(t: Throwable) {
        if (t is CancellationException) throw t
    }

    override suspend fun analyze(rawText: String, categories: List<String>): CaptureReading? =
        generate(AiPrompts.capture(rawText, categories))?.let(AiResponseParser::reading)

    override suspend fun interpretEntry(text: String): CaptureReading? =
        generate(AiPrompts.entry(text))?.let(AiResponseParser::reading)

    override suspend fun summarize(instructions: String): String? =
        generate(instructions)?.trim()?.takeIf { it.isNotBlank() }

    override suspend fun parseSearch(text: String, categories: List<String>): SearchFilter? =
        SearchQueryParser.parse(generate(AiPrompts.search(text, categories)), categories)

    override suspend fun classifyBatch(
        descriptions: List<String>,
        categories: List<String>,
    ): List<String?> {
        if (descriptions.isEmpty()) return emptyList()
        val raw = generate(AiPrompts.classify(descriptions, categories))
        val map = dev.tubolsillo.app.domain.ai.ClassificationParser.parse(raw, descriptions.size, categories)
        return List(descriptions.size) { map[it] }
    }

    override suspend fun mapCsvColumns(
        header: List<String>,
        sampleRows: List<String>,
    ): CsvColumnMapping? = CsvMappingParser.parse(generate(AiPrompts.csvMapping(header, sampleRows)), header.size)

    private companion object {
        /** Tras este tiempo sin usarse, el modelo se descarga de la RAM. */
        const val IDLE_RELEASE_MS = 5 * 60 * 1000L
    }
}
