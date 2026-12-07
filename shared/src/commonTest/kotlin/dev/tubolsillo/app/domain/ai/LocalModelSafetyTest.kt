package dev.tubolsillo.app.domain.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reglas que evitan que el modelo local desborde tokens o cierre la app. */
class LocalModelSafetyTest {

    // --- Ventana de contexto declarada en el nombre del .task ---

    @Test
    fun `lee la ventana ekv del nombre del archivo`() {
        assertEquals(
            1280,
            LocalModelSafety.maxTokensFor(
                "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            ),
        )
        assertEquals(
            2048,
            LocalModelSafety.maxTokensFor(
                "Gemma3-1B-IT_multi-prefill-seq_q8_ekv2048.task",
            ),
        )
    }

    @Test
    fun `sin ekv usa el valor por defecto`() {
        assertEquals(LocalModelSafety.DEFAULT_MAX_TOKENS, LocalModelSafety.maxTokensFor(null))
        assertEquals(LocalModelSafety.DEFAULT_MAX_TOKENS, LocalModelSafety.maxTokensFor("modelo.task"))
        assertEquals(LocalModelSafety.DEFAULT_MAX_TOKENS, LocalModelSafety.maxTokensFor("ekv-otro.task"))
    }

    @Test
    fun `la ventana se acota a valores seguros`() {
        assertEquals(512, LocalModelSafety.maxTokensFor("modelo_ekv256.task"))
        assertEquals(
            LocalModelSafety.ABSOLUTE_MAX_TOKENS,
            LocalModelSafety.maxTokensFor("modelo_ekv8192.task"),
        )
    }

    // --- Presupuesto de tokens ---

    @Test
    fun `deja margen para la salida`() {
        assertEquals(768, LocalModelSafety.inputBudget(1024))
        assertEquals(1024, LocalModelSafety.inputBudget(1280))
        assertEquals(256, LocalModelSafety.inputBudget(300))
    }

    @Test
    fun `un prompt entra solo si deja espacio para responder`() {
        assertTrue(LocalModelSafety.fits(promptTokens = 768, maxTokens = 1024))
        assertFalse(LocalModelSafety.fits(promptTokens = 769, maxTokens = 1024))
        assertTrue(LocalModelSafety.fits(promptTokens = 1024, maxTokens = 1280))
    }

    // --- Memoria antes de cargar ---

    @Test
    fun `no carga si falta memoria o el sistema esta bajo`() {
        val model = 500L * 1024 * 1024
        val required = LocalModelSafety.requiredLoadBytes(model)

        assertTrue(LocalModelSafety.canLoadModel(required, model, lowMemory = false))
        assertFalse(LocalModelSafety.canLoadModel(required - 1, model, lowMemory = false))
        assertFalse(LocalModelSafety.canLoadModel(required * 2, model, lowMemory = true))
        assertFalse(LocalModelSafety.canLoadModel(0L, model, lowMemory = false))
        assertFalse(LocalModelSafety.canLoadModel(required, 0L, lowMemory = false))
    }

    @Test
    fun `el requerimiento suma el factor y el margen`() {
        val model = 100L * 1024 * 1024
        val required = LocalModelSafety.requiredLoadBytes(model)
        assertTrue(required > model * 1.5)
        assertEquals(model * 1.5 + 256L * 1024 * 1024, required.toDouble(), 1.0)
    }

    // --- Decisión de desactivar tras un cierre ---

    private val at = 1_000L

    @Test
    fun `sin marcador no desactiva`() {
        assertFalse(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = false,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_CRASH_NATIVE, at + 10)),
                exitsAvailable = true,
            ),
        )
    }

    @Test
    fun `un crash nativo o de memoria durante la inferencia desactiva`() {
        assertTrue(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_CRASH_NATIVE, at + 5)),
                exitsAvailable = true,
            ),
        )
        assertTrue(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_LOW_MEMORY, at + 5)),
                exitsAvailable = true,
            ),
        )
    }

    @Test
    fun `un cierre pedido por el usuario no desactiva`() {
        assertFalse(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_USER_REQUESTED, at + 5)),
                exitsAvailable = true,
            ),
        )
        assertFalse(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_USER_STOPPED, at + 5)),
                exitsAvailable = true,
            ),
        )
    }

    @Test
    fun `sin motivo reconocible desactiva ante la duda`() {
        // Marcador de la sesión anterior sin historial (Android 10 o anterior).
        assertTrue(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = emptyList(),
                exitsAvailable = false,
            ),
        )
        // Marcador con historial vacío: el sistema aún no publicó el motivo.
        assertTrue(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = emptyList(),
                exitsAvailable = true,
            ),
        )
        // Un cierre anterior al marcador no explica qué pasó después.
        assertTrue(
            LocalModelCrashGuard.shouldDisable(
                wasInFlight = true,
                inFlightAtMillis = at,
                exits = listOf(ProcessExit(LocalModelCrashGuard.REASON_CRASH_NATIVE, at - 5)),
                exitsAvailable = true,
            ),
        )
    }
}
