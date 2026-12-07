package dev.tubolsillo.app.core.db

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DatabaseFileFormatTest {

    @Test
    fun `reconoce la cabecera de un SQLite sin cifrar`() {
        assertTrue(hasPlaintextSqliteHeader("SQLite format 3\u0000".encodeToByteArray()))
        assertTrue(
            hasPlaintextSqliteHeader(
                "SQLite format 3\u0000".encodeToByteArray() + ByteArray(84) { 0x2A },
            ),
        )
    }

    @Test
    fun `una cabecera aleatoria de SQLCipher no se confunde con SQLite`() {
        assertFalse(hasPlaintextSqliteHeader(ByteArray(16) { (0x40 + it).toByte() }))
        assertFalse(hasPlaintextSqliteHeader(ByteArray(0)))
        assertFalse(hasPlaintextSqliteHeader("SQLite format 3".encodeToByteArray()))
    }
}
