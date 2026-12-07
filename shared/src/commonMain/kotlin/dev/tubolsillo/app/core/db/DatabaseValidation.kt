package dev.tubolsillo.app.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement

/** Estado comparable de una base: versión de esquema y filas por tabla. */
data class DatabaseSnapshot(
    val userVersion: Int,
    val rowCounts: Map<String, Long>,
)

/**
 * Lee `PRAGMA user_version` y el conteo de todas las tablas de usuario. Sirve
 * para validar que la copia cifrada quedó idéntica a la original antes de
 * reemplazar el archivo. Se ignoran las tablas internas de SQLite.
 */
fun readDatabaseSnapshot(connection: SQLiteConnection): DatabaseSnapshot {
    val version = connection.prepare("PRAGMA user_version").use { statement ->
        if (statement.step()) statement.getLong(0).toInt() else 0
    }
    val tables = mutableListOf<String>()
    connection.prepare(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'"
    ).use { statement ->
        while (statement.step()) tables += statement.getText(0)
    }
    val counts = tables.associateWith { table ->
        connection.prepare("SELECT COUNT(*) FROM ${quoteIdentifier(table)}").use { statement ->
            if (statement.step()) statement.getLong(0) else 0L
        }
    }
    return DatabaseSnapshot(version, counts)
}

/** `PRAGMA integrity_check` devuelve una única fila con "ok" si todo está bien. */
fun isDatabaseIntegrityOk(connection: SQLiteConnection): Boolean =
    connection.prepare("PRAGMA integrity_check").use { statement ->
        statement.step() && statement.getText(0).equals("ok", ignoreCase = true)
    }

/** La copia es válida solo si coincide la versión y el conteo de cada tabla. */
fun DatabaseSnapshot.matches(other: DatabaseSnapshot): Boolean =
    userVersion == other.userVersion && rowCounts == other.rowCounts

private fun quoteIdentifier(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

private inline fun <R> SQLiteStatement.use(block: (SQLiteStatement) -> R): R =
    try {
        block(this)
    } finally {
        close()
    }
