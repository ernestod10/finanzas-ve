package dev.tubolsillo.app.ui.credits

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.MinorText
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.CreditsOverview
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentLine
import dev.tubolsillo.app.domain.model.PayoffPlanner
import dev.tubolsillo.app.domain.usecase.InstallmentPaymentMatcher
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.TubolsilloCard
import dev.tubolsillo.app.ui.components.dayLabel
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.components.initialsFor
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Créditos: todo lo que se debe, con cuánto y cuándo.
 *
 * El número protagonista de cada línea es el disponible; la deuda va debajo.
 * Si una línea BNPL no tiene límite, se muestra la deuda ("Debes") y se pide
 * el límite para poder calcular el disponible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditsScreen(
    onBack: () -> Unit,
    onOpenAccount: (Long) -> Unit,
    viewModel: CreditsViewModel = koinViewModel(),
) {
    val overview by viewModel.overview.collectAsState()
    val liquidAccounts by viewModel.liquidAccounts.collectAsState()
    var editingLimit by remember { mutableStateOf<CreditItem?>(null) }
    var showCashea by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf<PayTarget?>(null) }
    var unpaying by remember { mutableStateOf<InstallmentLine?>(null) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    // Los mensajes del modelo (errores de validación, compra agregada) van a la
    // snackbar; un footer que no se limpia nunca era ruido.
    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbar?.show(message)
        }
    }

    IOSScreen(title = "Créditos", onBack = onBack) {
        item(key = "resumen") { CreditsSummary(overview) }

        val payoff = PayoffPlanner.plan(overview.items)
        if (payoff.isNotEmpty()) {
            item(key = "payoff-h") { GroupHeader("Orden para salir de deudas") }
            item(key = "payoff") {
                GroupedGroup {
                    payoff.take(5).forEachIndexed { index, step ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                modifier = Modifier.size(26.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = step.rank.toString(),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Spacer(Modifier.size(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(step.item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Text(
                                    text = MoneyFormatter.formatMinor(step.item.debtMinor, step.item.currency) +
                                        (step.months?.let { " · ~" + it + " meses con el mínimo" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            item(key = "payoff-f") {
                GroupFooter(
                    "De la deuda más pequeña a la más grande dentro de cada moneda (bola " +
                        "de nieve). Los meses son una estimación usando el pago mínimo."
                )
            }
        }

        if (overview.isEmpty) {
            item(key = "vacio") {
                GroupFooter(
                    "Sin deudas registradas. Cuando agregues una tarjeta de crédito o " +
                        "una compra a cuotas, aparecen aquí con su fecha de pago."
                )
            }
            return@IOSScreen
        }

        if (overview.cards.isNotEmpty()) {
            item(key = "cards-h") { GroupHeader("Tarjetas de crédito") }
            item(key = "cards") {
                GroupedGroup {
                    overview.cards.forEach { item ->
                        CreditRow(
                            item = item,
                            onOpen = onOpenAccount,
                            onSetLimit = { editingLimit = it },
                            onPayLine = { line, suggested ->
                                paying = PayTarget(item, line, suggested)
                            },
                            onUnpay = { unpaying = it },
                        )
                    }
                }
            }
        }

        item(key = "cashea-add") {
            TextButton(
                onClick = { showCashea = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text("Agregar compra en Cashea", modifier = Modifier.padding(start = 4.dp))
            }
        }

        if (overview.installments.isNotEmpty()) {
            item(key = "cuotas-h") { GroupHeader("Cuotas") }
            item(key = "cuotas") {
                GroupedGroup {
                    overview.installments.forEach { item ->
                        CreditRow(
                            item = item,
                            onOpen = onOpenAccount,
                            onSetLimit = { editingLimit = it },
                            onPayLine = { line, suggested ->
                                paying = PayTarget(item, line, suggested)
                            },
                            onUnpay = { unpaying = it },
                        )
                    }
                }
            }
            item(key = "cuotas-foot") {
                GroupFooter(
                    "Cashea se paga cada 15 días: la deuda es el saldo de la línea y las " +
                        "cuotas pendientes su desglose. La fecha es la de la próxima."
                )
            }
        }

        if (overview.otherDebts.isNotEmpty()) {
            item(key = "otras-h") { GroupHeader("Otras deudas") }
            item(key = "otras") {
                GroupedGroup {
                    overview.otherDebts.forEach { item ->
                        CreditRow(
                            item = item,
                            onOpen = onOpenAccount,
                            onSetLimit = { editingLimit = it },
                            onPayLine = { line, suggested ->
                                paying = PayTarget(item, line, suggested)
                            },
                            onUnpay = { unpaying = it },
                        )
                    }
                }
            }
        }
    }

    if (showCashea) {
        var description by remember { mutableStateOf("") }
        var total by remember { mutableStateOf("") }
        var initial by remember { mutableStateOf("") }
        var cuotas by remember { mutableStateOf(3) }
        var inputCurrency by remember { mutableStateOf("USD") }
        // Fecha de la compra: de ella salen las 15 días de cada cuota y los avisos.
        var purchaseAt by remember { mutableStateOf(nowMillis()) }
        var showDate by remember { mutableStateOf(false) }
        var initialAccountId by remember { mutableStateOf<Long?>(null) }
        AlertDialog(
            onDismissRequest = { showCashea = false },
            title = { Text("Compra en Cashea") },
            text = {
                Column {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Qué compraste (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = inputCurrency == "USD",
                            onClick = { inputCurrency = "USD" },
                            label = { Text("Dólares") },
                        )
                        FilterChip(
                            selected = inputCurrency == "VES",
                            onClick = { inputCurrency = "VES" },
                            label = { Text("Bolívares") },
                        )
                    }
                    AmountField(
                        value = total,
                        onValueChange = { total = it },
                        label = "Monto total (" + currencyLabel(inputCurrency) + ")",
                        currencyCode = inputCurrency,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    AmountField(
                        value = initial,
                        onValueChange = { initial = it },
                        label = "Inicial (" + currencyLabel(inputCurrency) + ")",
                        currencyCode = inputCurrency,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        text = "Pagada desde",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    liquidAccounts.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = initialAccountId == acc.id,
                                    role = Role.RadioButton,
                                    onClick = { initialAccountId = acc.id },
                                )
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = initialAccountId == acc.id, onClick = null)
                            Spacer(Modifier.size(8.dp))
                            Text(acc.name, modifier = Modifier.weight(1f))
                            Text(
                                text = acc.currency,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = initialAccountId == null,
                                role = Role.RadioButton,
                                onClick = { initialAccountId = null },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = initialAccountId == null, onClick = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Ya la pagué fuera de la app")
                    }
                    Text(
                        text = "Cuotas (cada 15 días)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 6, 9, 12).forEach { option ->
                            FilterChip(
                                selected = cuotas == option,
                                onClick = { cuotas = option },
                                label = { Text(option.toString()) },
                            )
                        }
                    }
                    Text(
                        text = "Fecha de la compra",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val today = MonthBuckets.startOfDay(nowMillis())
                        val day = MonthBuckets.startOfDay(purchaseAt)
                        FilterChip(
                            selected = day == today,
                            onClick = { purchaseAt = nowMillis() },
                            label = { Text("Hoy") },
                        )
                        FilterChip(
                            selected = day == today - 86_400_000L,
                            onClick = { purchaseAt = nowMillis() - 86_400_000L },
                            label = { Text("Ayer") },
                        )
                        FilterChip(
                            selected = day != today && day != today - 86_400_000L,
                            onClick = { showDate = true },
                            label = {
                                Text(
                                    if (day != today && day != today - 86_400_000L)
                                        dayLabel(purchaseAt)
                                    else "Otra fecha"
                                )
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.addCasheaPurchase(
                            description = description,
                            totalText = total,
                            initialText = initial,
                            installments = cuotas,
                            purchaseAt = purchaseAt,
                            currencyCode = inputCurrency,
                            initialPaymentAccountId = initialAccountId,
                        )
                        showCashea = false
                    },
                ) { Text("Agregar") }
            },
            dismissButton = {
                TextButton(onClick = { showCashea = false }) { Text("Cancelar") }
            },
        )

        if (showDate) {
            val picker = androidx.compose.material3.rememberDatePickerState(
                initialSelectedDateMillis = MonthBuckets.toPickerMillis(purchaseAt),
            )
            androidx.compose.material3.DatePickerDialog(
                onDismissRequest = { showDate = false },
                confirmButton = {
                    TextButton(
                        onClick = {
                            picker.selectedDateMillis?.let { picked ->
                                purchaseAt = MonthBuckets.fromPickerMillis(picked)
                            }
                            showDate = false
                        },
                    ) { Text("Listo") }
                },
                dismissButton = {
                    TextButton(onClick = { showDate = false }) { Text("Cancelar") }
                },
            ) {
                androidx.compose.material3.DatePicker(state = picker)
            }
        }
    }

    paying?.let { target ->
        PayInstallmentSheet(
            target = target,
            accounts = liquidAccounts,
            onDismiss = { paying = null },
            onLoadCandidates = { windowDays ->
                viewModel.paymentCandidates(target.line.id, windowDays)
            },
            onConvert = { amountMinor, from, to ->
                viewModel.previewAmount(amountMinor, from, to, nowMillis())
            },
            onLink = { transactionId, allowMismatch ->
                scope.launch {
                    if (viewModel.linkExisting(target.line.id, transactionId, allowMismatch)) {
                        paying = null
                        snackbar?.show("Cuota pagada", "Deshacer") {
                            scope.launch { viewModel.undoInstallment(target.line.id) }
                        }
                    }
                }
            },
            onRegister = { sourceId, amountText, currency, allowMismatch ->
                scope.launch {
                    val paid = viewModel.pay(
                        installmentId = target.line.id,
                        fromAccountId = sourceId,
                        amountText = amountText,
                        fromCurrency = currency,
                        occurredAt = nowMillis(),
                        allowMismatch = allowMismatch,
                    )
                    if (paid) {
                        paying = null
                        snackbar?.show("Cuota pagada", "Deshacer") {
                            scope.launch { viewModel.undoInstallment(target.line.id) }
                        }
                    }
                }
            },
            onMark = {
                scope.launch {
                    if (viewModel.markPaid(target.line.id)) {
                        paying = null
                        snackbar?.show("Cuota pagada", "Deshacer") {
                            scope.launch { viewModel.undoInstallment(target.line.id) }
                        }
                    }
                }
            },
        )
    }

    unpaying?.let { line ->
        ConfirmDeleteDialog(
            title = "Desmarcar cuota",
            message = "La cuota vuelve a pendiente. Si tenía un pago vinculado, se revierte el movimiento.",
            confirmLabel = "Desmarcar",
            onConfirm = {
                scope.launch {
                    viewModel.undoInstallment(line.id)
                }
            },
            onDismiss = { unpaying = null },
        )
    }

    editingLimit?.let { item ->
        var text by remember(item.accountId) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editingLimit = null },
            title = { Text("Límite de " + item.name) },
            text = {
                Column {
                    Text(
                        text = "Con el límite, el disponible se calcula solo: límite − deuda.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AmountField(
                        value = text,
                        onValueChange = { text = it },
                        label = "Límite (" + item.currency + ")",
                        currencyCode = item.currency,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setLimit(item.accountId, item.currency, text)
                        editingLimit = null
                    },
                ) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { editingLimit = null }) { Text("Cancelar") }
            },
        )
    }
}

private data class PayTarget(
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
private fun PayInstallmentSheet(
    target: PayTarget,
    accounts: List<dev.tubolsillo.app.core.db.entity.AccountEntity>,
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
                            Text(acc.name, modifier = Modifier.weight(1f))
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
            )
            Text(
                text = candidate.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = MoneyFormatter.formatMinor(abs(candidate.amountMinor), candidate.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
            )
            if (!candidate.currency.equals(installmentCurrency, ignoreCase = true)) {
                Text(
                    text = "≈ " + MoneyFormatter.formatMinor(
                        candidate.amountInInstallmentCurrencyMinor,
                        installmentCurrency,
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (candidate.matches) {
                Text(
                    text = "Coincide",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun CreditsSummary(overview: CreditsOverview) {
    val next = overview.nextPayment
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        Column {
            Text(
                text = "Deuda total",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (overview.isEmpty) {
                Text(
                    text = "Sin deudas",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                overview.debtByCurrency.forEach { (currency, debt) ->
                    Text(
                        text = MoneyFormatter.formatMinor(debt, currency),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = TNUM,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            next?.dueAt?.let { dueAt ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Próximo pago: " + (next.dueAmountMinor?.let {
                        MoneyFormatter.formatMinor(it, next.currency)
                    } ?: "") + " · " + formatDate(dueAt),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = next.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CreditRow(
    item: CreditItem,
    onOpen: (Long) -> Unit,
    onSetLimit: (CreditItem) -> Unit,
    onPayLine: (InstallmentLine, Boolean) -> Unit,
    onUnpay: (InstallmentLine) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { onOpen(item.accountId) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(shape = CircleShape, color = accent.copy(alpha = 0.16f), modifier = Modifier.size(38.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = initialsFor(Institution.fromKey(item.institutionKey).displayName),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
            }
        }
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
            )
            Text(
                text = subtitleOf(item),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                color = if (item.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!item.isBnpl && item.pendingInstallments > 0) {
                Spacer(Modifier.height(6.dp))
                InstallmentProgress(item)
            }
            if (item.isBnpl && item.installmentLines.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                InstallmentGroups(item, onPayLine, onUnpay)
            }
            if (item.unassignedMinor != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Sin cuotas asignadas: " +
                        MoneyFormatter.formatMinor(item.unassignedMinor!!, item.currency),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.isBnpl && item.limitMinor == null) {
                TextButton(
                    onClick = { onSetLimit(item) },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                ) { Text("Agrega tu límite para ver el disponible") }
            }
            if (item.isCard && item.limitMinor == null) {
                TextButton(
                    onClick = { onSetLimit(item) },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                ) { Text("Poner límite para calcular la deuda") }
            }
        }
        Spacer(Modifier.size(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            val primaryIsAvailable = item.availableMinor != null
            val primaryIsAdvance = item.advanceMinor != null && !primaryIsAvailable
            Text(
                text = when {
                    primaryIsAdvance -> "Saldo a favor"
                    primaryIsAvailable -> "Disponible"
                    item.isBnpl -> "Debes"
                    else -> "Deuda"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = when {
                    primaryIsAdvance -> MoneyFormatter.formatMinor(
                        item.advanceMinor!!,
                        item.currency,
                    )
                    primaryIsAvailable -> MoneyFormatter.formatMinor(item.availableMinor!!, item.currency)
                    item.debtUnknown -> "—"
                    else -> MoneyFormatter.formatMinor(item.debtMinor, item.currency)
                },
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = TNUM,
                ),
                color = when {
                    primaryIsAdvance -> TubolsilloColors.positive
                    primaryIsAvailable -> MaterialTheme.colorScheme.onSurface
                    else -> TubolsilloColors.negative
                },
            )
            if (primaryIsAvailable) {
                Text(
                    text = "Debes " + MoneyFormatter.formatMinor(item.debtMinor, item.currency),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    color = TubolsilloColors.negative,
                )
            }
        }
    }
}

@Composable
private fun InstallmentGroups(
    item: CreditItem,
    onPayLine: (InstallmentLine, Boolean) -> Unit,
    onUnpay: (InstallmentLine) -> Unit,
) {
    val groups = item.installmentLines.groupBy { it.groupKey }.values
    groups.forEach { lines ->
        val sorted = lines.sortedWith(compareBy({ it.isPaid }, { it.dueAt }))
        val paid = lines.count { it.isPaid }
        val total = lines.size
        val remaining = lines.filter { !it.isPaid }.sumOf { it.amountMinor }
        val first = sorted.firstOrNull()
        Column(modifier = Modifier.padding(bottom = 8.dp)) {
            Text(
                text = first?.description ?: "Compra a cuotas",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(
                text = paid.toString() + " de " + total + " pagadas" +
                    (first?.purchaseAt?.let { " · " + formatDate(it) } ?: "") +
                    " · restante " + MoneyFormatter.formatMinor(remaining, item.currency),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sorted.forEach { line ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                line.isPaid -> paidLabel(line)
                                line.isOverdue -> "Vencida hace " + overdueLabel(line.overdueDays!!)
                                else -> "Vence " + formatDate(line.dueAt)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (line.isOverdue) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = MoneyFormatter.formatMinor(line.amountMinor, line.currency),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!line.isPaid) {
                            line.suggestedPayment?.let { suggested ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onPayLine(line, true) },
                                    label = {
                                        Text(
                                            text = "Posible pago: " +
                                                MoneyFormatter.formatMinor(
                                                    abs(suggested.amountMinor),
                                                    suggested.currency,
                                                ) + " " + suggested.accountName + " " +
                                                formatDate(suggested.occurredAt),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (!line.isPaid) {
                        TextButton(
                            onClick = { onPayLine(line, false) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Pagar cuota") }
                    } else {
                        TextButton(
                            onClick = { onUnpay(line) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Desmarcar") }
                    }
                }
            }
        }
    }
}

private fun paidLabel(line: InstallmentLine): String {
    if (line.isCaptured) {
        return line.paymentAt?.let { "Pagada · aviso de Cashea " + formatDate(it) }
            ?: "Pagada · aviso de Cashea"
    }
    if (line.isMarkedOnly) return "Pagada"
    val account = line.paymentAccountName
    val at = line.paymentAt
    return if (account != null && at != null) {
        "Pagada · " + account + " " + formatDate(at)
    } else {
        "Pagada"
    }
}

@Composable
private fun InstallmentProgress(item: CreditItem) {
    val total = item.pendingInstallments + item.paidInstallments
    if (total <= 0) return
    val done = item.paidInstallments.toFloat() / total
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(50)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(done)
                .height(4.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
        )
    }
    Text(
        text = item.paidInstallments.toString() + " de " + total + " cuotas pagadas",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 3.dp),
    )
}

private fun subtitleOf(item: CreditItem): String {
    val parts = mutableListOf<String>()
    parts.add(Institution.fromKey(item.institutionKey).displayName)
    if (item.isOverdue) {
        parts.add("Vencida hace " + overdueLabel(item.overdueDays!!))
    } else {
        item.dueAt?.let { parts.add("vence " + formatDate(it)) }
    }
    if (item.isCard) {
        item.usedPct?.let { parts.add((it * 100).roundToInt().toString() + " % usado") }
    } else if (item.pendingInstallments > 0) {
        item.nextInstallmentMinor?.let {
            parts.add("cuota " + MoneyFormatter.formatMinor(it, item.currency))
        }
    }
    if (item.isBnpl) parts.add("Cashea")
    return parts.joinToString(" · ")
}

private fun overdueLabel(days: Int): String =
    days.toString() + if (days == 1) " día" else " días"

private fun currencyLabel(code: String): String = if (code == "VES") "Bs." else "USD"
