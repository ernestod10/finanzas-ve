package dev.tubolsillo.app.data.source.binance

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.domain.usecase.BudgetAlertMonitor

/**
 * Worker de sync de Binance sin Hilt: saca el [BinanceSync] del grafo Koin.
 * El factory se registra en TubolsilloApp vía Configuration.Provider.
 */
class BinanceWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val sync = sharedKoin<BinanceSync>()
        val result = sync.sync()
        // Si el proceso muere antes del debounce, el aviso igual sale ahora.
        runCatching { sharedKoin<BudgetAlertMonitor>().evaluateNow() }
        return when {
            result.isSuccess || result.error == "Sin llaves configuradas" -> Result.success()
            // Tras varios reintentos se deja que el trabajo periódico vuelva a
            // intentarlo en la próxima ventana, en vez de reintentar sin fin.
            runAttemptCount >= MAX_ATTEMPTS -> Result.success()
            else -> Result.retry()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
