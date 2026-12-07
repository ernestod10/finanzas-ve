package dev.tubolsillo.app.domain.usecase

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.tubolsillo.app.core.crypto.PortalLink
import dev.tubolsillo.app.core.crypto.SecretStore
import dev.tubolsillo.app.core.platform.BackupDestination
import dev.tubolsillo.app.core.platform.BackupPermissionLostException
import dev.tubolsillo.app.domain.backup.AutoBackupEncryptor
import dev.tubolsillo.app.domain.backup.AutoBackupExporter
import dev.tubolsillo.app.domain.backup.AutoBackupSettings
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.SyncHealthSources
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutoBackupRunnerTest {

    private val now = LocalDateTime(2026, 1, 7, 12, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()
    private val expectedName = "tubolsillo-auto-20260107-1200.tub"

    private fun newHealth(): Pair<SyncHealthRepository, Path> {
        val dir = ("build/tmp/auto-backup-" + Random.nextLong()).toPath()
        FileSystem.SYSTEM.createDirectories(dir)
        val store = PreferenceDataStoreFactory.createWithPath {
            dir.resolve("health.preferences_pb")
        }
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
    fun `escribe cifrado, rota y registra exito`() = runTest {
        val (health, dir) = newHealth()
        try {
            val destination = FakeDestination()
            (1..6).forEach { day ->
                destination.files["tubolsillo-auto-2026010$day-1200.tub"] = "viejo"
            }
            val settings = FakeSettings()
            val secretStore = FakeSecretStore(password = "clave1234")
            val runner = AutoBackupRunner(
                exporter = FakeExporter("{\"x\":1}"),
                cipher = FakeCipher(),
                secretStore = secretStore,
                settings = settings,
                destination = destination,
                syncHealth = health,
                clock = { now },
                zone = TimeZone.UTC,
            )

            val result = runner.run()

            assertTrue(result.isSuccess)
            assertEquals(expectedName, result.getOrNull())
            assertEquals("cifrado:clave1234:{\"x\":1}", destination.files[expectedName])
            assertEquals(5, destination.files.size)
            assertFalse(destination.files.containsKey("tubolsillo-auto-20260101-1200.tub"))
            assertFalse(destination.files.containsKey("tubolsillo-auto-20260102-1200.tub"))
            assertEquals(now, settings.lastAt)

            val source = health.observe().first().getValue(SyncHealthSources.BACKUP)
            assertNotNull(source.lastSuccessAt)
            assertEquals(0, source.consecutiveFailures)
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `sin contrasena falla y no escribe`() = runTest {
        val (health, dir) = newHealth()
        try {
            val destination = FakeDestination()
            val runner = AutoBackupRunner(
                exporter = FakeExporter("{}"),
                cipher = FakeCipher(),
                secretStore = FakeSecretStore(password = null),
                settings = FakeSettings(),
                destination = destination,
                syncHealth = health,
                clock = { now },
                zone = TimeZone.UTC,
            )

            val result = runner.run()

            assertTrue(result.isFailure)
            assertEquals(
                "Falta la contraseña del respaldo automático",
                result.exceptionOrNull()?.message,
            )
            assertTrue(destination.files.isEmpty())

            val source = health.observe().first().getValue(SyncHealthSources.BACKUP)
            assertEquals(1, source.consecutiveFailures)
            assertEquals(
                "Falta la contraseña del respaldo automático",
                source.lastError,
            )
        } finally {
            cleanup(dir)
        }
    }

    @Test
    fun `sin permiso de carpeta informa el error y no deja respaldo`() = runTest {
        val (health, dir) = newHealth()
        try {
            val destination = FakeDestination().apply {
                writeError = BackupPermissionLostException()
            }
            val runner = AutoBackupRunner(
                exporter = FakeExporter("{}"),
                cipher = FakeCipher(),
                secretStore = FakeSecretStore(password = "clave1234"),
                settings = FakeSettings(),
                destination = destination,
                syncHealth = health,
                clock = { now },
                zone = TimeZone.UTC,
            )

            val result = runner.run()

            assertTrue(result.isFailure)
            assertIs<BackupPermissionLostException>(result.exceptionOrNull())
            assertTrue(destination.files.isEmpty())

            val source = health.observe().first().getValue(SyncHealthSources.BACKUP)
            assertEquals(1, source.consecutiveFailures)
            assertEquals(
                "Se perdió el permiso de la carpeta de respaldo. Elige la carpeta de nuevo.",
                source.lastError,
            )
        } finally {
            cleanup(dir)
        }
    }

    private class FakeExporter(private val json: String) : AutoBackupExporter {
        override suspend fun exportJson(): String = json
    }

    private class FakeCipher : AutoBackupEncryptor {
        override fun encrypt(json: String, password: String): String = "cifrado:$password:$json"
    }

    private class FakeSettings : AutoBackupSettings {
        var lastAt: Long? = null
        override suspend fun setLastAutoBackupAt(epochMs: Long) {
            lastAt = epochMs
        }
    }

    private class FakeDestination : BackupDestination {
        val files = linkedMapOf<String, String>()
        var writeError: Exception? = null

        override suspend fun write(name: String, content: String) {
            writeError?.let { throw it }
            files[name] = content
        }

        override suspend fun list(): List<String> = files.keys.toList()

        override suspend fun delete(name: String) {
            files.remove(name)
        }
    }

    private class FakeSecretStore(private val password: String?) : SecretStore {
        override fun saveAutoBackupPassword(password: String) = Unit
        override fun autoBackupPassword(): String? = password
        override fun clearAutoBackupPassword() = Unit

        override fun saveBinanceKeys(apiKey: String, apiSecret: String) = Unit
        override fun binanceKeys(): Pair<String, String>? = null
        override fun hasBinanceKeys(): Boolean = false
        override fun clearBinanceKeys() = Unit

        override fun savePortalCredentials(institutionKey: String, user: String, password: String) = Unit
        override fun portalCredentials(institutionKey: String): Pair<String, String>? = null
        override fun clearPortalCredentials(institutionKey: String) = Unit

        override fun savePortalLink(institutionKey: String, link: PortalLink) = Unit
        override fun portalLink(institutionKey: String): PortalLink? = null
        override fun clearPortalLink(institutionKey: String) = Unit

        override fun saveDatabaseKey(key: ByteArray) = Unit
        override fun databaseKey(): ByteArray? = null
    }
}
