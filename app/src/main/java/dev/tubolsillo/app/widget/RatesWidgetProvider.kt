package dev.tubolsillo.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.tubolsillo.app.R
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.repo.RatesRefresher
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.ui.widget.WidgetUi
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToLong

/**
 * Widget calculadora: se escribe un monto en dólares con el teclado del propio
 * widget y muestra el equivalente en bolívares a BCV y a Binance P2P.
 *
 * Los widgets no admiten campos de texto, así que el "campo" es un estado en
 * SharedPreferences: cada tecla envía un broadcast, se recalcula y se repinta
 * con `partialUpdateAppWidget`.
 *
 * Si el ajuste de privacidad oculta montos, el monto tecleado y los
 * equivalentes en bolívares no se pintan y el input persistido se limpia.
 */
class RatesWidgetProvider : AppWidgetProvider() {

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

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action != ACTION_KEY && action != ACTION_REFRESH) return
        // El receiver debe ser exportado para APPWIDGET_UPDATE. Las acciones
        // propias solo se aceptan con el token guardado en preferencias.
        if (!isTrusted(context, intent)) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_KEY -> {
                        val key = intent.getStringExtra(EXTRA_KEY)
                        val prefs = prefs(context)
                        val current = prefs.getString(KEY_INPUT, "") ?: ""
                        val next = when (key) {
                            KEY_DELETE -> current.dropLast(1)
                            KEY_COMMA ->
                                if (current.contains(',')) current
                                else if (current.isEmpty()) "0,"
                                else current + ","
                            else -> if (current.length < 12) current + key else current
                        }
                        prefs.edit().putString(KEY_INPUT, next).apply()
                        repaint(context)
                    }

                    ACTION_REFRESH -> {
                        // RatesRefresher avisa al WidgetUpdater al terminar: no
                        // se repinta otra vez aquí.
                        withTimeoutOrNull(READ_TIMEOUT_MS) {
                            runCatching { sharedKoin<RatesRefresher>().refresh() }
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun repaint(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, RatesWidgetProvider::class.java))
        if (ids.isEmpty()) return
        manager.updateAppWidget(ids, render(context))
    }

    private suspend fun render(context: Context): RemoteViews {
        val settings = runCatching { sharedKoin<SettingsRepository>() }.getOrNull()
        val snapshot = runCatching { settings?.currentRatesSnapshot() }.getOrNull()
        val bcv = snapshot?.bcvUsdBs ?: 0.0
        val p2p = snapshot?.p2pUsdtVes?.takeIf { it > 0 } ?: 0.0
        val model = WidgetUi.rates(snapshot, nowMillis())
        val showAmounts = runCatching { settings?.showAmountsInWidgets() }
            .getOrNull() ?: false

        val prefs = prefs(context)
        val raw = if (showAmounts) prefs.getString(KEY_INPUT, "") ?: "" else ""
        if (!showAmounts) prefs.edit().remove(KEY_INPUT).apply()
        val amount = raw.replace(',', '.').toDoubleOrNull() ?: 0.0

        val views = RemoteViews(context.packageName, R.layout.widget_rates)
        val palette = widgetPalette(context, settings)

        views.setInt(R.id.widget_root, "setBackgroundResource", palette.backgroundRes)
        listOf(
            R.id.key_0, R.id.key_1, R.id.key_2, R.id.key_3, R.id.key_4,
            R.id.key_5, R.id.key_6, R.id.key_7, R.id.key_8, R.id.key_9,
            R.id.key_comma, R.id.key_del,
        ).forEach { id ->
            views.setInt(id, "setBackgroundResource", palette.keyRes)
            views.setTextColor(id, palette.ink)
        }
        views.setTextColor(R.id.widget_input, if (showAmounts) palette.ink else palette.muted)
        views.setTextColor(R.id.widget_title, palette.muted)
        views.setTextColor(R.id.widget_rates, palette.muted)
        views.setTextColor(
            R.id.widget_status,
            if (model.stale) palette.negative else palette.muted,
        )
        views.setTextColor(R.id.widget_bcv, palette.ink)
        views.setTextColor(R.id.widget_p2p, palette.accent)
        views.setTextColor(R.id.widget_refresh, palette.accent)

        // El encabezado es solo informativo; el estado es el único toque que
        // abre Tasas para no duplicar anuncios de accesibilidad.
        views.setContentDescription(
            R.id.widget_title,
            "Tasas. " + model.ratesText + ". " + model.statusText,
        )
        views.setOnClickPendingIntent(
            R.id.widget_status,
            openAppPendingIntent(context, OPEN_RATES_REQUEST, dev.tubolsillo.app.MainActivity.EXTRA_OPEN_RATES),
        )
        views.setContentDescription(R.id.widget_status, "Abrir Tasas")

        views.setTextViewText(R.id.widget_title, "TASAS")
        views.setTextViewText(R.id.widget_rates, model.ratesText)
        views.setTextViewText(R.id.widget_status, model.statusText)
        views.setTextViewText(
            R.id.widget_input,
            if (showAmounts) "$ " + if (raw.isBlank()) "0" else raw else "Oculto",
        )
        views.setTextViewText(
            R.id.widget_bcv,
            if (showAmounts && bcv > 0) "Bs. " + bs(amount * bcv) else "—",
        )
        views.setTextViewText(
            R.id.widget_p2p,
            if (showAmounts && p2p > 0) "Bs. " + bs(amount * p2p) else "—",
        )

        // Teclado: cada tecla manda su acción; el estado vive en preferencias.
        val token = token(context)
        listOf(
            R.id.key_1 to "1", R.id.key_2 to "2", R.id.key_3 to "3",
            R.id.key_4 to "4", R.id.key_5 to "5", R.id.key_6 to "6",
            R.id.key_7 to "7", R.id.key_8 to "8", R.id.key_9 to "9",
            R.id.key_0 to "0", R.id.key_comma to KEY_COMMA, R.id.key_del to KEY_DELETE,
        ).forEachIndexed { index, (viewId, key) ->
            views.setOnClickPendingIntent(
                viewId,
                PendingIntent.getBroadcast(
                    context,
                    ACTION_KEY.hashCode() + index,
                    Intent(context, RatesWidgetProvider::class.java)
                        .setAction(ACTION_KEY)
                        .putExtra(EXTRA_KEY, key)
                        .putExtra(EXTRA_TOKEN, token),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }

        // Refrescar tasas sin abrir la app.
        views.setOnClickPendingIntent(
            R.id.widget_refresh,
            PendingIntent.getBroadcast(
                context,
                OPEN_RATES_REQUEST,
                Intent(context, RatesWidgetProvider::class.java)
                    .setAction(ACTION_REFRESH)
                    .putExtra(EXTRA_TOKEN, token),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        return views
    }

    private fun fallback(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_rates)

    private fun isTrusted(context: Context, intent: Intent): Boolean {
        val expected = prefs(context).getString(KEY_TOKEN, null) ?: return false
        return intent.getStringExtra(EXTRA_TOKEN) == expected
    }

    /** Token local: un broadcast externo no puede adivinarlo. */
    private fun token(context: Context): String {
        val prefs = prefs(context)
        prefs.getString(KEY_TOKEN, null)?.let { return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_TOKEN, generated).apply()
        return generated
    }

    /** Bolívares con dos decimales y separador de miles local. */
    private fun bs(value: Double): String =
        MoneyFormatter.formatMinor((value * 100).roundToLong(), "VES", withSymbol = false)

    private fun prefs(context: Context) =
        context.getSharedPreferences("rates_widget", Context.MODE_PRIVATE)

    companion object {
        private const val READ_TIMEOUT_MS = 8_000L
        private const val OPEN_RATES_REQUEST = 7
        private const val ACTION_KEY = "dev.tubolsillo.app.widget.KEY"
        private const val ACTION_REFRESH = "dev.tubolsillo.app.widget.REFRESH"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_TOKEN = "token"
        private const val KEY_TOKEN = "token"
        private const val KEY_DELETE = "DEL"
        private const val KEY_COMMA = ","
        private const val KEY_INPUT = "input"
    }
}
