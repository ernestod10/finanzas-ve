package dev.tubolsillo.app.data.source.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.core.platform.BackupPermissionLostException
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.AutoBackupRunner

/**
 * Respaldo automático periódico (1 o 7 días según la frecuencia elegida).
 * Lee sus dependencias del grafo Koin; el programador vive en WorkManagerScheduler.
 */
class AutoBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = sharedKoin<SettingsRepository>()
        if (!settings.isAutoBackupEnabled()) return Result.success()

        val result = sharedKoin<AutoBackupRunner>().run()
        val error = result.exceptionOrNull()
        return when {
            result.isSuccess -> Result.success()
            // Sin contraseña o sin permiso, reintentar no lo va a resolver.
            error is BackupPermissionLostException -> Result.success()
            error?.message == MISSING_PASSWORD -> Result.success()
            runAttemptCount >= MAX_ATTEMPTS -> Result.success()
            else -> Result.retry()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val MISSING_PASSWORD = "Falta la contraseña del respaldo automático"
    }
}
