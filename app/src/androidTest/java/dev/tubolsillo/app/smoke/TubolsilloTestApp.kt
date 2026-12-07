package dev.tubolsillo.app.smoke

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.work.Configuration
import dev.tubolsillo.app.core.db.DatabaseEncryption
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.di.androidPlatformModule
import dev.tubolsillo.app.core.di.commonKoinModules
import dev.tubolsillo.app.core.di.dbModule
import dev.tubolsillo.app.core.di.domainModule
import dev.tubolsillo.app.core.di.viewModelModule
import dev.tubolsillo.app.core.platform.BackgroundScheduler
import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.domain.repo.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Application de los tests: mismo grafo Koin que producción salvo base,
 * DataStore y SharedPreferences, que viven en una carpeta aislada. Widgets,
 * WorkManager y red se reemplazan por no-ops para que los tests sean
 * herméticos y no toquen datos del usuario.
 */
class TubolsilloTestApp : Application(), Configuration.Provider {

    private lateinit var isolated: IsolatedContext

    /** WorkManager se inicializa con la configuración por defecto en tests. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        val root = File(filesDir, "smoke").apply {
            deleteRecursively()
            mkdirs()
        }
        isolated = IsolatedContext(this, root)
        startKoin {
            androidContext(isolated)
            modules(
                commonKoinModules().filterNot { it === dbModule } +
                    listOf(testDatabaseModule(), domainModule, viewModelModule, androidPlatformModule),
            )
        }
        // Overrides DESPUÉS de androidPlatformModule: ganan sus definiciones de
        // WidgetUpdater/BackgroundScheduler y la red real.
        GlobalContext.get().loadModules(listOf(testOverridesModule()), true)
        // Fixture de arranque: onboarding y tour ya completados.
        runBlocking {
            GlobalContext.get().get<SettingsRepository>().apply {
                setOnboardingDone(true)
                setTourDone(true)
            }
        }
    }

    /**
     * Limpia entre tests el DataStore (reescribe el archivo) y los
     * SharedPreferences en memoria. Vuelve a dejar onboarding y tour listos.
     */
    fun resetStorage() = runBlocking(Dispatchers.IO) {
        isolated.clearSharedPreferences()
        val settings = GlobalContext.get().get<SettingsRepository>()
        // DataStore no expone un clear(); se usa su propia API para escribir el
        // archivo desde cero sin crear una segunda instancia sobre el mismo path.
        runCatching {
            val field = SettingsRepository::class.java.getDeclaredField("dataStore")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val store = field.get(settings) as DataStore<Preferences>
            store.edit { it.clear() }
        }
        settings.setOnboardingDone(true)
        settings.setTourDone(true)
    }

    companion object {
        /** Requests que atendió el MockEngine; sirve para verificar hermetismo. */
        val httpRequests = AtomicInteger()
    }
}

/**
 * Contexto aislado: archivos, cache, bases y preferencias propios del test.
 * Nada de esto cae en los directorios reales de la app instalada.
 */
private class IsolatedContext(
    base: Context,
    root: File,
) : ContextWrapper(base) {

    private val isolatedFiles = File(root, "files").apply { mkdirs() }
    private val isolatedCache = File(root, "cache").apply { mkdirs() }
    private val isolatedDatabases = File(root, "databases").apply { mkdirs() }
    private val isolatedData = File(root, "data").apply { mkdirs() }
    private val preferences = mutableMapOf<String, InMemorySharedPreferences>()

    override fun getFilesDir(): File = isolatedFiles

    override fun getCacheDir(): File = isolatedCache

    override fun getDatabasePath(name: String): File =
        File(isolatedDatabases, name).apply { parentFile?.mkdirs() }

    override fun getDataDir(): File = isolatedData

    override fun getNoBackupFilesDir(): File =
        File(isolatedData, "no_backup").apply { mkdirs() }

    override fun getDir(name: String, mode: Int): File =
        File(isolatedData, "app_$name").apply { mkdirs() }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        synchronized(preferences) {
            preferences.getOrPut(name) { InMemorySharedPreferences() }
        }

    // SecretStore y DatabaseSecurityStore usan `context.applicationContext`:
    // devolver este mismo wrapper evita que se salten el aislamiento.
    override fun getApplicationContext(): Context = this

    fun clearSharedPreferences() {
        synchronized(preferences) { preferences.values.forEach { it.clearAll() } }
    }
}

/**
 * Base de test con nombre propio (no `tubolsillo.db`) y el mismo driver
 * SQLCipher que producción, para no cargar dos SQLite nativos en el proceso.
 */
private fun testDatabaseModule(): Module = module {
    single<TubolsilloDatabase> {
        DatabaseEncryption.ensureNativeLoaded()
        Room.databaseBuilder(get<Context>(), TubolsilloDatabase::class.java, "smoke-test.db")
            .setDriver(DatabaseEncryption.plaintextDriver())
            .allowMainThreadQueries()
            .build()
    }
    single { get<TubolsilloDatabase>().accountDao() }
    single { get<TubolsilloDatabase>().transactionDao() }
    single { get<TubolsilloDatabase>().balanceSnapshotDao() }
    single { get<TubolsilloDatabase>().transferPairDao() }
    single { get<TubolsilloDatabase>().currencyRateDao() }
    single { get<TubolsilloDatabase>().captureEventDao() }
    single { get<TubolsilloDatabase>().installmentDao() }
    single { get<TubolsilloDatabase>().budgetDao() }
    single { get<TubolsilloDatabase>().tagDao() }
    single { get<TubolsilloDatabase>().categoryRuleDao() }
    single { get<TubolsilloDatabase>().categoryDao() }
    single { get<TubolsilloDatabase>().planItemDao() }
    single { get<TubolsilloDatabase>().planItemStateDao() }
    single { get<TubolsilloDatabase>().savingsGoalDao() }
    single { get<TubolsilloDatabase>().splitDao() }
    single { get<TubolsilloDatabase>().subscriptionDao() }
    single { get<TubolsilloDatabase>().personalLoanDao() }
}

/** Overrides de plataforma: sin widgets, sin WorkManager y sin red real. */
private fun testOverridesModule(): Module = module {
    single<WidgetUpdater> { NoOpWidgetUpdater }
    single<BackgroundScheduler> { NoOpBackgroundScheduler }
    single<HttpClient> { testHttpClient() }
}

private object NoOpBackgroundScheduler : BackgroundScheduler {
    override fun schedulePeriodicSync() = Unit
    override fun syncNow() = Unit
    override fun scheduleDailyReminders() = Unit
    override fun scheduleRatesRefresh() = Unit
    override fun scheduleAutoBackup(frequency: String) = Unit
    override fun cancelAutoBackup() = Unit
}

private fun testHttpClient(): HttpClient = HttpClient(MockEngine) {
    engine {
        addHandler {
            TubolsilloTestApp.httpRequests.incrementAndGet()
            respond(
                content = "{}",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
    }
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true })
    }
}

/** SharedPreferences en memoria: SecretStore y demás no escriben en disco. */
private class InMemorySharedPreferences : SharedPreferences {

    private val values = LinkedHashMap<String, Any?>()
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Synchronized
    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

    @Synchronized
    override fun getString(key: String, defValue: String?): String? =
        values[key] as? String ?: defValue

    @Synchronized
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: defValues

    @Synchronized
    override fun getInt(key: String, defValue: Int): Int =
        values[key] as? Int ?: defValue

    @Synchronized
    override fun getLong(key: String, defValue: Long): Long =
        values[key] as? Long ?: defValue

    @Synchronized
    override fun getFloat(key: String, defValue: Float): Float =
        values[key] as? Float ?: defValue

    @Synchronized
    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        values[key] as? Boolean ?: defValue

    @Synchronized
    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    @Synchronized
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listener?.let(listeners::add)
    }

    @Synchronized
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listener?.let(listeners::remove)
    }

    @Synchronized
    fun clearAll() {
        values.clear()
    }

    private inner class Editor : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearPending = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor {
            updates[key] = values?.toMutableSet()
            return this
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
            updates[key] = value
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            removals.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearPending = true
            return this
        }

        override fun commit(): Boolean {
            applyChanges()
            return true
        }

        override fun apply() {
            applyChanges()
        }

        private fun applyChanges() {
            synchronized(this@InMemorySharedPreferences) {
                if (clearPending) values.clear()
                removals.forEach(values::remove)
                values.putAll(updates)
            }
            val snapshot = synchronized(this@InMemorySharedPreferences) {
                listeners.toList()
            }
            snapshot.forEach {
                it.onSharedPreferenceChanged(this@InMemorySharedPreferences, null)
            }
        }
    }
}
