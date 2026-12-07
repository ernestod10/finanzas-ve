package dev.tubolsillo.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import dev.tubolsillo.app.MainActivity
import dev.tubolsillo.app.R
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.ui.theme.AppAccent
import androidx.compose.ui.graphics.toArgb

/** Colores de DESIGN.md que RemoteViews no puede tomar del tema Compose. */
internal data class WidgetPalette(
    val dark: Boolean,
    val ink: Int,
    val muted: Int,
    val accent: Int,
    val positive: Int,
    val negative: Int,
    val backgroundRes: Int,
    val keyRes: Int,
)

internal suspend fun widgetPalette(context: Context, settings: SettingsRepository?): WidgetPalette {
    // Lectura directa del DataStore: el widget puede correr antes de que los
    // StateFlow tengan su primer valor y no debe usar el default del flujo.
    val mode = runCatching { settings?.currentDarkMode() }.getOrNull()
    val accentKey = runCatching { settings?.currentAccentColor() }.getOrNull()
    val dark = when (mode) {
        "DARK" -> true
        "LIGHT" -> false
        else -> isSystemDark(context)
    }
    val accent = AppAccent.fromKey(accentKey)
        .let { if (dark) it.primaryDark else it.primaryLight }
        .toArgb()
    return WidgetPalette(
        dark = dark,
        ink = if (dark) 0xFFF7F9F8.toInt() else 0xFF050505.toInt(),
        muted = if (dark) 0xFFA8B0AC.toInt() else 0xFF6A707D.toInt(),
        accent = accent,
        positive = if (dark) 0xFF5FD6A6.toInt() else 0xFF0E7A54.toInt(),
        negative = if (dark) 0xFFFF8A7A.toInt() else 0xFFC0392B.toInt(),
        backgroundRes = if (dark) R.drawable.widget_background_dark else R.drawable.widget_background,
        keyRes = if (dark) R.drawable.widget_key_dark else R.drawable.widget_key,
    )
}

internal fun isSystemDark(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

/** Abre la app en el destino indicado; los extras los consume MainActivity. */
internal fun openAppPendingIntent(
    context: Context,
    requestCode: Int,
    extra: String? = null,
): PendingIntent {
    val intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (extra != null) intent.putExtra(extra, true)
    return PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
