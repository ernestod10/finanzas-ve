package dev.tubolsillo.app.core.db

import android.content.Context

/**
 * Estado no sensible del cifrado de la base (nunca la clave). Vive en
 * SharedPreferences privadas y sobrevive al cierre para reintentar la
 * migración en el próximo arranque.
 */
internal class DatabaseSecurityStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "tubolsillo_db_security",
        Context.MODE_PRIVATE,
    )

    fun markEncrypted() {
        prefs.edit().putString(KEY_STATE, STATE_ENCRYPTED).remove(KEY_MESSAGE).apply()
    }

    fun markPending(message: String) {
        prefs.edit().putString(KEY_STATE, STATE_PENDING).putString(KEY_MESSAGE, message).apply()
    }

    fun markBlocked(message: String) {
        prefs.edit().putString(KEY_STATE, STATE_BLOCKED).putString(KEY_MESSAGE, message).apply()
    }

    fun read(): DatabaseSecurityState {
        val protection = when (prefs.getString(KEY_STATE, STATE_PENDING)) {
            STATE_ENCRYPTED -> DatabaseProtection.ENCRYPTED
            STATE_BLOCKED -> DatabaseProtection.BLOCKED
            else -> DatabaseProtection.PENDING
        }
        return DatabaseSecurityState(protection, prefs.getString(KEY_MESSAGE, null))
    }

    private companion object {
        const val KEY_STATE = "state"
        const val KEY_MESSAGE = "message"
        const val STATE_ENCRYPTED = "encrypted"
        const val STATE_PENDING = "pending"
        const val STATE_BLOCKED = "blocked"
    }
}

/** Implementación para la pantalla de salud: solo marco y mensaje. */
class AndroidDatabaseSecurityStatus(private val context: Context) : DatabaseSecurityStatus {
    override fun read(): DatabaseSecurityState = DatabaseSecurityStore(context).read()
}
