package dev.tubolsillo.app.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Validación de la copia cifrada sobre SQLite en memoria (JVM). SQLCipher
 * nativo no corre en la JVM: el flujo real de migración se cubre en el test
 * instrumentado de :app.
 */
class DatabaseValidationTest {

    private fun connection(): SQLiteConnection = BundledSQLiteDriver().open(":memory:")

    private fun SQLiteConnection.exec(sql: String) {
        prepare(sql).use { it.step() }
    }

    @Test
    fun `el snapshot junta user_version y filas por tabla`() {
        val conn = connection()
        conn.exec("CREATE TABLE accounts (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
        conn.exec("CREATE TABLE tags (id INTEGER PRIMARY KEY)")
        conn.exec("INSERT INTO accounts (name) VALUES ('Efectivo')")
        conn.exec("INSERT INTO accounts (name) VALUES ('Banco')")
        conn.exec("INSERT INTO tags DEFAULT VALUES")
        conn.exec("PRAGMA user_version = 12")

        val snapshot = readDatabaseSnapshot(conn)

        assertEquals(12, snapshot.userVersion)
        assertEquals(mapOf("accounts" to 2L, "tags" to 1L), snapshot.rowCounts)
        assertTrue(isDatabaseIntegrityOk(conn))
    }

    @Test
    fun `dos bases iguales coinciden y una diferencia de filas o version falla`() {
        fun snapshotOf(version: Int, accounts: Int): DatabaseSnapshot {
            val conn = connection()
            conn.exec("CREATE TABLE accounts (id INTEGER PRIMARY KEY)")
            repeat(accounts) { conn.exec("INSERT INTO accounts DEFAULT VALUES") }
            conn.exec("PRAGMA user_version = $version")
            return readDatabaseSnapshot(conn)
        }

        assertTrue(snapshotOf(12, 3).matches(snapshotOf(12, 3)))
        assertFalse(snapshotOf(12, 3).matches(snapshotOf(12, 4)))
        assertFalse(snapshotOf(11, 3).matches(snapshotOf(12, 3)))
    }
}
