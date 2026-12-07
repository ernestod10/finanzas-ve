package dev.tubolsillo.app.core.db

/** Firma de un archivo SQLite sin cifrar: "SQLite format 3" + NUL. */
val SQLITE_PLAINTEXT_HEADER: ByteArray = "SQLite format 3\u0000".encodeToByteArray()

/**
 * Una base SQLCipher escribe una cabecera aleatoria, así que la firma de SQLite
 * solo aparece en archivos sin cifrar. Se compara byte a byte (no como String)
 * para no depender de la codificación de los bytes aleatorios.
 */
fun hasPlaintextSqliteHeader(header: ByteArray): Boolean {
    if (header.size < SQLITE_PLAINTEXT_HEADER.size) return false
    return SQLITE_PLAINTEXT_HEADER.indices.all { header[it] == SQLITE_PLAINTEXT_HEADER[it] }
}
