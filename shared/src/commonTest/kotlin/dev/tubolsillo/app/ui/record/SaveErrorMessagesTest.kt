package dev.tubolsillo.app.ui.record

import kotlin.test.Test
import kotlin.test.assertTrue

class SaveErrorMessagesTest {

    @Test
    fun `base bloqueada pide reintentar`() {
        val message = manualSaveErrorMessage(IllegalStateException("database is locked"))
        assertTrue(message.contains("ocupada"))
        assertTrue(message.contains("Reintentar"))
    }

    @Test
    fun `error de cuenta inexistente es accionable`() {
        val message = manualSaveErrorMessage(IllegalStateException("FOREIGN KEY constraint failed"))
        assertTrue(message.contains("cuenta"))
        assertTrue(message.contains("reintenta"))
    }

    @Test
    fun `error desconocido conserva mensaje generico`() {
        val message = manualSaveErrorMessage(RuntimeException("boom"))
        assertTrue(message.contains("No se pudo guardar"))
        assertTrue(message.contains("inténtalo otra vez"))
    }
}
