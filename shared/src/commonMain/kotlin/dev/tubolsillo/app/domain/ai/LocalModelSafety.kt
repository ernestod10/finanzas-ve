package dev.tubolsillo.app.domain.ai

/**
 * Reglas puras para usar el modelo local sin que se lleve la app por delante.
 * No dependen de Android, así que se pueden probar en la JVM.
 */
object LocalModelSafety {

    /** Tokens que se dejan libres para la respuesta del modelo. */
    const val OUTPUT_RESERVE_TOKENS = 256

    /** Tope cuando el archivo no declara su ventana de contexto. */
    const val DEFAULT_MAX_TOKENS = 1024

    /** Más contexto que esto no entra cómodo en un teléfono de 8 GB. */
    const val ABSOLUTE_MAX_TOKENS = 2048

    private val contextPattern = Regex("ekv(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * MediaPipe cuenta entrada + salida en el mismo `maxTokens`.
     * Los `.task` de LiteRT declaran su ventana en el nombre (`..._ekv1280.task`);
     * pedirle al motor más de esa ventana lo obliga a reservar una caché que el
     * modelo no trae y puede abortar el proceso. Se usa lo declarado, con topes.
     */
    fun maxTokensFor(fileName: String?): Int {
        val declared = contextPattern.find(fileName.orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?: return DEFAULT_MAX_TOKENS
        return declared.coerceIn(512, ABSOLUTE_MAX_TOKENS)
    }

    /** Tokens de entrada permitidos conservando el margen de salida. */
    fun inputBudget(maxTokens: Int, outputReserve: Int = OUTPUT_RESERVE_TOKENS): Int =
        (maxTokens - outputReserve).coerceAtLeast(256)

    /** true si el prompt entra dejando margen para la respuesta. */
    fun fits(promptTokens: Int, maxTokens: Int, outputReserve: Int = OUTPUT_RESERVE_TOKENS): Boolean =
        promptTokens in 0..inputBudget(maxTokens, outputReserve)

    /**
     * Memoria que necesita el proceso para cargar [modelFileBytes]. El motor
     * suma pesos, caché KV y copias temporales: 1,5 veces el archivo más un
     * margen fijo para que el sistema no tenga que matar la app.
     */
    fun requiredLoadBytes(
        modelFileBytes: Long,
        factor: Double = 1.5,
        headroomBytes: Long = 256L * 1024 * 1024,
    ): Long = (modelFileBytes * factor).toLong() + headroomBytes

    fun canLoadModel(
        availableBytes: Long,
        modelFileBytes: Long,
        lowMemory: Boolean,
        factor: Double = 1.5,
        headroomBytes: Long = 256L * 1024 * 1024,
    ): Boolean {
        if (lowMemory || availableBytes <= 0L || modelFileBytes <= 0L) return false
        return availableBytes >= requiredLoadBytes(modelFileBytes, factor, headroomBytes)
    }
}

/** Un cierre previo del proceso, ya traducido desde `ApplicationExitInfo`. */
data class ProcessExit(
    val reason: Int,
    val occurredAtMillis: Long,
)

/**
 * Decide si el modelo local fue lo que cerró la app. Los códigos son los de
 * `android.app.ApplicationExitInfo` (API 30+), copiados para no depender de
 * Android desde commonMain.
 */
object LocalModelCrashGuard {

    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    /** Cierre pedido por el usuario o por la propia app (ApplicationExitInfo). */
    const val REASON_EXIT_SELF = 1
    const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11

    fun isCrashReason(reason: Int): Boolean =
        reason == REASON_LOW_MEMORY || reason == REASON_CRASH || reason == REASON_CRASH_NATIVE

    fun isMemoryReason(reason: Int): Boolean = reason == REASON_LOW_MEMORY

    fun isCleanReason(reason: Int): Boolean =
        reason == REASON_EXIT_SELF ||
            reason == REASON_USER_REQUESTED ||
            reason == REASON_USER_STOPPED

    /**
     * @param wasInFlight quedó el marcador que se escribe antes de cargar o generar.
     * @param inFlightAtMillis cuándo se escribió ese marcador.
     * @param exits cierres previos del proceso (vacío si la API no está).
     * @param exitsAvailable false en Android 10 o anterior.
     */
    fun shouldDisable(
        wasInFlight: Boolean,
        inFlightAtMillis: Long,
        exits: List<ProcessExit>,
        exitsAvailable: Boolean,
    ): Boolean {
        if (!wasInFlight) return false
        // Sin historial no se puede distinguir un cierre normal de un abort:
        // ante la duda se desactiva una vez para no repetir el bucle.
        if (!exitsAvailable) return true
        val recent = exits.filter { it.occurredAtMillis >= inFlightAtMillis }
        if (recent.any { isCrashReason(it.reason) }) return true
        // Si el usuario cerró la app a mano, no es culpa del modelo: se limpia
        // el marcador sin desactivarlo.
        if (recent.any { isCleanReason(it.reason) }) return false
        // Quedó el marcador y el sistema no publicó un motivo reconocible: se
        // desactiva una vez para evitar el bucle de cierres.
        return true
    }
}
