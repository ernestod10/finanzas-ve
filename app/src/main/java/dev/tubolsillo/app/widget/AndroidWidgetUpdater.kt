package dev.tubolsillo.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.tubolsillo.app.core.platform.WidgetUpdater

/**
 * Implementación Android de [WidgetUpdater]: pide a cada proveedor que
 * repinte. No abre la base aquí; cada proveedor espera a DatabaseBootstrap y
 * lee en IO. Si no hay widgets instalados no hace nada.
 */
class AndroidWidgetUpdater(context: Context) : WidgetUpdater {

    private val context = context.applicationContext

    override suspend fun refresh() {
        requestUpdate(RatesWidgetProvider::class.java)
        requestUpdate(SafeToSpendWidgetProvider::class.java)
        requestUpdate(QuickExpenseWidgetProvider::class.java)
    }

    private fun requestUpdate(provider: Class<*>) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids.isEmpty()) return
        context.sendBroadcast(
            Intent(context, provider)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        )
    }
}
