package dev.tubolsillo.app.ui.record

/**
 * Traduce el fallo al guardar un movimiento a un mensaje accionable, sin
 * exponer rutas, SQL ni datos del dispositivo.
 */
fun manualSaveErrorMessage(error: Throwable): String {
    val raw = error.message.orEmpty()
    val lower = raw.lowercase()
    return when {
        lower.contains("locked") || lower.contains("busy") ->
            "La base de datos está ocupada. Espera un momento y toca Reintentar."
        lower.contains("readonly") || lower.contains("read-only") ->
            "La base de datos está bloqueada. Cierra y vuelve a abrir la app para reintentar."
        lower.contains("no space") || lower.contains("disk full") || lower.contains("sqlite_full") ->
            "No hay espacio suficiente para guardar. Libera espacio y toca Reintentar."
        lower.contains("foreign key") || lower.contains("constraint") ->
            "No se pudo guardar: la cuenta elegida ya no existe. Elige otra cuenta y reintenta."
        else -> "No se pudo guardar. Revisa los datos e inténtalo otra vez."
    }
}
