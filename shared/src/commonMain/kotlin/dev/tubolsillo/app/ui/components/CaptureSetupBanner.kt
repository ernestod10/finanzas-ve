package dev.tubolsillo.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.platform.CaptureSetupPreferences
import dev.tubolsillo.app.core.platform.rememberPermissionActions
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import dev.tubolsillo.app.ui.theme.TubolsilloShapes
import kotlinx.coroutines.launch

/** Días que el aviso queda oculto cuando el usuario lo descarta. */
const val CAPTURE_BANNER_DISMISS_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

/**
 * Decide si el aviso de configuración de captura debe verse: falta el acceso a
 * notificaciones y no se descartó en los últimos siete días.
 */
fun shouldShowCaptureSetupBanner(
    notificationListener: Boolean,
    dismissedUntilMs: Long?,
    nowMs: Long,
): Boolean = !notificationListener && (dismissedUntilMs == null || nowMs >= dismissedUntilMs)

/**
 * Aviso compacto para Inicio: recuerda que la captura automática está apagada.
 * "Activar" abre el ajuste del sistema; la X lo oculta por siete días.
 */
@Composable
fun CaptureSetupBanner(modifier: Modifier = Modifier) {
    val permissions = rememberPermissionActions()
    val dismissedUntil by CaptureSetupPreferences.bannerDismissedUntil.collectAsState()
    val now = nowMillis()
    if (!shouldShowCaptureSetupBanner(
            notificationListener = permissions.state.notificationListener,
            dismissedUntilMs = dismissedUntil,
            nowMs = now,
        )
    ) {
        return
    }
    val scope = rememberCoroutineScope()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = TubolsilloShapes.card,
        color = TubolsilloColors.card,
        border = BorderStroke(1.dp, TubolsilloColors.cardBorder),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "La captura automática está apagada",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Actívala para registrar los movimientos de tus bancos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { permissions.openNotificationAccessSettings() }) {
                Text("Activar", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = {
                    scope.launch {
                        CaptureSetupPreferences.dismissBannerUntil(now + CAPTURE_BANNER_DISMISS_MILLIS)
                    }
                },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Descartar por 7 días",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
