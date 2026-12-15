@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.tubolsillo.app.core.platform.dataStorePath
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.backup.AutoBackupSettings
import dev.tubolsillo.app.domain.model.SavingsAutoContribution
import dev.tubolsillo.app.domain.reminders.BudgetAlerts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable

/** Borrador del alta manual que el usuario eligió conservar al salir. */
@Serializable
data class RecordDraft(
    val isTransfer: Boolean = false,
    val income: Boolean = false,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val amountText: String = "",
    val amountInText: String = "",
    val description: String = "",
    val categoryId: Long? = null,
    val occurredAt: Long? = null,
) {
    companion object {
        fun kindOf(isTransfer: Boolean, income: Boolean): String = when {
            isTransfer -> "transfer"
            income -> "income"
            else -> "expense"
        }
    }
}

internal fun encodeRecordDraft(draft: RecordDraft): String =
    kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        .encodeToString(RecordDraft.serializer(), draft)

internal fun decodeRecordDraft(raw: String?): RecordDraft? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
        kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(RecordDraft.serializer(), raw)
    }.getOrNull()
}

internal const val RECENT_CATEGORY_LIMIT = 6

internal fun parseRecentCategoryIds(raw: String?): List<Long> =
    raw?.split(',')
        ?.mapNotNull { it.trim().toLongOrNull() }
        ?.filter { it > 0L }
        ?.distinct()
        ?.take(RECENT_CATEGORY_LIMIT)
        .orEmpty()

internal fun mergeRecentCategoryIds(
    current: List<Long>,
    categoryId: Long,
    limit: Int = RECENT_CATEGORY_LIMIT,
): List<Long> =
    if (categoryId <= 0L) current.take(limit)
    else (listOf(categoryId) + current.filter { it != categoryId }).take(limit)

internal fun encodeRecentCategoryIds(ids: List<Long>): String =
    ids.take(RECENT_CATEGORY_LIMIT).joinToString(",")

/**
 * Último snapshot de tasas publicado por el endpoint (todas en bolívares por
 * unidad). Se guarda para que Inicio pueda mostrar las referencias reales.
 */
data class RatesSnapshot(
    val bcvUsdBs: Double,
    val bcvEurBs: Double,
    val p2pUsdtVes: Double,
    val fetchedAt: Long,
    /** Día valor informado por el BCV ("yyyy-MM-dd"), si el endpoint lo trae. */
    val bcvEffectiveDate: String? = null,
    val bcvFetchedAt: Long = fetchedAt,
    val p2pFetchedAt: Long = fetchedAt,
)

/**
 * Lo que [RatesRefresher] necesita de los ajustes. La interfaz permite probar
 * el refresco (y el arranque con fuente MANUAL) sin DataStore real.
 */
interface RatesStore {
    suspend fun currentRateSource(): String
    suspend fun currentRatesSnapshot(): RatesSnapshot?
    val ratesHistory: StateFlow<Map<String, Map<String, Double>>>
    suspend fun setRatesSnapshot(
        bcvUsdBs: Double?,
        bcvEurBs: Double?,
        p2pUsdtVes: Double?,
        bcvEffectiveDate: String? = null,
        bcvFetchedAt: Long? = null,
        p2pFetchedAt: Long? = null,
    )
    suspend fun recordRatesHistory(rates: Map<String, Double>, epochMs: Long = nowMillis())
}

/**
 * Ajustes no sensibles de la app (DataStore KMP, archivo por plataforma vía
 * [dataStorePath]). Los secretos (llaves Binance) van en SecretStore.
 */
class SettingsRepository() : AutoBackupSettings, BudgetAlertStore, RatesStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath {
        dataStorePath()
    }

    private object Keys {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val DEFAULT_VES_RATE = stringPreferencesKey("default_ves_rate")
        val BINANCE_SYNC_MINUTES = intPreferencesKey("binance_sync_minutes")
        val DARK_MODE = stringPreferencesKey("dark_mode") // SYSTEM | LIGHT | DARK
        val ACCENT_COLOR = stringPreferencesKey("accent_color") // JADE | EMERALD | OCEAN | TEAL | INDIGO | PLUM | CRIMSON | AMBER | SLATE
        val RATE_SOURCE = stringPreferencesKey("rate_source") // BCV | P2P | MANUAL
        val AUTO_SYNC_PORTALS = booleanPreferencesKey("auto_sync_portals_on_open")
        // Último snapshot de tasas del endpoint, para que Inicio muestre las
        // referencias reales (BCV dólar/euro y P2P USDT) sin depender de que el
        // usuario tenga la pantalla de tasas abierta.
        val BCV_USD_BS = doublePreferencesKey("rates_bcv_usd_bs")
        val BCV_EUR_BS = doublePreferencesKey("rates_bcv_eur_bs")
        val P2P_USDT_VES = doublePreferencesKey("rates_p2p_usdt_ves")
        val BCV_EFFECTIVE_DATE = stringPreferencesKey("rates_bcv_effective_date")
        val BCV_FETCHED_AT = longPreferencesKey("rates_bcv_fetched_at")
        val P2P_FETCHED_AT = longPreferencesKey("rates_p2p_fetched_at")
        val HIDE_BALANCE = booleanPreferencesKey("hide_balance")
        // Última cuenta usada en cada dirección, para que el alta no arranque
        // siempre en la misma (o en Cashea, que es la primera por orden).
        val LAST_ACCOUNT_EXPENSE = longPreferencesKey("last_account_expense")
        val LAST_ACCOUNT_INCOME = longPreferencesKey("last_account_income")
        // Versión de la que el usuario dijo "no avisar": no se vuelve a
        // preguntar por ella hasta que salga otra.
        val SKIPPED_UPDATE = stringPreferencesKey("skipped_update_version")
        // Bloqueo de la app con huella o PIN del sistema.
        val APP_LOCK = booleanPreferencesKey("app_lock")
        // Elección explícita de mostrar montos en los widgets. Ausente = se
        // ocultan si el bloqueo de la app está activo.
        val WIDGETS_SHOW_AMOUNTS = booleanPreferencesKey("widgets_show_amounts")
        // Tour con zonas iluminadas sobre Inicio; se muestra una vez.
        val TOUR_DONE = booleanPreferencesKey("tour_done")
        // Último "te queda para gastar" calculado en Inicio, para el widget.
        val SAFE_TO_SPEND = doublePreferencesKey("safe_to_spend_usd")
        val RATES_HISTORY = stringPreferencesKey("rates_history") // {"2026-11-03": {"VES":0.00112,"USD":1.0}}
        val RATES_FETCHED_AT = longPreferencesKey("rates_fetched_at")
        // Respaldo automático: estado no sensible. La contraseña vive en SecretStore.
        val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        val AUTO_BACKUP_FREQUENCY = stringPreferencesKey("auto_backup_frequency") // DAILY | WEEKLY
        val AUTO_BACKUP_TREE_URI = stringPreferencesKey("auto_backup_tree_uri")
        val LAST_AUTO_BACKUP_AT = longPreferencesKey("last_auto_backup_at")
        // Avisos de presupuesto: interruptor y claves ya notificadas por mes.
        val BUDGET_ALERTS_ENABLED = booleanPreferencesKey("budget_alerts_enabled")
        val BUDGET_ALERT_KEYS = stringPreferencesKey("budget_alert_keys")
        val BUDGET_ALERTS_PRIMED = booleanPreferencesKey("budget_alerts_primed")
        // Categorías silenciadas este mes: "yyyy-MM:mute:<tagName>" por línea.
        val BUDGET_MUTED_KEYS = stringPreferencesKey("budget_muted_keys")
        // Aportes mensuales automáticos de metas, serializados en JSON.
        val SAVINGS_AUTO = stringPreferencesKey("savings_auto_contributions")
        // Ubii: sus compras a cuotas solo se muestran si el usuario las activa.
        val UBII_ENABLED = booleanPreferencesKey("ubii_enabled")
        // Categorías usadas recientemente en el alta manual (ids CSV, máx. 6).
        val RECENT_CATEGORY_EXPENSE = stringPreferencesKey("recent_category_expense")
        val RECENT_CATEGORY_INCOME = stringPreferencesKey("recent_category_income")
        // Borrador del alta manual por tipo, para reanudar al volver.
        val RECORD_DRAFT_EXPENSE = stringPreferencesKey("record_draft_expense")
        val RECORD_DRAFT_INCOME = stringPreferencesKey("record_draft_income")
        val RECORD_DRAFT_TRANSFER = stringPreferencesKey("record_draft_transfer")
    }

    private fun draftKey(kind: String): Preferences.Key<String> = when (kind) {
        RecordDraft.kindOf(isTransfer = false, income = true) -> Keys.RECORD_DRAFT_INCOME
        RecordDraft.kindOf(isTransfer = true, income = false) -> Keys.RECORD_DRAFT_TRANSFER
        else -> Keys.RECORD_DRAFT_EXPENSE
    }

    suspend fun loadRecordDraft(kind: String): RecordDraft? =
        decodeRecordDraft(dataStore.data.first()[draftKey(kind)])

    suspend fun saveRecordDraft(kind: String, draft: RecordDraft) {
        dataStore.edit { it[draftKey(kind)] = encodeRecordDraft(draft) }
    }

    suspend fun clearRecordDraft(kind: String) {
        dataStore.edit { it.remove(draftKey(kind)) }
    }

    suspend fun recentCategoryIds(expense: Boolean): List<Long> =
        parseRecentCategoryIds(
            dataStore.data.first()[
                if (expense) Keys.RECENT_CATEGORY_EXPENSE else Keys.RECENT_CATEGORY_INCOME,
            ],
        )

    suspend fun recordRecentCategory(expense: Boolean, categoryId: Long) {
        val key = if (expense) Keys.RECENT_CATEGORY_EXPENSE else Keys.RECENT_CATEGORY_INCOME
        dataStore.edit { prefs ->
            val merged = mergeRecentCategoryIds(parseRecentCategoryIds(prefs[key]), categoryId)
            if (merged.isEmpty()) prefs.remove(key)
            else prefs[key] = encodeRecentCategoryIds(merged)
        }
    }

    val rateSource: StateFlow<String> =
        dataStore.data.map { it[Keys.RATE_SOURCE] ?: "BCV" }
            .stateIn(scope, SharingStarted.Eagerly, "BCV")

    suspend fun setRateSource(source: String) {
        dataStore.edit { it[Keys.RATE_SOURCE] = source }
    }

    /**
     * Lectura directa del disco. El refresco puede correr antes de que el
     * StateFlow tenga su primer valor, y en ese caso `.value` devolvería el
     * "BCV" inicial aunque el usuario haya elegido MANUAL.
     */
    override suspend fun currentRateSource(): String =
        dataStore.data.first()[Keys.RATE_SOURCE] ?: "BCV"

    /** Referencias del endpoint; null mientras no haya habido un fetch válido. */
    val ratesSnapshot: StateFlow<RatesSnapshot?> =
        dataStore.data.map { prefs -> snapshotOf(prefs) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Lectura directa del disco: el refresco puede correr antes del primer flujo. */
    override suspend fun currentRatesSnapshot(): RatesSnapshot? =
        snapshotOf(dataStore.data.first())

    private fun snapshotOf(prefs: Preferences): RatesSnapshot? {
        val usd = prefs[Keys.BCV_USD_BS]
        if (usd == null || usd <= 0.0) return null
        val fetchedAt = prefs[Keys.RATES_FETCHED_AT] ?: 0L
        return RatesSnapshot(
            bcvUsdBs = usd,
            bcvEurBs = prefs[Keys.BCV_EUR_BS] ?: 0.0,
            p2pUsdtVes = prefs[Keys.P2P_USDT_VES] ?: 0.0,
            fetchedAt = fetchedAt,
            bcvEffectiveDate = prefs[Keys.BCV_EFFECTIVE_DATE],
            bcvFetchedAt = prefs[Keys.BCV_FETCHED_AT] ?: fetchedAt,
            p2pFetchedAt = prefs[Keys.P2P_FETCHED_AT] ?: fetchedAt,
        )
    }

    /**
     * Tasa (USD por unidad) aplicada cada día: {"2026-11-03": {"VES": 0.001124, "USD": 1.0}}.
     * Sirve para que las series históricas no se muevan cuando la tasa cambia.
     */
    override val ratesHistory: StateFlow<Map<String, Map<String, Double>>> =
        dataStore.data.map { prefs -> parseRatesHistory(prefs[Keys.RATES_HISTORY]) }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Guarda la tasa del día. Se fusiona con lo que ya hubiera para esa fecha:
     * un fetch que sólo trae el paralelo no debe borrar el BCV guardado hoy.
     *
     * El key sigue siendo el día del fetch (no `fecha_valor_bcv`). UsdEquivalence
     * y StatsRepository leen el histórico por día del movimiento; reindexarlo a
     * la fecha valor cambiaría conversiones ya congeladas de movimientos viejos.
     */
    override suspend fun recordRatesHistory(rates: Map<String, Double>, epochMs: Long) {
        if (rates.isEmpty()) return
        val day = dayKey(epochMs)
        dataStore.edit { prefs ->
            val current = parseRatesHistory(prefs[Keys.RATES_HISTORY])
            val merged = mergeRateHistoryDay(current, day, rates)
            // Se conserva un año para que el JSON no crezca sin control.
            val trimmed = merged.entries.sortedBy { it.key }.takeLast(366).associate { it.key to it.value }
            prefs[Keys.RATES_HISTORY] = encodeRatesHistory(trimmed)
        }
    }

    override suspend fun setRatesSnapshot(
        bcvUsdBs: Double?,
        bcvEurBs: Double?,
        p2pUsdtVes: Double?,
        bcvEffectiveDate: String?,
        bcvFetchedAt: Long?,
        p2pFetchedAt: Long?,
    ) {
        if (bcvUsdBs == null || bcvUsdBs <= 0.0) return
        dataStore.edit { prefs ->
            val now = nowMillis()
            prefs[Keys.BCV_USD_BS] = bcvUsdBs
            prefs[Keys.BCV_FETCHED_AT] = bcvFetchedAt ?: now
            if (bcvEurBs != null && bcvEurBs > 0.0) prefs[Keys.BCV_EUR_BS] = bcvEurBs
            if (p2pUsdtVes != null && p2pUsdtVes > 0.0) {
                prefs[Keys.P2P_USDT_VES] = p2pUsdtVes
                prefs[Keys.P2P_FETCHED_AT] = p2pFetchedAt ?: now
            }
            if (!bcvEffectiveDate.isNullOrBlank()) prefs[Keys.BCV_EFFECTIVE_DATE] = bcvEffectiveDate
            else prefs.remove(Keys.BCV_EFFECTIVE_DATE)
            prefs[Keys.RATES_FETCHED_AT] = now
        }
    }

    val darkMode: StateFlow<String> =
        dataStore.data.map { it[Keys.DARK_MODE] ?: "SYSTEM" }
            .stateIn(scope, SharingStarted.Eagerly, "SYSTEM")

    suspend fun setDarkMode(mode: String) {
        dataStore.edit { it[Keys.DARK_MODE] = mode }
    }

    /** Lectura directa para widgets y receivers, sin depender del primer flujo. */
    suspend fun currentDarkMode(): String =
        dataStore.data.first()[Keys.DARK_MODE] ?: "SYSTEM"

    val accentColor: StateFlow<String> =
        dataStore.data.map { it[Keys.ACCENT_COLOR] ?: "JADE" }
            .stateIn(scope, SharingStarted.Eagerly, "JADE")

    suspend fun setAccentColor(accentKey: String) {
        dataStore.edit { it[Keys.ACCENT_COLOR] = accentKey }
    }

    /** Lectura directa para widgets y receivers. */
    suspend fun currentAccentColor(): String =
        dataStore.data.first()[Keys.ACCENT_COLOR] ?: "JADE"

    val onboardingDone: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.ONBOARDING_DONE] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setOnboardingDone(done: Boolean) {
        dataStore.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    /** Lectura directa (no el valor inicial del StateFlow). */
    suspend fun isOnboardingDone(): Boolean =
        dataStore.data.first()[Keys.ONBOARDING_DONE] ?: false

    val autoSyncPortals: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.AUTO_SYNC_PORTALS] ?: true }
            .stateIn(scope, SharingStarted.Eagerly, true)

    /** Oculta las cifras de saldo en Inicio (modo privacidad, persistente). */
    val hideBalance: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.HIDE_BALANCE] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setHideBalance(hidden: Boolean) {
        dataStore.edit { it[Keys.HIDE_BALANCE] = hidden }
    }

    suspend fun autoSyncPortalsOnOpen(): Boolean =
        dataStore.data.first()[Keys.AUTO_SYNC_PORTALS] ?: true

    suspend fun setAutoSyncPortals(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SYNC_PORTALS] = enabled }
    }

    /** Última cuenta usada al registrar un gasto (o un ingreso). */
    suspend fun lastAccountId(expense: Boolean): Long? =
        dataStore.data.first()[if (expense) Keys.LAST_ACCOUNT_EXPENSE else Keys.LAST_ACCOUNT_INCOME]

    suspend fun setLastAccountId(expense: Boolean, accountId: Long) {
        dataStore.edit {
            it[if (expense) Keys.LAST_ACCOUNT_EXPENSE else Keys.LAST_ACCOUNT_INCOME] = accountId
        }
    }

    val tourDone: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.TOUR_DONE] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setTourDone(done: Boolean) {
        dataStore.edit { it[Keys.TOUR_DONE] = done }
    }

    val safeToSpendUsd: StateFlow<Double> =
        dataStore.data.map { it[Keys.SAFE_TO_SPEND] ?: 0.0 }
            .stateIn(scope, SharingStarted.Eagerly, 0.0)

    suspend fun setSafeToSpendUsd(value: Double) {
        dataStore.edit { it[Keys.SAFE_TO_SPEND] = value }
    }

    val appLockEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.APP_LOCK] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setAppLock(enabled: Boolean) {
        dataStore.edit { it[Keys.APP_LOCK] = enabled }
    }

    /** Null = el usuario no eligió; rige el default ligado al bloqueo. */
    val widgetsShowAmounts: StateFlow<Boolean?> =
        dataStore.data.map { it[Keys.WIDGETS_SHOW_AMOUNTS] }
            .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun setWidgetsShowAmounts(show: Boolean) {
        dataStore.edit { it[Keys.WIDGETS_SHOW_AMOUNTS] = show }
    }

    /**
     * Lectura directa para el widget: si el usuario no eligió, los montos se
     * ocultan cuando el bloqueo está activo.
     */
    suspend fun showAmountsInWidgets(): Boolean {
        val prefs = dataStore.data.first()
        return prefs[Keys.WIDGETS_SHOW_AMOUNTS] ?: !(prefs[Keys.APP_LOCK] ?: false)
    }

    /** Versión que el usuario pidió no volver a ver en el aviso de Inicio. */
    val skippedUpdateVersion: StateFlow<String?> =
        dataStore.data.map { it[Keys.SKIPPED_UPDATE] }
            .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun setSkippedUpdateVersion(version: String?) {
        dataStore.edit { prefs ->
            if (version == null) prefs.remove(Keys.SKIPPED_UPDATE)
            else prefs[Keys.SKIPPED_UPDATE] = version
        }
    }

    val autoBackupEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.AUTO_BACKUP_ENABLED] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** Lectura directa del disco, para no depender del primer valor del flujo. */
    suspend fun isAutoBackupEnabled(): Boolean =
        dataStore.data.first()[Keys.AUTO_BACKUP_ENABLED] ?: false

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_BACKUP_ENABLED] = enabled }
    }

    val autoBackupFrequency: StateFlow<String> =
        dataStore.data.map { it[Keys.AUTO_BACKUP_FREQUENCY] ?: "WEEKLY" }
            .stateIn(scope, SharingStarted.Eagerly, "WEEKLY")

    suspend fun autoBackupFrequencyNow(): String =
        dataStore.data.first()[Keys.AUTO_BACKUP_FREQUENCY] ?: "WEEKLY"

    suspend fun setAutoBackupFrequency(frequency: String) {
        dataStore.edit { it[Keys.AUTO_BACKUP_FREQUENCY] = frequency }
    }

    /** Carpeta elegida con el selector del sistema (SAF). Null si no hay. */
    val autoBackupTreeUri: StateFlow<String?> =
        dataStore.data.map { it[Keys.AUTO_BACKUP_TREE_URI] }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Lectura directa del disco: el Worker puede arrancar antes del primer valor. */
    suspend fun autoBackupTreeUriNow(): String? =
        dataStore.data.first()[Keys.AUTO_BACKUP_TREE_URI]

    suspend fun setAutoBackupTreeUri(uri: String?) {
        dataStore.edit { prefs ->
            if (uri == null) prefs.remove(Keys.AUTO_BACKUP_TREE_URI)
            else prefs[Keys.AUTO_BACKUP_TREE_URI] = uri
        }
    }

    val lastAutoBackupAt: StateFlow<Long?> =
        dataStore.data.map { it[Keys.LAST_AUTO_BACKUP_AT] }
            .stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun setLastAutoBackupAt(epochMs: Long) {
        dataStore.edit { it[Keys.LAST_AUTO_BACKUP_AT] = epochMs }
    }

    override val budgetAlertsEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.BUDGET_ALERTS_ENABLED] ?: true }
            .stateIn(scope, SharingStarted.Eagerly, true)

    suspend fun setBudgetAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.BUDGET_ALERTS_ENABLED] = enabled }
    }

    /** Claves "yyyy-MM:categoryId:nivel" que ya se avisaron. */
    override suspend fun budgetAlertSentKeys(): Set<String> =
        dataStore.data.first()[Keys.BUDGET_ALERT_KEYS]
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()

    /**
     * Guarda las claves del mes en curso y descarta las de meses anteriores.
     * Se escribe aunque [keys] venga vacío: así también se limpia lo viejo.
     */
    override suspend fun recordBudgetAlertKeys(month: String, keys: Set<String>) {
        val prefix = month + ":"
        dataStore.edit { prefs ->
            val kept = prefs[Keys.BUDGET_ALERT_KEYS]
                ?.lineSequence()
                ?.filter { it.startsWith(prefix) }
                ?.toSet()
                .orEmpty()
            val merged = (kept + keys.filter { it.startsWith(prefix) }).toSortedSet()
            if (merged.isEmpty()) prefs.remove(Keys.BUDGET_ALERT_KEYS)
            else prefs[Keys.BUDGET_ALERT_KEYS] = merged.joinToString("\n")
        }
    }

    /** Primer arranque del monitor: absorbe el estado sin avisar. */
    override suspend fun budgetAlertsPrimed(): Boolean =
        dataStore.data.first()[Keys.BUDGET_ALERTS_PRIMED] ?: false

    override suspend fun setBudgetAlertsPrimed() {
        dataStore.edit { it[Keys.BUDGET_ALERTS_PRIMED] = true }
    }

    override suspend fun budgetMutedKeys(): Set<String> =
        dataStore.data.first()[Keys.BUDGET_MUTED_KEYS]
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()

    /** Claves completas "yyyy-MM:mute:<tagName>" silenciadas (observable para la UI). */
    val budgetMutedKeysState: StateFlow<Set<String>> =
        dataStore.data.map { prefs ->
            prefs[Keys.BUDGET_MUTED_KEYS]
                ?.lineSequence()
                ?.filter { it.isNotBlank() }
                ?.toSet()
                .orEmpty()
        }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    suspend fun setBudgetMuted(month: String, tagName: String, muted: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.BUDGET_MUTED_KEYS]
                ?.lineSequence()
                ?.filter { it.isNotBlank() }
                ?.toSet()
                .orEmpty()
            val updated = updateBudgetMutedKeys(current, month, tagName, muted)
            if (updated.isEmpty()) prefs.remove(Keys.BUDGET_MUTED_KEYS)
            else prefs[Keys.BUDGET_MUTED_KEYS] = updated.joinToString("\n")
        }
    }

    val savingsAutoContributions: StateFlow<List<SavingsAutoContribution>> =
        dataStore.data.map { decodeSavingsAutoContributions(it[Keys.SAVINGS_AUTO]) }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun savingsAutoContributionsNow(): List<SavingsAutoContribution> =
        decodeSavingsAutoContributions(dataStore.data.first()[Keys.SAVINGS_AUTO])

    suspend fun saveSavingsAutoContribution(config: SavingsAutoContribution) {
        dataStore.edit { prefs ->
            val current = decodeSavingsAutoContributions(prefs[Keys.SAVINGS_AUTO])
                .filter { it.goalId != config.goalId }
            prefs[Keys.SAVINGS_AUTO] = encodeSavingsAutoContributions(current + config)
        }
    }

    suspend fun removeSavingsAutoContribution(goalId: Long) {
        dataStore.edit { prefs ->
            val remaining = decodeSavingsAutoContributions(prefs[Keys.SAVINGS_AUTO])
                .filter { it.goalId != goalId }
            if (remaining.isEmpty()) prefs.remove(Keys.SAVINGS_AUTO)
            else prefs[Keys.SAVINGS_AUTO] = encodeSavingsAutoContributions(remaining)
        }
    }

    suspend fun markSavingsAutoContributionApplied(goalId: Long, month: String) {
        dataStore.edit { prefs ->
            val updated = decodeSavingsAutoContributions(prefs[Keys.SAVINGS_AUTO]).map {
                if (it.goalId == goalId) it.copy(lastAppliedMonth = month) else it
            }
            if (updated.isEmpty()) prefs.remove(Keys.SAVINGS_AUTO)
            else prefs[Keys.SAVINGS_AUTO] = encodeSavingsAutoContributions(updated)
        }
    }

    private fun decodeSavingsAutoContributions(raw: String?): List<SavingsAutoContribution> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(SavingsAutoContribution.serializer()),
                    raw,
                )
        }.getOrDefault(emptyList())
    }

    private fun encodeSavingsAutoContributions(list: List<SavingsAutoContribution>): String =
        kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .encodeToString(
                kotlinx.serialization.builtins.ListSerializer(SavingsAutoContribution.serializer()),
                list,
            )

    val ubiiEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[Keys.UBII_ENABLED] ?: false }
            .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setUbiiEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.UBII_ENABLED] = enabled }
    }

    private fun dayKey(epochMs: Long): String {
        // Se mantiene la zona del dispositivo a propósito: los históricos ya
        // guardados se indexaron así. Pasarlos a America/Caracas (o cambiar la
        // regla) alteraría la tasa usada por movimientos viejos cerca de
        // medianoche; requeriría una migración versionada de datos.
        val date = kotlin.time.Instant.fromEpochMilliseconds(epochMs)
            .toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
        return date.toString()
    }

    private fun parseRatesHistory(raw: String?): Map<String, Map<String, Double>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .parseToJsonElement(raw)
                .let { it as kotlinx.serialization.json.JsonObject }
                .mapValues { (_, value) ->
                    (value as kotlinx.serialization.json.JsonObject).mapValues { (_, v) ->
                        (v as kotlinx.serialization.json.JsonPrimitive).content.toDoubleOrNull() ?: 0.0
                    }.filterValues { it > 0.0 }
                }
        }.getOrDefault(emptyMap())
    }

    private fun encodeRatesHistory(history: Map<String, Map<String, Double>>): String {
        val obj = kotlinx.serialization.json.JsonObject(
            history.mapValues { (_, rates) ->
                kotlinx.serialization.json.JsonObject(
                    rates.mapValues { (code, value) -> kotlinx.serialization.json.JsonPrimitive(value) }
                )
            }
        )
        return obj.toString()
    }
}

/**
 * Agrega o quita el silencio de una categoría en [month] y descarta los meses
 * anteriores: el silencio vence solo al cambiar de mes.
 */
internal fun updateBudgetMutedKeys(
    current: Set<String>,
    month: String,
    tagName: String,
    muted: Boolean,
): Set<String> {
    val prefix = month + ":"
    val kept = current.filterTo(mutableSetOf()) { it.startsWith(prefix) }
    val key = BudgetAlerts.muteKey(month, tagName)
    if (muted) kept += key else kept -= key
    return kept
}

/** Fusiona las tasas de un día sin borrar las series que ya estaban guardadas. */
internal fun mergeRateHistoryDay(
    history: Map<String, Map<String, Double>>,
    day: String,
    rates: Map<String, Double>,
): Map<String, Map<String, Double>> =
    history.toMutableMap().apply { this[day] = this[day].orEmpty() + rates }