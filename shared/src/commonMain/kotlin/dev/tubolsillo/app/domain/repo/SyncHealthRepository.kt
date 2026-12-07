package dev.tubolsillo.app.domain.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.tubolsillo.app.core.platform.dataStorePath
import dev.tubolsillo.app.core.time.nowMillis
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Último resultado conocido de una fuente de sincronización. */
@Serializable
data class SourceHealth(
    val lastAttemptAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
    val consecutiveFailures: Int = 0,
)

/** Estado que la UI deriva de [SourceHealth]. Función pura para poder testearla. */
enum class SyncHealthState { OK, FAILING, NEVER_SYNCED }

fun SourceHealth.state(): SyncHealthState = when {
    consecutiveFailures > 0 -> SyncHealthState.FAILING
    lastSuccessAt != null -> SyncHealthState.OK
    else -> SyncHealthState.NEVER_SYNCED
}

/** Claves de las fuentes que registran salud de sincronización. */
object SyncHealthSources {
    const val BINANCE = "binance"
    const val RATES = "rates"
    const val BACKUP = "backup"

    fun portal(institutionKey: String): String = "portal:$institutionKey"

    fun isPortal(source: String): Boolean = source.startsWith(PORTAL_PREFIX)

    fun portalInstitutionKey(source: String): String? =
        source.removePrefix(PORTAL_PREFIX).takeIf { isPortal(source) }

    private const val PORTAL_PREFIX = "portal:"
}

/**
 * Salud de las conexiones: último intento, último éxito, error breve y fallas
 * seguidas por fuente. Se guarda en DataStore (no en Room: es estado de ajustes
 * de bajo volumen) en una sola clave JSON.
 *
 * Los mensajes que recibe [recordFailure] deben venir ya traducidos y sin datos
 * sensibles (montos, credenciales ni respuestas crudas).
 */
class SyncHealthRepository(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observe(): Flow<Map<String, SourceHealth>> =
        dataStore.data.map { prefs -> parse(prefs[Keys.SYNC_HEALTH]) }

    suspend fun recordAttempt(source: String) {
        bestEffort {
            update(source) { it.copy(lastAttemptAt = nowMillis()) }
        }
    }

    suspend fun recordSuccess(source: String) {
        bestEffort {
            update(source) {
                val now = nowMillis()
                it.copy(
                    lastAttemptAt = now,
                    lastSuccessAt = now,
                    lastError = null,
                    consecutiveFailures = 0,
                )
            }
        }
    }

    suspend fun recordFailure(source: String, message: String) {
        bestEffort {
            update(source) {
                it.copy(
                    lastAttemptAt = nowMillis(),
                    lastError = sanitize(message),
                    consecutiveFailures = it.consecutiveFailures + 1,
                )
            }
        }
    }

    /**
     * La salud es informativa: un fallo al persistirla nunca debe tumbar la
     * sincronización. Sólo se propaga la cancelación de la corrutina.
     */
    suspend fun bestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Se ignora: el resultado del sync no depende de este registro.
        }
    }

    private suspend fun update(source: String, transform: (SourceHealth) -> SourceHealth) {
        dataStore.edit { prefs ->
            val current = parse(prefs[Keys.SYNC_HEALTH]).toMutableMap()
            current[source] = transform(current[source] ?: SourceHealth())
            prefs[Keys.SYNC_HEALTH] = json.encodeToString(current)
        }
    }

    private fun parse(raw: String?): Map<String, SourceHealth> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, SourceHealth>>(raw) }
            .getOrDefault(emptyMap())
    }

    /** Un mensaje breve y de una línea: sin URLs, secretos, saltos ni texto crudo. */
    private fun sanitize(message: String): String =
        message
            .replace(URL_REGEX, "[url]")
            .replace(SECRET_PAIR_REGEX, "\$1=[redactado]")
            .lineSequence()
            .joinToString(" ") { it.trim() }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_ERROR_LENGTH)
            .ifBlank { "Error desconocido" }

    private object Keys {
        val SYNC_HEALTH = stringPreferencesKey("sync_health")
    }

    private companion object {
        const val MAX_ERROR_LENGTH = 180
        val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
        val SECRET_PAIR_REGEX = Regex(
            "(?i)\\b(token|secret|password|pass|auth|session|signature|key)\\s*=\\s*[^\\s&]+",
        )
    }
}

/** Archivo propio para no compartir DataStore con los ajustes. */
internal fun createSyncHealthDataStore(): DataStore<Preferences> {
    val base = dataStorePath()
    val path = (base.parent ?: base).resolve("tubolsillo_sync_health.preferences_pb")
    return PreferenceDataStoreFactory.createWithPath { path }
}
