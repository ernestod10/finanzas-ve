package dev.tubolsillo.app.data.source.savings

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.SavingsAutoContributionRunner

/**
 * Aporte mensual automático de metas de ahorro. Corre una vez al día y solo
 * actúa si hay alguna meta con aporte mensual activo y hoy llegó su día.
 */
class SavingsAutoContributionWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = sharedKoin<SettingsRepository>()
        if (settings.savingsAutoContributionsNow().none { it.enabled }) return Result.success()
        runCatching { sharedKoin<SavingsAutoContributionRunner>().runDue() }
        return Result.success()
    }
}
