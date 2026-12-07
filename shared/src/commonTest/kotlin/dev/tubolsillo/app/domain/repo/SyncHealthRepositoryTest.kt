package dev.tubolsillo.app.domain.repo

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncHealthRepositoryTest {

    private fun newRepository(): Pair<SyncHealthRepository, Path> {
        val dir = ("build/tmp/sync-health-" + Random.nextLong()).toPath()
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

    @Test
    fun `registra intento falla y exito`() = runTest {
        val (repository, dir) = newRepository()
        try {
            val source = SyncHealthSources.RATES
            repository.recordAttempt(source)

            var health = repository.observe().first()[source]
            assertNotNull(health)
            assertNotNull(health.lastAttemptAt)
            assertEquals(0, health.consecutiveFailures)

            repository.recordFailure(source, "Error de red")
            health = repository.observe().first()[source]
            assertNotNull(health)
            assertEquals(1, health.consecutiveFailures)
            assertEquals("Error de red", health.lastError)
            assertNull(health.lastSuccessAt)

            repository.recordFailure(source, "Error de red")
            health = repository.observe().first()[source]
            assertNotNull(health)
            assertEquals(2, health.consecutiveFailures)

            repository.recordSuccess(source)
            health = repository.observe().first()[source]
            assertNotNull(health)
            assertEquals(0, health.consecutiveFailures)
            assertNull(health.lastError)
            assertNotNull(health.lastSuccessAt)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `mantiene las fuentes independientes`() = runTest {
        val (repository, dir) = newRepository()
        try {
            repository.recordFailure(SyncHealthSources.portal("BANESCO"), "Sin respuesta")
            repository.recordSuccess(SyncHealthSources.BINANCE)

            val health = repository.observe().first()
            assertEquals(1, health.getValue(SyncHealthSources.portal("BANESCO")).consecutiveFailures)
            assertEquals(0, health.getValue(SyncHealthSources.BINANCE).consecutiveFailures)
            assertNull(health.getValue(SyncHealthSources.BINANCE).lastError)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `limpia mensajes de error multilinea`() = runTest {
        val (repository, dir) = newRepository()
        try {
            repository.recordFailure(SyncHealthSources.RATES, "linea uno\nlinea dos    con espacios")
            val health = repository.observe().first().getValue(SyncHealthSources.RATES)
            assertEquals("linea uno linea dos con espacios", health.lastError)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `redacta urls y pares de secreto`() = runTest {
        val (repository, dir) = newRepository()
        try {
            repository.recordFailure(
                SyncHealthSources.RATES,
                "Fallo https://api.test/x?token=abc\npassword=secreto&session=xyz",
            )
            val health = repository.observe().first().getValue(SyncHealthSources.RATES)
            assertEquals(
                "Fallo [url] password=[redactado]&session=[redactado]",
                health.lastError,
            )
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `registra muchas fuentes en paralelo`() = runTest {
        val (repository, dir) = newRepository()
        try {
            coroutineScope {
                (1..50).map { index ->
                    async { repository.recordFailure("source-$index", "error $index") }
                }.awaitAll()
            }

            val health = repository.observe().first()
            assertEquals(50, health.size)
            assertEquals((1..50).map { "source-$it" }.toSet(), health.keys)
            assertTrue(health.values.all { it.consecutiveFailures == 1 })
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `deriva el estado mostrado`() {
        assertEquals(SyncHealthState.NEVER_SYNCED, SourceHealth().state())
        assertEquals(
            SyncHealthState.NEVER_SYNCED,
            SourceHealth(lastAttemptAt = 1L, consecutiveFailures = 0).state(),
        )
        assertEquals(
            SyncHealthState.FAILING,
            SourceHealth(lastSuccessAt = 1L, consecutiveFailures = 2).state(),
        )
        assertEquals(
            SyncHealthState.FAILING,
            SourceHealth(consecutiveFailures = 1).state(),
        )
        assertEquals(SyncHealthState.OK, SourceHealth(lastSuccessAt = 1L).state())
    }
}
