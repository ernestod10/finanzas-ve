package dev.tubolsillo.app.ui.settings

import dev.tubolsillo.app.domain.repo.SourceHealth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoBackupStatusTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `desactivado no avisa`() {
        val status = autoBackupStatusText(false, null, "WEEKLY", now)
        assertEquals("Respaldo automático desactivado", status.message)
        assertFalse(status.warning)
    }

    @Test
    fun `activo sin copias avisa que nunca se ha hecho`() {
        val status = autoBackupStatusText(true, null, "WEEKLY", now)
        assertEquals("Respaldo automático: nunca se ha hecho", status.message)
        assertTrue(status.warning)
    }

    @Test
    fun `activo reciente muestra tiempo relativo sin advertencia`() {
        val status = autoBackupStatusText(true, now - 3L * 86_400_000L, "WEEKLY", now)
        assertEquals("Respaldo automático: hace 3 días", status.message)
        assertFalse(status.warning)
    }

    @Test
    fun `activo viejo avisa segun la frecuencia`() {
        val daily = autoBackupStatusText(true, now - 3L * 86_400_000L, "DAILY", now)
        assertTrue(daily.warning)
        val weekly = autoBackupStatusText(true, now - 10L * 86_400_000L, "WEEKLY", now)
        assertTrue(weekly.warning)
    }

    @Test
    fun `linea de salud distingue exito y error`() {
        assertNull(backupHealthLine(null, now))
        val ok = SourceHealth(lastAttemptAt = now - 60_000, lastSuccessAt = now - 60_000)
        assertEquals("Último intento: éxito · hace 1 minuto", backupHealthLine(ok, now))
        val error = SourceHealth(
            lastAttemptAt = now - 60_000,
            lastError = "Falta la contraseña del respaldo automático",
            consecutiveFailures = 1,
        )
        assertEquals(
            "Último intento: error · Falta la contraseña del respaldo automático",
            backupHealthLine(error, now),
        )
    }
}
