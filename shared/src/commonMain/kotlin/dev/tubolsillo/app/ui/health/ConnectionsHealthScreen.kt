package dev.tubolsillo.app.ui.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.DatabaseProtection
import dev.tubolsillo.app.domain.repo.SourceHealth
import dev.tubolsillo.app.domain.repo.SyncHealthState
import dev.tubolsillo.app.domain.repo.state
import dev.tubolsillo.app.ui.components.DisclosureChevron
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupRow
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.relativeTime
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import org.koin.compose.viewmodel.koinViewModel

/**
 * Estado de las conexiones: qué fuente sincronizó bien, cuál viene fallando y
 * el resumen de capturas de la última semana. Nada de datos sensibles: solo
 * tiempos y mensajes breves ya traducidos.
 */
@Composable
fun ConnectionsHealthScreen(
    onBack: () -> Unit,
    onEventsClick: () -> Unit,
    viewModel: ConnectionsHealthViewModel = koinViewModel(),
) {
    val sources by viewModel.sources.collectAsState()
    val captures by viewModel.captures.collectAsState()
    val security by viewModel.security.collectAsState()
    val retrying by viewModel.retrying.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }

    IOSScreen(title = "Estado de conexiones", onBack = onBack) {
        val securityState = security
        if (securityState.protection != DatabaseProtection.ENCRYPTED) {
            item(key = "security-h") { GroupHeader("Seguridad de la base de datos") }
            item(key = "security") {
                GroupedGroup {
                    GroupRow {
                        Text(
                            text = securityState.message ?: "Cifrado pendiente.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TubolsilloColors.negative,
                        )
                    }
                }
            }
        }
        val sourceList = sources
        when {
            sourceList == null -> item(key = "sources-loading") {
                LoadingGroup("Cargando estado de conexiones…")
            }
            sourceList.isEmpty() -> item(key = "empty") {
                GroupedGroup {
                    GroupRow {
                        Text(
                            text = "Sin conexiones registradas",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = "Aquí aparecerá el resultado de cada sincronización cuando la app consulte una fuente.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            else -> sourceList.forEach { source ->
                item(key = "h-" + source.source) { GroupHeader(source.title) }
                item(key = "c-" + source.source) {
                    SourceCard(
                        item = source,
                        retrying = retrying == source.source,
                        canRetry = viewModel.canRetry(source.source),
                        onRetry = { viewModel.retry(source.source) },
                    )
                }
            }
        }

        item(key = "captures-h") { GroupHeader("Capturas de los últimos 7 días") }
        val summary = captures
        if (summary == null) {
            item(key = "captures-loading") { LoadingGroup("Cargando capturas…") }
        } else {
            item(key = "captures") { CapturesSummary(summary, onEventsClick) }
            item(key = "captures-f") {
                if (summary.isEmpty) {
                    GroupFooter("Sin capturas en los últimos 7 días.")
                } else {
                    GroupFooter("El detalle completo está en Capturas.")
                }
            }
        }
    }
}

@Composable
private fun LoadingGroup(text: String) {
    GroupedGroup {
        GroupRow {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SourceCard(
    item: SourceHealthItem,
    retrying: Boolean = false,
    canRetry: Boolean = false,
    onRetry: () -> Unit = {},
) {
    val status = item.health.state()
    val color = statusColor(status)
    GroupedGroup {
        GroupRow(leading = { StatusDot(color) }) {
            Text(
                text = statusLabel(status),
                style = MaterialTheme.typography.titleMedium,
                color = color,
            )
            Text(
                text = detailLabel(item.health, status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item.health.lastError?.let { error ->
            GroupSeparator()
            GroupRow {
                Text(
                    text = "Último error",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TubolsilloColors.negative,
                )
            }
        }
        if (canRetry && status != SyncHealthState.OK) {
            GroupSeparator()
            GroupRow(
                trailing = {
                    if (retrying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Reintentar") }
                    }
                },
            ) {
                Text(
                    text = if (status == SyncHealthState.NEVER_SYNCED) {
                        "Todavía no se sincronizó. Puedes intentarlo ahora."
                    } else {
                        "La última sincronización falló. Puedes intentarlo de nuevo."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CapturesSummary(summary: CaptureWindowSummary, onEventsClick: () -> Unit) {
    GroupedGroup {
        CaptureCountRow("Leídas", summary.parsed, TubolsilloColors.positive)
        GroupSeparator()
        CaptureCountRow(
            "Sin coincidencia",
            summary.unmatched,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        GroupSeparator()
        CaptureCountRow("Fallidas", summary.failed, TubolsilloColors.negative)
        GroupSeparator()
        GroupRow(onClick = onEventsClick, trailing = { DisclosureChevron() }) {
            Text(
                text = "Ver capturas",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun CaptureCountRow(label: String, count: Int, color: Color) {
    GroupRow(
        trailing = {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium,
                color = color,
                fontWeight = FontWeight.SemiBold,
            )
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color, CircleShape),
    )
}

@Composable
private fun statusColor(status: SyncHealthState): Color = when (status) {
    SyncHealthState.OK -> TubolsilloColors.positive
    SyncHealthState.FAILING -> TubolsilloColors.negative
    SyncHealthState.NEVER_SYNCED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusLabel(status: SyncHealthState): String = when (status) {
    SyncHealthState.OK -> "Correcto"
    SyncHealthState.FAILING -> "Con fallas"
    SyncHealthState.NEVER_SYNCED -> "Nunca sincronizado"
}

private fun detailLabel(health: SourceHealth, status: SyncHealthState): String {
    val attempts = failureAttemptsLabel(health, status)
    val timing = timingLabel(health)
    return if (attempts != null) "$attempts · $timing" else timing
}

private fun failureAttemptsLabel(health: SourceHealth, status: SyncHealthState): String? {
    if (status != SyncHealthState.FAILING || health.consecutiveFailures <= 1) return null
    return if (health.consecutiveFailures > 10) {
        "Más de 10 intentos seguidos"
    } else {
        "${health.consecutiveFailures} intentos seguidos"
    }
}

private fun timingLabel(health: SourceHealth): String = when {
    health.lastSuccessAt != null ->
        "Última sincronización correcta: " + relativeTime(health.lastSuccessAt)
    health.lastAttemptAt != null ->
        "Último intento: " + relativeTime(health.lastAttemptAt)
    else -> "Aún sin intentos"
}
