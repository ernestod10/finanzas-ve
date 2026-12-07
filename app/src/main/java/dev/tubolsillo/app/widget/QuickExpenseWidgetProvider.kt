package dev.tubolsillo.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import dev.tubolsillo.app.MainActivity
import dev.tubolsillo.app.R
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.domain.repo.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Acción rápida de la pantalla de inicio: abre el alta de gasto directamente.
 * No lee datos ni abre la base; solo pinta el botón y su PendingIntent.
 */
class QuickExpenseWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val views = withTimeoutOrNull(READ_TIMEOUT_MS) {
                    runCatching { render(context) }.getOrElse { fallback(context) }
                } ?: fallback(context)
                appWidgetManager.updateAppWidget(appWidgetIds, views)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun render(context: Context): RemoteViews {
        val settings = runCatching { sharedKoin<SettingsRepository>() }.getOrNull()
        val palette = widgetPalette(context, settings)
        return RemoteViews(context.packageName, R.layout.widget_quick_expense).apply {
            setInt(R.id.widget_quick_root, "setBackgroundResource", palette.backgroundRes)
            setOnClickPendingIntent(R.id.widget_quick_button, openExpense(context))
        }
    }

    private fun fallback(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_quick_expense).apply {
            setOnClickPendingIntent(R.id.widget_quick_button, openExpense(context))
        }

    private fun openExpense(context: Context): android.app.PendingIntent =
        openAppPendingIntent(context, OPEN_EXPENSE_REQUEST, MainActivity.EXTRA_NEW_EXPENSE)

    private companion object {
        private const val READ_TIMEOUT_MS = 8_000L
        private const val OPEN_EXPENSE_REQUEST = 100
    }
}
