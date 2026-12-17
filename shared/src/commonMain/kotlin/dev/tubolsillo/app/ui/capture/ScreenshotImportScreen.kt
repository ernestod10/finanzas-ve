package dev.tubolsillo.app.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.platform.rememberReceiptScanner
import dev.tubolsillo.app.domain.receipts.BnplProvider
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.MoneyText
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.SecondaryButton
import dev.tubolsillo.app.ui.components.dayMonthLabel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Captura de una pantalla de Cashea o Ubii: se elige la captura, el OCR corre
 * en el teléfono, el parser arma las deudas y el usuario revisa antes de
 * importar. La importación se puede deshacer desde la snackbar.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ScreenshotImportScreen(
    onBack: () -> Unit,
    viewModel: ScreenshotImportViewModel = koinViewModel(),
) {
    val debts by viewModel.debts.collectAsState()
    val message by viewModel.message.collectAsState()
    val needsDetail by viewModel.needsDetail.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val imported by viewModel.imported.collectAsState()
    val snackbar = LocalSnackbar.current

    var rawText by remember { mutableStateOf<String?>(null) }
    var showRaw by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }

    val scan = rememberReceiptScanner { text, error ->
        scanError = error
        rawText = text
        showRaw = false
        // El proveedor se lee del ViewModel y no de una variable local: el
        // launcher recuerda el callback de una composición anterior y una
        // variable capturada se quedaría en null.
        val chosen = viewModel.provider.value
        if (chosen != null && !text.isNullOrBlank()) {
            viewModel.analyze(chosen, text)
        }
    }

    LaunchedEffect(imported) {
        if (imported.isNotEmpty()) {
            snackbar?.show(
                message = "Importado",
                actionLabel = "Deshacer",
                onAction = { viewModel.undo() },
            )
        }
    }

    IOSScreen(title = "Analizar captura", onBack = onBack) {
        item(key = "intro") {
            GroupFooter(
                "Se lee en tu teléfono; la imagen no sale del dispositivo. " +
                    "Después puedes corregir el comercio antes de importar."
            )
        }

        item(key = "cashea") {
            ProviderCard(
                title = "Cashea",
                subtitle = "Detalle de una compra con su plan de pagos",
                example = CASHEA_EXAMPLE,
                onPick = {
                    viewModel.chooseProvider(BnplProvider.CASHEA)
                    scanError = null
                    rawText = null
                    scan()
                },
            )
        }

        item(key = "ubii") {
            ProviderCard(
                title = "Ubii",
                subtitle = "Créditos pendientes con sus cuotas",
                example = UBII_EXAMPLE,
                onPick = {
                    viewModel.chooseProvider(BnplProvider.UBII)
                    scanError = null
                    rawText = null
                    scan()
                },
            )
        }

        scanError?.let { error ->
            item(key = "scan-error") {
                GroupFooter("No pude leer la foto: " + error)
            }
        }

        if (needsDetail) {
            item(key = "detail") {
                GroupFooter("Abre el detalle de cada compra y sube esa captura.")
            }
        }
        message?.takeIf { !needsDetail }?.let { text ->
            item(key = "message") { GroupFooter(text) }
        }

        if (rawText != null) {
            item(key = "raw") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    TextButton(
                        onClick = { showRaw = !showRaw },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (showRaw) "Ocultar texto leído" else "Ver texto leído") }
                    if (showRaw) {
                        Text(
                            text = rawText.orEmpty().take(2000),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    // La revisión va encima para que no se pierda al final del scroll.
    if (debts.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.clearReview() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Revisión",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                debts.forEachIndexed { index, draft ->
                    DebtCard(
                        draft = draft,
                        onMerchantChange = { viewModel.updateMerchant(index, it) },
                    )
                }
                message?.takeIf { !needsDetail }?.let { text ->
                    GroupFooter(text)
                }
                PrimaryButton(
                    onClick = { viewModel.importAll() },
                    enabled = !busy && debts.all { it.merchant.isNotBlank() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (busy) "Importando…" else "Importar")
                }
                TextButton(
                    onClick = { viewModel.clearReview() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Cancelar") }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    title: String,
    subtitle: String,
    example: String,
    onPick: () -> Unit,
) {
    GroupedGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.material3.Surface(
                shape = dev.tubolsillo.app.ui.theme.TubolsilloShapes.chip,
                color = dev.tubolsillo.app.ui.theme.TubolsilloColors.tileFill,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = example,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
            SecondaryButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = Icons.Filled.CameraAlt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Elegir captura")
            }
        }
    }
}

@Composable
private fun DebtCard(
    draft: ScreenshotImportViewModel.DebtDraft,
    onMerchantChange: (String) -> Unit,
) {
    val currency = draft.parsed.currencyCode
    val pending = draft.parsed.pendingInstallments.sumOf { it.amountMinor }

    GroupedGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft.merchant,
                onValueChange = onMerchantChange,
                label = { Text("Comercio") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            AmountRow("Total", draft.parsed.totalMinor, currency)
            GroupSeparator(insetStart = 0)
            AmountRow("Pendiente", pending, currency)
            draft.parsed.pendingInstallments.forEach { installment ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = dayMonthLabel(installment.dueAtMillis),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    MoneyText(
                        amountMinor = installment.amountMinor,
                        currency = currency,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                }
            }
            Text(
                text = "Cuenta destino: " + accountName(draft.parsed.provider) + " (USD)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AmountRow(label: String, amountMinor: Long, currency: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        MoneyText(
            amountMinor = amountMinor,
            currency = currency,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.widthIn(max = 140.dp),
        )
    }
}

private fun accountName(provider: BnplProvider): String = when (provider) {
    BnplProvider.CASHEA -> "Cashea"
    BnplProvider.UBII -> "Ubii"
}

private val CASHEA_EXAMPLE = """
    Tu compra en [Comercio]
    Orden #XXXXXX
    Comprado el 23 de noviembre
    ${'$'}XX.XX para terminar de pagar tu compra
    Precio total
    ${'$'}XXX.XX
    Tu plan de pagos
    Plan N cuotas
""".trimIndent()

private val UBII_EXAMPLE = """
    Ubii crédito personal
    Saldo disponible X,XX Bs
    CRÉDITOS PENDIENTES
    [Comercio]
    Próxima cuota: 23 nov
    ${'$'}XX,XX
    Cuota 1   Pagado   ${'$'}X,XX
    Cuota 2   23 nov   ${'$'}X,XX
""".trimIndent()
