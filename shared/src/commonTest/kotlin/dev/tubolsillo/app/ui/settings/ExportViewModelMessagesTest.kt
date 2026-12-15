package dev.tubolsillo.app.ui.settings

import kotlin.test.Test
import kotlin.test.assertTrue

class ExportViewModelMessagesTest {

    @Test
    fun `error de contrasena sugiere verificar e intentar de nuevo`() {
        val message = backupImportErrorMessage(
            IllegalArgumentException("Contraseña incorrecta o respaldo dañado."),
        )
        assertTrue(message.contains("contraseña"))
        assertTrue(message.contains("inténtalo otra vez"))
    }

    @Test
    fun `json danado se explica`() {
        val message = backupImportErrorMessage(
            IllegalStateException("Unexpected JSON token at offset 3"),
        )
        assertTrue(message.contains("JSON"))
        assertTrue(message.contains("dañado"))
    }

    @Test
    fun `archivo no valido se explica`() {
        val message = backupImportErrorMessage(
            IllegalArgumentException("El archivo no es un respaldo cifrado."),
        )
        assertTrue(message.contains("no es un respaldo válido"))
    }

    @Test
    fun `error de escritura sugiere cambiar carpeta`() {
        val message = backupWriteErrorMessage("Permission denied")
        assertTrue(message.contains("archivo elegido"))
        assertTrue(message.contains("otra ubicación"))
    }
}
