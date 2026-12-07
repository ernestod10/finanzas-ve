@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.repo

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.tubolsillo.app.core.db.dao.CurrencyRateDao
import dev.tubolsillo.app.core.db.entity.CurrencyRateEntity
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.data.source.rates.RatesApi
import dev.tubolsillo.app.data.source.rates.RatesDto
import dev.tubolsillo.app.domain.usecase.RateProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RatesRefresherTest {

    private fun snapshot(
        bcv: Double = 100.0,
        p2p: Double = 140.0,
        fetchedAt: Long = nowMillis(),
    ) = RatesSnapshot(
        bcvUsdBs = bcv,
        bcvEurBs = 110.0,
        p2pUsdtVes = p2p,
        fetchedAt = fetchedAt,
        bcvFetchedAt = fetchedAt,
        p2pFetchedAt = fetchedAt,
    )

    private fun newSyncHealth(): Pair<SyncHealthRepository, Path> {
        val dir = ("build/tmp/rates-refresher-" + Random.nextLong()).toPath()
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir.resolve("health.preferences_pb")
        val store = PreferenceDataStoreFactory.createWithPath { file }
        return SyncHealthRepository(store) to dir
    }

    private fun cleanup(dir: Path) {
        runCatching {
            FileSystem.SYSTEM.listRecursively(dir).toList().reversed().forEach { path ->
                FileSystem.SYSTEM.delete(path, mustExist = false)
            }
        }
    }

    private fun failingApi(calls: () -> Unit = {}): RatesApi {
        val engine = MockEngine {
            calls()
            throw IllegalStateException("sin red")
        }
        return RatesApi(HttpClient(engine))
    }

    private fun newRefresher(
        dao: FakeCurrencyRateDao,
        store: FakeRatesStore,
        api: RatesApi,
        health: SyncHealthRepository,
    ): RatesRefresher = RatesRefresher(api, RateProvider(dao), store, health)

    @Test
    fun `arranque frio con fuente manual no pisa la tasa del usuario`() = runTest {
        val (health, dir) = newSyncHealth()
        try {
            val manual = CurrencyRateEntity("VES", 1.0 / 500.0, "MANUAL", nowMillis())
            val dao = FakeCurrencyRateDao(listOf(manual))
            val store = FakeRatesStore(source = "MANUAL", snapshot = snapshot())
            val refresher = newRefresher(dao, store, failingApi(), health)

            val result = refresher.refreshDetailed()

            assertNotNull(result)
            assertTrue(result.fromCache)
            val saved = dao.get("VES")
            assertNotNull(saved)
            assertEquals(1.0 / 500.0, saved.usdRate, 1e-9)
            assertEquals("MANUAL", saved.source)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `sin red aplica la tasa guardada de la fuente elegida`() = runTest {
        val (health, dir) = newSyncHealth()
        try {
            val dao = FakeCurrencyRateDao()
            val store = FakeRatesStore(source = "BCV", snapshot = snapshot())
            val refresher = newRefresher(dao, store, failingApi(), health)

            val result = refresher.refreshDetailed()

            assertNotNull(result)
            val saved = dao.get("VES")
            assertNotNull(saved)
            assertEquals(1.0 / 100.0, saved.usdRate, 1e-9)
            assertEquals("BCV", saved.source)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `con snapshot de menos de seis horas no consulta la red`() = runTest {
        val (health, dir) = newSyncHealth()
        try {
            var calls = 0
            val dao = FakeCurrencyRateDao()
            val store = FakeRatesStore(
                source = "BCV",
                snapshot = snapshot(fetchedAt = nowMillis() - 60 * 60 * 1000L),
            )
            val refresher = newRefresher(dao, store, failingApi { calls++ }, health)

            val result = refresher.refreshIfStaleDetailed()

            assertNotNull(result)
            assertEquals(0, calls)
            assertEquals(100.0, result.dto.bcv_usd_bs)
        } finally {
            cleanup(dir)
        }
    }
}

private class FakeRatesStore(
    var source: String = "BCV",
    var snapshot: RatesSnapshot? = null,
    history: Map<String, Map<String, Double>> = emptyMap(),
) : RatesStore {

    override val ratesHistory = MutableStateFlow(history)

    var recorded: Map<String, Double>? = null

    override suspend fun currentRateSource(): String = source

    override suspend fun currentRatesSnapshot(): RatesSnapshot? = snapshot

    override suspend fun setRatesSnapshot(
        bcvUsdBs: Double?,
        bcvEurBs: Double?,
        p2pUsdtVes: Double?,
        bcvEffectiveDate: String?,
        bcvFetchedAt: Long?,
        p2pFetchedAt: Long?,
    ) {
        if (bcvUsdBs == null || bcvUsdBs <= 0.0) return
        val fetched = bcvFetchedAt ?: nowMillis()
        snapshot = RatesSnapshot(
            bcvUsdBs = bcvUsdBs,
            bcvEurBs = bcvEurBs ?: 0.0,
            p2pUsdtVes = p2pUsdtVes ?: 0.0,
            fetchedAt = fetched,
            bcvEffectiveDate = bcvEffectiveDate,
            bcvFetchedAt = fetched,
            p2pFetchedAt = p2pFetchedAt ?: fetched,
        )
    }

    override suspend fun recordRatesHistory(rates: Map<String, Double>, epochMs: Long) {
        recorded = (recorded ?: emptyMap()) + rates
    }
}

private class FakeCurrencyRateDao(
    initial: List<CurrencyRateEntity> = emptyList(),
) : CurrencyRateDao {

    private val rows = MutableStateFlow(initial.associateBy { it.currency })

    override fun observeAll(): Flow<List<CurrencyRateEntity>> =
        rows.map { it.values.toList() }

    override suspend fun get(code: String): CurrencyRateEntity? = rows.value[code]

    override suspend fun upsert(rate: CurrencyRateEntity) {
        rows.value = rows.value + (rate.currency to rate)
    }

    override suspend fun upsertAll(rates: List<CurrencyRateEntity>) {
        rows.value = rows.value + rates.associateBy { it.currency }
    }

    override suspend fun getAllForExport(): List<CurrencyRateEntity> =
        rows.value.values.toList()
}
