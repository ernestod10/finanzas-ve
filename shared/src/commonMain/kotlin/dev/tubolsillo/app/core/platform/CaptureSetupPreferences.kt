package dev.tubolsillo.app.core.platform

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Preferencias del aviso de configuración de captura. Archivo propio para no
 * compartir DataStore con los ajustes generales (mismo criterio que sync health).
 */
object CaptureSetupPreferences {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath {
        val base = dataStorePath()
        (base.parent ?: base).resolve("tubolsillo_capture_setup.preferences_pb")
    }

    private val DISMISSED_UNTIL = longPreferencesKey("capture_banner_dismissed_until")

    /** Epoch ms hasta el que el aviso queda oculto; null si nunca se descartó. */
    val bannerDismissedUntil: StateFlow<Long?> =
        dataStore.data.map { it[DISMISSED_UNTIL] }
            .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun dismissBannerUntil(epochMs: Long) {
        dataStore.edit { it[DISMISSED_UNTIL] = epochMs }
    }
}
