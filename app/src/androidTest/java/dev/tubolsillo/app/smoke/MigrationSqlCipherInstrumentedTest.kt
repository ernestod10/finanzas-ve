package dev.tubolsillo.app.smoke

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.tubolsillo.app.core.db.DatabaseEncryption
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Migración 10→12 con el driver de SQLCipher sobre un archivo real del cache.
 * Verifica que las migraciones de la app conservan filas y generan las
 * columnas/tablas nuevas; no toca `tubolsillo.db`.
 */
@RunWith(AndroidJUnit4::class)
class MigrationSqlCipherInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val key = ByteArray(32) { it.toByte() }
    private val dbFile = File(context.cacheDir, "migration-${System.nanoTime()}.db")

    /**
     * La factory de Room apunta al mismo archivo que valida el helper.
     * `SQLiteDriverMigrationTestHelper.createConfiguration()` usa el `file` que
     * recibe el helper, pero así ambas rutas coinciden si Room tocara el
     * databaseInstance (room-testing 2.8.2).
     */
    private val validationContext: Context = object : ContextWrapper(context) {
        override fun getDatabasePath(name: String): File =
            if (name == dbFile.name) dbFile else super.getDatabasePath(name)
    }

    @get:Rule
    val helper: MigrationTestHelper by lazy {
        DatabaseEncryption.ensureNativeLoaded()
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            dbFile,
            DatabaseEncryption.driver(key),
            TubolsilloDatabase::class,
            {
                Room.databaseBuilder(
                    validationContext,
                    TubolsilloDatabase::class.java,
                    dbFile.name,
                )
                    .setDriver(DatabaseEncryption.driver(key))
                    .build()
            },
        )
    }

    @After
    fun tearDown() {
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            File(dbFile.absolutePath + suffix).delete()
        }
    }

    @Test
    fun migraDe10a12ConservandoFilasYAgregandoTablas() {
        helper.createDatabase(10).use { connection ->
            connection.prepare(
                "INSERT INTO accounts (institution, name, currency, kind, isActive, sortOrder) " +
                    "VALUES ('BANESCO', 'Efectivo', 'USD', 'CASH', 1, 0)"
            ).use { it.step() }
            connection.prepare(
                "INSERT INTO installments (accountId, dueAt, amountMinor, currency, status) " +
                    "VALUES (1, 1000, -500, 'USD', 'PENDING')"
            ).use { it.step() }
        }

        helper.runMigrationsAndValidate(
            12,
            listOf(TubolsilloDatabase.MIGRATION_10_11, TubolsilloDatabase.MIGRATION_11_12),
        ).use { connection ->
            assertTrue(
                columns(connection, "installments").containsAll(
                    listOf("paymentTxId", "paymentKind", "linkedPrevCategory"),
                ),
            )
            assertTrue(tableExists(connection, "personal_loans"))
            assertTrue(tableExists(connection, "personal_loan_payments"))
            connection.prepare("SELECT name FROM accounts").use { st ->
                assertTrue(st.step())
                assertEquals("Efectivo", st.getText(0))
            }
            connection.prepare("SELECT amountMinor FROM installments").use { st ->
                assertTrue(st.step())
                assertEquals(-500L, st.getLong(0))
            }
            connection.prepare("PRAGMA user_version").use { st ->
                assertTrue(st.step())
                assertEquals(12L, st.getLong(0))
            }
        }
    }

    private fun columns(connection: SQLiteConnection, table: String): List<String> {
        val names = mutableListOf<String>()
        connection.prepare("PRAGMA table_info(`$table`)").use { st ->
            while (st.step()) names.add(st.getText(1))
        }
        return names
    }

    private fun tableExists(connection: SQLiteConnection, table: String): Boolean =
        connection.prepare(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        ).use { st ->
            st.bindText(1, table)
            st.step()
        }
}
