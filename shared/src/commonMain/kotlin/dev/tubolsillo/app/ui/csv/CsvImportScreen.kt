package dev.tubolsillo.app.ui.csv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.platform.rememberCsvImportPicker
import dev.tubolsillo.app.data.source.csv.CsvImportResult
import dev.tubolsillo.app.data.source.csv.CsvMappingTemplates
import dev.tubolsillo.app.data.source.csv.CsvRow
import dev.tubolsillo.app.data.source.csv.CsvTemplate
import dev.tubolsillo.app.domain.ai.AnalyzerAvailability
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupRow
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.SecondaryButton
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloShapes
import org.koin.compose.viewmodel.koinViewModel

/**
 * Importa un estado de cuenta CSV: elegir archivo, plantilla (manual o
 * detectada con IA), cuenta destino, revisar la vista previa e importar.
 */
@Composable
fun CsvImportScreen(
    onBack: () -> Unit,
    viewModel: CsvImportViewModel = koinViewModel(),
) {
    val accounts by viewModel.accounts.collectAsState()
    val fileName by viewModel.fileName.collectAsState()
    val selectedAccountId by viewModel.selectedAccountId.collectAsState()
    val selectedTemplate by viewModel.selectedTemplate.collectAsState()
    val preview by viewModel.preview.collectAsState()
    val totalRows by viewModel.totalRows.collectAsState()
    val parseError by viewModel.parseError.collectAsState()
    val availability by viewModel.availability.collectAsState()
    val aiBusy by viewModel.aiBusy.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val result by viewModel.result.collectAsState()

    val pickFile = rememberCsvImportPicker { content, name ->
        viewModel.loadFile(content, name)
    }

    val canImport = !busy && selectedAccountId != null && selectedTemplate != null &&
        totalRows > 0 && parseError == null

    IOSScreen(title = "Importar CSV", onBack = onBack) {
        message?.let { current ->
            item(key = "message") {
                MessageCard(current, viewModel::dismissMessage)
            }
        }

        item(key = "file-h") { GroupHeader("Archivo") }
        item(key = "file") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SecondaryButton(
                    onClick = pickFile,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !aiBusy,
                ) {
                    Text(if (fileName == null) "Elegir archivo CSV" else "Cambiar archivo")
                }
                fileName?.let { name ->
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        item(key = "template-h") { GroupHeader("Plantilla") }
        item(key = "template") {
            GroupedGroup {
                viewModel.templates.forEachIndexed { index, template ->
                    SelectableRow(
                        title = template.displayName,
                        selected = selectedTemplate?.id == template.id,
                        onClick = { viewModel.selectTemplate(template) },
                    )
                    if (index != viewModel.templates.lastIndex) GroupSeparator()
                }
                GroupSeparator()
                SelectableRow(
                    title = "Detectar columnas con IA",
                    subtitle = if (availability == AnalyzerAvailability.AVAILABLE) {
                        "Reconoce fecha, concepto y monto"
                    } else {
                        "Requiere el modelo de lenguaje (Menú → Aplicación)"
                    },
                    selected = selectedTemplate?.id == CsvMappingTemplates.AI_TEMPLATE_ID,
                    enabled = availability == AnalyzerAvailability.AVAILABLE,
                    busy = aiBusy,
                    onClick = viewModel::detectWithAi,
                )
            }
        }
        item(key = "template-f") {
            GroupFooter("La detección con IA analiza solo el encabezado y cinco filas, aquí en el teléfono.")
        }

        item(key = "account-h") { GroupHeader("Cuenta destino") }
        item(key = "account") {
            if (accounts.isEmpty()) {
                GroupFooter("Crea una cuenta antes de importar.")
            } else {
                GroupedGroup {
                    accounts.forEachIndexed { index, account ->
                        SelectableRow(
                            title = account.name,
                            subtitle = account.currency,
                            selected = selectedAccountId == account.id,
                            onClick = { viewModel.selectAccount(account.id) },
                        )
                        if (index != accounts.lastIndex) GroupSeparator()
                    }
                }
            }
        }

        if (fileName != null) {
            item(key = "preview-h") { GroupHeader("Vista previa") }
            val template = selectedTemplate
            if (template == null) {
                item(key = "preview-none") {
                    GroupFooter("Elige una plantilla para ver los movimientos.")
                }
            } else if (parseError != null) {
                item(key = "preview-error") {
                    GroupFooter(parseError!!)
                }
            } else if (preview.isNotEmpty()) {
                item(key = "preview-count") {
                    GroupFooter(
                        totalRows.toString() + " movimientos detectados. " +
                            "Se muestran los primeros " + preview.size + "."
                    )
                }
                item(key = "preview") {
                    GroupedGroup {
                        preview.forEachIndexed { index, row ->
                            PreviewRow(row)
                            if (index != preview.lastIndex) GroupSeparator()
                        }
                    }
                }
            }
        }

        item(key = "import") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            ) {
                PrimaryButton(
                    onClick = viewModel::import,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canImport,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            if (totalRows > 0) "Importar $totalRows movimientos"
                            else "Importar movimientos"
                        )
                    }
                }
            }
        }

        result?.let { current ->
            item(key = "result") {
                ResultCard(current)
            }
        }

        item(key = "footer") {
            GroupFooter("El archivo se procesa en el teléfono. Nada se envía a un servidor.")
        }
    }
}

@Composable
private fun SelectableRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    GroupRow(
        onClick = if (enabled) onClick else null,
        trailing = {
            when {
                busy -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                selected -> Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Seleccionado",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PreviewRow(row: CsvRow) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.description,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatDate(row.occurredAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = MoneyFormatter.formatMinor(row.amountMinor, row.currency),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = TNUM,
            ),
            color = if (row.amountMinor < 0) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 130.dp),
        )
    }
}

@Composable
private fun ResultCard(result: CsvImportResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = TubolsilloShapes.tile,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = result.inserted.toString() + " nuevos, " +
                result.reconciled.toString() + " ya existían (conciliados), " +
                result.failed.toString() + " con error",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun MessageCard(message: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = TubolsilloShapes.tile,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text("Aceptar") }
        }
    }
}
