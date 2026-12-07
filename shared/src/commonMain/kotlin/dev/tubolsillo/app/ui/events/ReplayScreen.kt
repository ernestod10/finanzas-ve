package dev.tubolsillo.app.ui.events

import org.koin.compose.viewmodel.koinViewModel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.domain.model.CaptureOutcome
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.theme.TubolsilloColors

/**
 * Reproceso de depuración: pega un SMS/push real, corre el pipeline completo y
 * muestra el veredicto. Es el bucle de ajuste de lectores: si un mensaje de un
 * banco no se reconoce, se pega aquí, se ajusta el lector y se prueba de nuevo.
 */
@Composable
fun ReplayScreen(
    onBack: () -> Unit,
    viewModel: EventsViewModel = koinViewModel(),
) {
    var text by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf<CaptureOutcome?>(null) }

    IOSScreen(title = "Reprocesar", onBack = onBack) {
        item(key = "content") {
            Column(modifier = Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Texto crudo de la notificación") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                PrimaryButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        viewModel.replay(text) { result ->
                            outcome = result
                        }
                    },
                    modifier = Modifier.padding(top = 12.dp),
                ) { Text("Procesar") }

                outcome?.let { result ->
                    val message = when (result) {
                        is CaptureOutcome.Parsed -> "Leído — transacción #${result.transactionId}"
                        CaptureOutcome.Duplicate -> "Duplicado — ya existía"
                        CaptureOutcome.Unmatched -> "Sin coincidencia"
                        is CaptureOutcome.Failed -> "Falló: ${result.error}"
                    }
                    val color = when (result) {
                        is CaptureOutcome.Parsed -> TubolsilloColors.positive
                        CaptureOutcome.Duplicate -> MaterialTheme.colorScheme.onSurfaceVariant
                        CaptureOutcome.Unmatched -> TubolsilloColors.negative
                        is CaptureOutcome.Failed -> TubolsilloColors.negative
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = color,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        text = "El evento crudo quedó guardado en Capturas; si no tiene coincidencia, " +
                            "cópialo para afinar el lector de su banco.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
