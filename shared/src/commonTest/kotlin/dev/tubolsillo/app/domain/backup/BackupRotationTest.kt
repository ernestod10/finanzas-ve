package dev.tubolsillo.app.domain.backup

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackupRotationTest {

    @Test
    fun `genera el nombre ordenable del respaldo`() {
        val at = LocalDateTime(2026, 1, 2, 3, 4).toInstant(TimeZone.UTC)
        assertEquals(
            "tubolsillo-auto-20260102-0304.tub",
            BackupRotation.nameFor(at.toEpochMilliseconds(), TimeZone.UTC),
        )
    }

    @Test
    fun `borra los mas viejos y conserva los ultimos cinco`() {
        val existing = listOf(
            "tubolsillo-auto-20260101-1200.tub",
            "tubolsillo-auto-20260102-1200.tub",
            "tubolsillo-auto-20260103-1200.tub",
            "tubolsillo-auto-20260104-1200.tub",
            "tubolsillo-auto-20260105-1200.tub",
            "tubolsillo-auto-20260106-1200.tub",
            "tubolsillo-auto-20260107-1200.tub",
        )

        assertEquals(
            listOf(
                "tubolsillo-auto-20260101-1200.tub",
                "tubolsillo-auto-20260102-1200.tub",
            ),
            BackupRotation.namesToDelete(existing),
        )
    }

    @Test
    fun `ignora los archivos que no son respaldos automaticos`() {
        val existing = listOf(
            "tubolsillo-auto-20260101-1200.tub",
            "nota.txt",
            "tubolsillo-auto-2026.tub",
            "otro.tub",
            "tubolsillo-auto-20260102-1200.tub",
        )

        assertEquals(emptyList(), BackupRotation.namesToDelete(existing))
    }

    @Test
    fun `con keep cero borra todos los respaldos`() {
        val existing = listOf(
            "tubolsillo-auto-20260101-1200.tub",
            "tubolsillo-auto-20260102-1200.tub",
        )

        assertEquals(existing, BackupRotation.namesToDelete(existing, keep = 0))
        assertTrue(BackupRotation.namesToDelete(emptyList()).isEmpty())
    }
}
