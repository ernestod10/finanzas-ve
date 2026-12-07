package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.crypto.SecretStore
import dev.tubolsillo.app.core.platform.BackupDestination
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.backup.AutoBackupEncryptor
import dev.tubolsillo.app.domain.backup.AutoBackupExporter
import dev.tubolsillo.app.domain.backup.AutoBackupSettings
import dev.tubolsillo.app.domain.backup.BackupRotation
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.SyncHealthSources
import kotlin.coroutines.cancellation.CancellationException

/**
 * Respaldo automático: exporta, cifra con la contraseña guardada, escribe en
 * la carpeta elegida, rota los archivos viejos y registra el resultado.
 * Si no hay contraseña falla: nunca deja el JSON en claro.
 */
class AutoBackupRunner(
    private val exporter: AutoBackupExporter,
    private val cipher: AutoBackupEncryptor,
    private val secretStore: SecretStore,
    private val settings: AutoBackupSettings,
    private val destination: BackupDestination,
    private val syncHealth: SyncHealthRepository,
    private val clock: () -> Long = { nowMillis() },
    private val zone: kotlinx.datetime.TimeZone = kotlinx.datetime.TimeZone.currentSystemDefault(),
) {

    suspend fun run(): Result<String> {
        syncHealth.recordAttempt(SyncHealthSources.BACKUP)

        val password = secretStore.autoBackupPassword()
        if (password.isNullOrBlank()) {
            val message = "Falta la contraseña del respaldo automático"
            syncHealth.recordFailure(SyncHealthSources.BACKUP, message)
            return Result.failure(IllegalStateException(message))
        }

        return try {
            val json = exporter.exportJson()
            val encrypted = cipher.encrypt(json, password)
            val now = clock()
            val fileName = BackupRotation.nameFor(now, zone)

            destination.write(fileName, encrypted)
            try {
                BackupRotation.namesToDelete(destination.list()).forEach { destination.delete(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // La rotación es mantenimiento: un fallo al borrar no invalida
                // el respaldo que ya quedó escrito.
            }

            settings.setLastAutoBackupAt(now)
            syncHealth.recordSuccess(SyncHealthSources.BACKUP)
            Result.success(fileName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            syncHealth.recordFailure(
                SyncHealthSources.BACKUP,
                e.message ?: "No se pudo hacer el respaldo automático",
            )
            Result.failure(e)
        }
    }
}
