package dev.tubolsillo.app.ui.events

import org.koin.compose.viewmodel.koinViewModel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.entity.CaptureEventEntity
import dev.tubolsillo.app.domain.model.ParseStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.ui.components.HeaderAction
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.TubolsilloCard
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.components.formatTime
import dev.tubolsillo.app.ui.theme.TubolsilloColors

/**
 * Log de capturas crudas: cada SMS/push con su veredicto. Es la mina de oro
 * del tuning de lectores y la red de seguridad: el raw nunca se pierde.
 */
@Composable
fun EventsScreen(
    onBack: () -> Unit,
    onReplayClick: () -> Unit,
    viewModel: EventsViewModel = koinViewModel(),
) {
    val events by viewModel.events.collectAsState()

    IOSScreen(
        title = "Capturas",
        onBack = onBack,
        actions = { HeaderAction("Reprocesar", onClick = onReplayClick) },
    ) {
        if (events.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                Text(
                    text = "Aún no hay capturas. Cuando llegue una notificación de un banco, aparecerá aquí.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
            }
        }
        items(
            items = events,
            key = { it.id },
            contentType = { "event" },
        ) { event ->
            EventCard(event)
        }
    }
}

@Composable
private fun EventCard(event: CaptureEventEntity) {
    val status = event.parseStatus
    val statusColor = when (status) {
        ParseStatus.PARSED.key -> TubolsilloColors.positive
        ParseStatus.DUPLICATE.key, ParseStatus.IGNORED.key, ParseStatus.PARSING.key ->
            MaterialTheme.colorScheme.onSurfaceVariant
        ParseStatus.UNMATCHED.key, ParseStatus.FAILED.key -> TubolsilloColors.negative
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    TubolsilloCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column {
            Text(
                text = SourceType.fromKey(event.source).displayName +
                    " · " + formatDate(event.capturedAt) + " " + formatTime(event.capturedAt) +
                    (event.sender?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = event.rawText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                text = parseStatusLabel(status) + (event.errorMessage?.let { ": $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Traduce el estado crudo del pipeline a texto para el usuario. */
private fun parseStatusLabel(status: String): String = when (ParseStatus.fromKey(status)) {
    ParseStatus.PARSED -> "Leído"
    ParseStatus.IGNORED -> "Ignorado"
    ParseStatus.DUPLICATE -> "Duplicado"
    ParseStatus.FAILED -> "Falló"
    ParseStatus.UNMATCHED -> "Sin coincidencia"
    ParseStatus.PARSING -> "Procesando"
}
