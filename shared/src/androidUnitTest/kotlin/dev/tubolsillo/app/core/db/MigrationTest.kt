package dev.tubolsillo.app.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Migraciones reales sobre SQLite en memoria (BundledSQLiteDriver, sin
 * emulador). Cada caso crea el esquema de la versión anterior tal como lo
 * generó Room y aplica el ALTER que la app ejecuta al abrir tras actualizarse.
 *
 * No sustituye a `validateMigration` de Room en el dispositivo, pero atrapa el
 * error más común: que el DDL del código y el esquema exportado se separen.
 */
class MigrationTest {

    private fun connection(): SQLiteConnection = BundledSQLiteDriver().open(":memory:")

    private fun SQLiteConnection.exec(sql: String) {
        prepare(sql).use { it.step() }
    }

    private fun SQLiteConnection.columns(table: String): List<String> {
        val out = mutableListOf<String>()
        prepare("PRAGMA table_info(`$table`)").use { st ->
            while (st.step()) out.add(st.getText(1))
        }
        return out
    }

    @Test
    fun `v4 a v5 crea las tablas del plan del mes`() {
        val conn = connection()
        conn.exec(
            "CREATE TABLE `accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`institution` TEXT NOT NULL, `name` TEXT NOT NULL, `accountNumberMask` TEXT, " +
                "`currency` TEXT NOT NULL, `kind` TEXT NOT NULL, `creditLimitMinor` INTEGER, " +
                "`colorHex` TEXT, `isActive` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                "`lastBalanceMinor` INTEGER, `lastBalanceAt` INTEGER)"
        )

        TubolsilloDatabase.MIGRATION_4_5.migrate(conn)

        assertEquals(
            listOf("id", "kind", "label", "amountMinor", "currency", "recurrence", "dueAt",
                "dayOfMonth", "startMonth", "endMonth", "categoryId", "isActive", "createdAt", "updatedAt"),
            conn.columns("plan_items"),
        )
        assertTrue(
            conn.columns("plan_item_states")
                .containsAll(listOf("itemId", "month", "status", "txId", "amountMinor", "paidAt")),
        )
    }

    @Test
    fun `v5 a v6 agrega la ficha de la tarjeta sin tocar lo existente`() {
        val conn = connection()
        // Esquema v5 exacto (5.json) con una fila ya guardada.
        conn.exec(
            "CREATE TABLE IF NOT EXISTS `accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`institution` TEXT NOT NULL, `name` TEXT NOT NULL, `accountNumberMask` TEXT, " +
                "`currency` TEXT NOT NULL, `kind` TEXT NOT NULL, `creditLimitMinor` INTEGER, " +
                "`colorHex` TEXT, `isActive` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                "`lastBalanceMinor` INTEGER, `lastBalanceAt` INTEGER)"
        )
        conn.exec(
            "INSERT INTO accounts (institution, name, currency, kind, creditLimitMinor, isActive, sortOrder, lastBalanceMinor) " +
                "VALUES ('BANCARIBE', 'Bancaribe tdc', 'VES', 'CREDIT_CARD', 2470000, 1, 0, -2223255)"
        )

        TubolsilloDatabase.MIGRATION_5_6.migrate(conn)

        val cols = conn.columns("accounts")
        assertTrue(cols.containsAll(listOf("creditAvailableMinor", "minPaymentMinor", "creditDueAt")))
        // Los datos previos siguen intactos y las columnas nuevas quedan nulas.
        conn.prepare(
            "SELECT name, creditLimitMinor, lastBalanceMinor, creditAvailableMinor, minPaymentMinor, creditDueAt FROM accounts"
        ).use { st ->
            assertTrue(st.step())
            assertEquals("Bancaribe tdc", st.getText(0))
            assertEquals(2470000L, st.getLong(1))
            assertEquals(-2223255L, st.getLong(2))
            assertTrue(st.isNull(3))
            assertTrue(st.isNull(4))
            assertTrue(st.isNull(5))
        }
    }

    @Test
    fun `v6 a v7 deja dedupKey unico y borra duplicados`() {
        val conn = connection()
        conn.exec(
            "CREATE TABLE `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`accountId` INTEGER NOT NULL, `occurredAt` INTEGER NOT NULL, `postedAt` INTEGER, " +
                "`amountMinor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `description` TEXT NOT NULL, " +
                "`rawDescription` TEXT, `category` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`dedupKey` TEXT, `source` TEXT NOT NULL, `rawJson` TEXT, `transferPairId` INTEGER, " +
                "`isReconciled` INTEGER NOT NULL, `usdEquivalentMinor` INTEGER)"
        )
        conn.exec("CREATE INDEX `index_transactions_dedupKey` ON `transactions` (`dedupKey`)")
        conn.exec(
            "INSERT INTO transactions (accountId, occurredAt, amountMinor, currency, description, category, status, dedupKey, source, isReconciled) " +
                "VALUES (1, 100, -500, 'VES', 'A', 'OTHER', 'CONFIRMED', 'K1', 'SMS', 0)"
        )
        conn.exec(
            "INSERT INTO transactions (accountId, occurredAt, amountMinor, currency, description, category, status, dedupKey, source, isReconciled) " +
                "VALUES (1, 100, -500, 'VES', 'A', 'OTHER', 'CONFIRMED', 'K1', 'PUSH', 0)"
        )
        conn.exec("CREATE TABLE `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorHex` TEXT, `sortOrder` INTEGER NOT NULL)")
        conn.exec("CREATE UNIQUE INDEX `index_categories_name` ON `categories` (`name`)")

        TubolsilloDatabase.MIGRATION_6_7.migrate(conn)

        // Quedó una sola fila con la clave duplicada.
        conn.prepare("SELECT COUNT(*) FROM transactions WHERE dedupKey = 'K1'").use { st ->
            assertTrue(st.step())
            assertEquals(1L, st.getLong(0))
        }
        assertTrue(conn.columns("categories").contains("iconKey"))
        // El índice único rechaza insertar otra con la misma clave.
        val failed = runCatching {
            conn.exec(
                "INSERT INTO transactions (accountId, occurredAt, amountMinor, currency, description, category, status, dedupKey, source, isReconciled) " +
                    "VALUES (1, 100, -500, 'VES', 'A', 'OTHER', 'CONFIRMED', 'K1', 'SMS', 0)"
            )
        }.isFailure
        assertTrue(failed)
    }

    @Test
    fun `v7 a v8 crea objetivos de ahorro y aportes`() {
        val conn = connection()
        TubolsilloDatabase.MIGRATION_7_8.migrate(conn)
        assertEquals(
            listOf("id", "name", "targetMinor", "currency", "deadlineAt", "colorHex", "isActive", "createdAt"),
            conn.columns("savings_goals"),
        )
        assertEquals(
            listOf("id", "goalId", "amountMinor", "contributedAt", "txId"),
            conn.columns("savings_contributions"),
        )
    }

    @Test
    fun `v8 a v9 crea el reparto de categorias`() {
        val conn = connection()
        TubolsilloDatabase.MIGRATION_8_9.migrate(conn)
        assertEquals(
            listOf("id", "txId", "categoryId", "amountMinor"),
            conn.columns("transaction_splits"),
        )
        // El índice por txId es el que consulta Room al abrir el detalle.
        conn.prepare("PRAGMA index_list(`transaction_splits`)").use { st ->
            var found = false
            while (st.step()) {
                if (st.getText(1) == "index_transaction_splits_txId") found = true
            }
            assertTrue(found)
        }
    }


    @Test
    fun `v9 a v10 crea las suscripciones manuales`() {
        val conn = connection()
        TubolsilloDatabase.MIGRATION_9_10.migrate(conn)
        assertEquals(
            listOf("id", "name", "amountMinor", "currency", "dayOfMonth", "isActive", "createdAt"),
            conn.columns("manual_subscriptions"),
        )
    }

    @Test
    fun `v10 a v11 agrega el vinculo del pago de la cuota`() {
        val conn = connection()
        conn.exec(
            "CREATE TABLE `installments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`accountId` INTEGER NOT NULL, `dueAt` INTEGER NOT NULL, " +
                "`amountMinor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "`status` TEXT NOT NULL, `txId` INTEGER)"
        )
        conn.exec(
            "INSERT INTO installments (accountId, dueAt, amountMinor, currency, status, txId) " +
                "VALUES (1, 2000, 3000, 'USD', 'PENDING', NULL)"
        )

        TubolsilloDatabase.MIGRATION_10_11.migrate(conn)

        val cols = conn.columns("installments")
        assertTrue(cols.containsAll(listOf("paymentTxId", "paymentKind", "linkedPrevCategory")))
        conn.prepare(
            "SELECT amountMinor, paymentTxId, paymentKind, linkedPrevCategory FROM installments"
        ).use { st ->
            assertTrue(st.step())
            assertEquals(3000L, st.getLong(0))
            assertTrue(st.isNull(1))
            assertTrue(st.isNull(2))
            assertTrue(st.isNull(3))
        }
    }

    @Test
    fun `v11 a v12 crea los prestamos personales y sus pagos`() {
        val conn = connection()
        TubolsilloDatabase.MIGRATION_11_12.migrate(conn)
        assertEquals(
            listOf(
                "id", "direction", "personName", "principalMinor", "currency", "startedAt",
                "dueAt", "note", "status", "createdAt", "archived", "txId", "linkedPrevCategory",
            ),
            conn.columns("personal_loans"),
        )
        assertEquals(
            listOf(
                "id", "loanId", "amountMinor", "currency", "paidAt", "txId", "note",
                "linkedPrevCategory",
            ),
            conn.columns("personal_loan_payments"),
        )
        conn.prepare("PRAGMA index_list(`personal_loan_payments`)").use { st ->
            var found = false
            while (st.step()) {
                if (st.getText(1) == "index_personal_loan_payments_loanId") found = true
            }
            assertTrue(found)
        }
    }

    @Test
    fun `v10 a v12 encadena el vinculo del pago y los prestamos`() {
        val conn = connection()
        conn.exec(
            "CREATE TABLE `installments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`accountId` INTEGER NOT NULL, `dueAt` INTEGER NOT NULL, " +
                "`amountMinor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "`status` TEXT NOT NULL, `txId` INTEGER)"
        )
        TubolsilloDatabase.MIGRATION_10_11.migrate(conn)
        TubolsilloDatabase.MIGRATION_11_12.migrate(conn)

        assertTrue(
            conn.columns("installments")
                .containsAll(listOf("paymentTxId", "paymentKind", "linkedPrevCategory")),
        )
        assertTrue(conn.columns("personal_loans").contains("principalMinor"))
        assertTrue(conn.columns("personal_loan_payments").contains("loanId"))
    }

}
