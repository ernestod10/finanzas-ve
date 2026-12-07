package dev.tubolsillo.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.tubolsillo.app.core.db.DatabaseEncryption
import dev.tubolsillo.app.core.db.isDatabaseIntegrityOk
import dev.tubolsillo.app.core.db.readDatabaseSnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Migración real sobre SQLCipher nativo: crea un archivo SQLite plano, lo
 * cifra con la misma función que usa la app y verifica que la versión de
 * esquema y las filas de todas las tablas se conserven.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var dbFile: File
    private val key = ByteArray(32) { it.toByte() }

    @Before
    fun setUp() {
        DatabaseEncryption.ensureNativeLoaded()
        dbFile = File(context.cacheDir, "encryption-test-${System.nanoTime()}.db")
        deleteRelatedFiles()
    }

    @After
    fun tearDown() {
        deleteRelatedFiles()
    }

    @Test
    fun migraElArchivoExistenteSinPerderFilasNiVersion() {
        DatabaseEncryption.plaintextDriver().open(dbFile.absolutePath).use { connection ->
            connection.prepare(
                "CREATE TABLE accounts (id INTEGER PRIMARY KEY, name TEXT NOT NULL)"
            ).use { it.step() }
            connection.prepare("CREATE TABLE tags (id INTEGER PRIMARY KEY)").use { it.step() }
            connection.prepare("INSERT INTO accounts (name) VALUES ('Efectivo')").use { it.step() }
            connection.prepare("INSERT INTO accounts (name) VALUES ('Banco')").use { it.step() }
            connection.prepare("PRAGMA user_version = 12").use { it.step() }
        }
        val before = DatabaseEncryption.plaintextDriver().open(dbFile.absolutePath)
            .use { readDatabaseSnapshot(it) }

        assertTrue(DatabaseEncryption.isPlaintext(dbFile))
        assertTrue(DatabaseEncryption.migratePlaintextToEncrypted(dbFile, key))

        assertFalse("La cabecera debe dejar de ser SQLite plano", DatabaseEncryption.isPlaintext(dbFile))
        assertFalse(File(dbFile.absolutePath + ".bak").exists())

        DatabaseEncryption.driver(key).open(dbFile.absolutePath).use { connection ->
            assertTrue(isDatabaseIntegrityOk(connection))
            assertEquals(before, readDatabaseSnapshot(connection))
        }
    }

    private fun deleteRelatedFiles() {
        dbFile.delete()
        File(dbFile.absolutePath + "-wal").delete()
        File(dbFile.absolutePath + "-shm").delete()
        File(dbFile.absolutePath + ".bak").delete()
        File(dbFile.absolutePath + ".enc.tmp").delete()
    }
}
