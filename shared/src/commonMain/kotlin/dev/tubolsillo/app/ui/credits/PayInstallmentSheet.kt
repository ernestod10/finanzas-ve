package dev.tubolsillo.app.ui.credits

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.MinorText
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.InstallmentLine
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.theme.TNUM
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class PayTarget(
    val item: CreditItem,
    val line: InstallmentLine,
    val suggested: Boolean = false,
)

private enum class PayMode { LINK, ACCOUNT, MARK }

private data class MismatchPrompt(
    val paidMinor: Long,
    val onConfirm: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PayInstallmentSheet(
    target: PayTarget,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onLoadCandidates: suspend (Int) -> List<InstallmentPaymentMatcher.Candidate>,
    onConvert: suspend (Long, String, String) -> Long?,
    onLink: (Long, Boolean) -> Unit,
    onRegister: (Long, String, String, Boolean) -> Unit,
    onMark: () -> Unit,
) {
    val line = target.line
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetScope = rememberCoroutineScope()
    var pendingMismatch by remember(line.id) {
        mutableStateOf<MismatchPrompt?>(null)
    }
    var mode by remember(line.id) {
        mutableStateOf(
            if (target.suggested && line.suggestedPayment != null) PayMode.LINK else PayMode.ACCOUNT
        )
    }
    var userChoseMode by remember(line.id) { mutableStateOf(false) }
    var candidates by remember(line.id) {
        mutableStateOf<List<InstallmentPaymentMatcher.Candidate>?>(null)
    }
    var expanded by remember(line.id) { mutableStateOf(false) }
    var selectedTx by remember(line.id) {
        mutableStateOf(line.suggestedPayment?.transactionId?.takeIf { target.suggested })
    }
    var sourceId by remember {
        mutableStateOf(
            accounts.firstOrNull { it.currency.equals(line.currency, ignoreCase = true) }?.id
                ?: accounts.firstOrNull()?.id
        )
    }
    var amountText by remember { mutableStateOf("") }
    var equivalent by remember { mutableStateOf<String?>(null) }
    val source = accounts.firstOrNull { it.id == sourceId }

    LaunchedEffect(sourceId, line.id) {
        val acc = accounts.firstOrNull { it.id == sourceId } ?: return@LaunchedEffect
        val converted = if (acc.currency.equals(line.currency, ignoreCase = true)) {
            line.amountMinor
        } else {
            onConvert(line.amountMinor, line.currency, acc.currency)
        }
        amountText = converted?.let { MinorText.of(it, Currency.of(acc.currency)) } ?: ""
        equivalent = if (acc.currency.equals(line.currency, ignoreCase = true)) {
            null
        } else {
            "Equivale a " + MoneyFormatter.formatMinor(line.amountMinor, line.currency)
        }
    }

    LaunchedEffect(line.id, expanded) {
        val firstLoad = candidates == null
        val loaded = onLoadCandidates(if (expanded) 30 else 20)
        candidates = loaded
        if (firstLoad && !userChoseMode) {
            mode = if (loaded.isEmpty()) PayMode.ACCOUNT else PayMode.LINK
        }
        if (selectedTx == null || loaded.none { it.transactionId == selectedTx }) {
            val preferred = line.suggestedPayment?.transactionId?.takeIf { target.suggested }
            selectedTx = loaded.firstOrNull { it.transactionId == preferred }?.transactionId
                ?: loaded.firstOrNull { it.matches }?.transactionId
                ?: loaded.firstOrNull()?.transactionId
        }
        if (loaded.isEmpty() && mode == PayMode.LINK) mode = PayMode.ACCOUNT
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("Pagar cuota", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = line.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(
                text = "Cuota " + line.numberInGroup + " de " + line.groupSize + " · " +
                    MoneyFormatter.formatMinor(line.amountMinor, line.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (line.isOverdue) {
                    "Venció hace " + overdueLabel(line.overdueDays!!)
                } else {
                    "Vence " + formatDate(line.dueAt)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (line.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            PayOptionRow(
                selected = mode == PayMode.LINK,
                title = "Vincular a un pago de mi banco",
                onSelect = {
                    userChoseMode = true
                    mode = PayMode.LINK
                },
            )
            if (mode == PayMode.LINK) {
                val loaded = candidates
                if (loaded == null) {
                    Text(
                        text = "Buscando pagos parecidos...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                    )
                } else if (loaded.isEmpty()) {
                    Text(
                        text = "No encontramos pagos parecidos en tus cuentas. " +
                            "Puedes registrarlo desde una cuenta.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                    )
                } else {
                    loaded.forEach { candidate ->
                        CandidateRow(
                            candidate = candidate,
                            selected = selectedTx == candidate.transactionId,
                            installmentCurrency = line.currency,
                            onSelect = { selectedTx = candidate.transactionId },
                        )
                    }
                    if (!expanded) {
                        TextButton(
                            onClick = { expanded = true },
                            contentPadding = PaddingValues(horizontal = 0.dp),
                            modifier = Modifier.padding(start = 44.dp),
                        ) { Text("Ver más") }
                    }
                }
            }

            PayOptionRow(
                selected = mode == PayMode.ACCOUNT,
                title = "Registrar el pago desde una cuenta",
                onSelect = {
                    userChoseMode = true
                    mode = PayMode.ACCOUNT
                },
            )
            if (mode == PayMode.ACCOUNT) {
                if (accounts.isEmpty()) {
                    Text(
                        text = "No hay cuentas líquidas para pagar. Agrega una cuenta primero.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                    )
                } else {
                    accounts.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = acc.id == sourceId,
                                    role = Role.RadioButton,
                                    onClick = { sourceId = acc.id },
                                )
                                .padding(start = 44.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = acc.id == sourceId, onClick = null)
                            Spacer(Modifier.size(8.dp))
                            Text(
                                text = acc.name,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = acc.currency,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (acc.id == sourceId) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                AmountField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = "Monto (" + (source?.currency ?: line.currency) + ")",
                    currencyCode = source?.currency ?: line.currency,
                    modifier = Modifier.padding(start = 44.dp, end = 4.dp),
                )
                equivalent?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 44.dp, top = 4.dp),
                    )
                }
            }

            PayOptionRow(
                selected = mode == PayMode.MARK,
                title = "Solo marcarla como pagada",
                onSelect = {
                    userChoseMode = true
                    mode = PayMode.MARK
                },
            )
            if (mode == PayMode.MARK) {
                Text(
                    text = "No registra ningún movimiento: úsalo si el pago ya aparece en la cuenta.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                )
            }

            Spacer(Modifier.height(8.dp))
            val canConfirm = when (mode) {
                PayMode.LINK -> selectedTx != null
                PayMode.ACCOUNT -> sourceId != null && amountText.isNotBlank()
                PayMode.MARK -> true
            }
            PrimaryButton(
                onClick = {
                    when (mode) {
                        PayMode.LINK -> {
                            val id = selectedTx ?: return@PrimaryButton
                            val candidate = candidates?.firstOrNull { it.transactionId == id }
                            val paidMinor = candidate?.amountInInstallmentCurrencyMinor
                            if (paidMinor != null && !InstallmentPaymentMatcher.amountMatches(
                                    paidMinor,
                                    line.amountMinor,
                                    line.currency,
                                )
                            ) {
                                pendingMismatch = MismatchPrompt(paidMinor) { onLink(id, true) }
                            } else {
                                onLink(id, false)
                            }
                        }
                        PayMode.ACCOUNT -> {
                            val id = sourceId
                            val currency = source?.currency
                            if (id != null && currency != null) {
                                val typed = AmountNormalizer.parseMinor(amountText, currency)
                                sheetScope.launch {
                                    val converted = when {
                                        typed == null -> null
                                        currency.equals(line.currency, ignoreCase = true) -> typed
                                        else -> onConvert(typed, currency, line.currency)
                                    }
                                    if (converted != null && !InstallmentPaymentMatcher.amountMatches(
                                            converted,
                                            line.amountMinor,
                                            line.currency,
                                        )
                                    ) {
                                        pendingMismatch = MismatchPrompt(converted) {
                                            onRegister(id, amountText, currency, true)
                                        }
                                    } else {
                                        onRegister(id, amountText, currency, false)
                                    }
                                }
                            }
                        }
                        PayMode.MARK -> onMark()
                    }
                },
                enabled = canConfirm,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Confirmar") }
        }
    }

    pendingMismatch?.let { prompt ->
        AlertDialog(
            onDismissRequest = { pendingMismatch = null },
            title = { Text("El pago no coincide") },
            text = {
                Text(
                    "El pago es de " +
                        MoneyFormatter.formatMinor(prompt.paidMinor, line.currency) +
                        " y la cuota de " +
                        MoneyFormatter.formatMinor(line.amountMinor, line.currency) +
                        ". ¿Marcarla como pagada igual?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val action = prompt.onConfirm
                        pendingMismatch = null
                        action()
                    },
                ) { Text("Marcar igual") }
            },
            dismissButton = {
                TextButton(onClick = { pendingMismatch = null }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun PayOptionRow(
    selected: Boolean,
    title: String,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Text(title, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CandidateRow(
    candidate: InstallmentPaymentMatcher.Candidate,
    selected: Boolean,
    installmentCurrency: String,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 44.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.accountName + " · " + formatDate(candidate.occurredAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = candidate.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.size(8.dp))
        Column(
            modifier = Modifier.widthIn(max = 110.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = MoneyFormatter.formatMinor(abs(candidate.amountMinor), candidate.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
            if (!candidate.currency.equals(installmentCurrency, ignoreCase = true)) {
                Text(
                    text = "≈ " + MoneyFormatter.formatMinor(
                        candidate.amountInInstallmentCurrencyMinor,
                        installmentCurrency,
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
            if (candidate.matches) {
                Text(
                    text = "Coincide",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

internal fun overdueLabel(days: Int): String =
    days.toString() + if (days == 1) " día" else " días"
