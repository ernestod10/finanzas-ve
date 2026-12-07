package dev.tubolsillo.app.data.source.rates

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.domain.repo.RatesRefresher

/**
 * Refresco periódico de tasas en segundo plano. Toma el [RatesRefresher] del
 * grafo Koin. Si no hay red ni caché, devuelve [Result.retry]: WorkManager
 * aplica el backoff exponencial configurado en el pedido periódico.
 */
class RatesWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val result = runCatching { sharedKoin<RatesRefresher>().refreshDetailed() }.getOrNull()
        return when {
            result != null -> Result.success()
            runAttemptCount >= MAX_ATTEMPTS -> Result.success()
            else -> Result.retry()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
    }
}
