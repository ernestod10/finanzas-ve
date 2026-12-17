package dev.tubolsillo.app.ui.credits

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.MinorText
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.CalendarDay
import dev.tubolsillo.app.domain.model.CalendarEntry
import dev.tubolsillo.app.domain.model.CalendarView
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentCalendar
import dev.tubolsillo.app.domain.model.InstallmentLine
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.PurchaseGroup
import dev.tubolsillo.app.domain.model.PurchasesBuilder
import dev.tubolsillo.app.ui.account.TagTransactionDialog
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.EmptyState
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.SecondaryButton
import dev.tubolsillo.app.ui.components.SegmentedTabs
import dev.tubolsillo.app.ui.components.ThinBar
import dev.tubolsillo.app.ui.components.TubolsilloCard
import dev.tubolsillo.app.ui.components.TxRow
import dev.tubolsillo.app.ui.components.dayMonthLabel
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Compras a cuotas de una línea BNPL (Cashea, Ubii): resumen, tarjetas por
 * compra y el alta en una hoja única.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurchasesScreen(
    institution: Institution,
    onBack: () -> Unit,
    onImportScreenshot: () -> Unit,
    onOpenAccount: (Long) -> Unit = {},
    viewModel: PurchasesViewModel = koinViewModel { parametersOf(institution.key) },
) {
    val item by viewModel.item.collectAsState()
    val purchases by viewModel.purchases.collectAsState()
    val account by viewModel.account.collectAsState()
    val transactions by viewModel.transactions.collectAsState()
    val liquidAccounts by viewModel.liquidAccounts.collectAsState()
    val allTags by viewModel.allTags.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val catById = remember(categories) { categories.associateBy { it.id } }
    var tab by rememberSaveable { mutableStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf<PayTarget?>(null) }
    var deleting by remember { mutableStateOf<PurchaseGroup?>(null) }
    var editingTx by remember { mutableStateOf<TransactionWithTags?>(null) }
    var editingInstallment by remember { mutableStateOf<InstallmentLine?>(null) }
    var detailLine by remember { mutableStateOf<InstallmentLine?>(null) }
    var savingInstallment by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val nextPending = remember(purchases) { PurchasesBuilder.nextPending(purchases) }
    val calendar = remember(purchases) { InstallmentCalendar.build(purchases, nowMillis()) }

    val markPaidFromUi: (InstallmentLine, () -> Unit) -> Unit = { line, afterSuccess ->
        scope.launch {
            if (viewModel.markPaid(line.id)) {
                afterSuccess()
                snackbar?.show("Cuota marcada como pagada", "Deshacer") {
                    scope.launch { viewModel.undoInstallment(line.id) }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message -> snackbar?.show(message) }
    }

    val credit = item
    IOSScreen(title = institution.displayName, onBack = onBack) {
        item(key = "subtitulo") {
            Text(
                text = "Compras a cuotas",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
        }

        if (credit == null) {
            item(key = "no-disponible") {
                EmptyState(
                    title = "Sin compras registradas",
                    text = "Agrega una compra con su total y sus cuotas para seguir lo que falta pagar.",
                    actionLabel = "Volver",
                    onAction = onBack,
                )
            }
            item(key = "vacio-add") {
                PrimaryButton(
                    onClick = { showAdd = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text("Nueva compra") }
            }
            return@IOSScreen
        }

        item(key = "resumen") {
            PurchasesSummary(
                item = credit,
                nextPending = nextPending,
                onPayNext = { line ->
                    paying = PayTarget(credit, line, suggested = line.suggestedPayment != null)
                },
                onNewPurchase = { showAdd = true },
            )
        }
        item(key = "tabs") {
            SegmentedTabs(
                items = listOf("Compras", "Calendario", "Cuenta"),
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        when (tab) {
            0 -> {
                if (purchases.isEmpty()) {
                    item(key = "vacio") {
                        EmptyState(
                            title = "Sin compras a cuotas",
                            text = "Agrega una compra con su total y sus cuotas para seguir lo que falta pagar.",
                        )
                    }
                } else {
                    item(key = "compras-h") { GroupHeader("Compras") }
                    items(
                        items = purchases,
                        key = { group -> group.purchaseTxId?.toString() ?: "sin-compra" },
                    ) { group ->
                        val key = group.purchaseTxId?.toString() ?: "sin-compra"
                        val isExpanded = expanded[key] == true
                        PurchaseCard(
                            group = group,
                            expanded = isExpanded,
                            onToggle = { expanded[key] = !isExpanded },
                            onOpenDetail = { line -> detailLine = line },
                            onUndo = { line ->
                                scope.launch { viewModel.undoInstallment(line.id) }
                            },
                            onPay = { line ->
                                paying = PayTarget(credit, line, suggested = line.suggestedPayment != null)
                            },
                            onEditInstallment = { line -> editingInstallment = line },
                            onDelete = { deleting = group },
                        )
                    }
                }
            }
            1 -> {
                if (calendar.isEmpty) {
                    item(key = "calendario-vacio") {
                        EmptyState(
                            title = "No hay cuotas pendientes",
                            text = "Cuando tengas cuotas por pagar aparecerán aquí ordenadas por fecha.",
                        )
                    }
                } else {
                    item(key = "calendario-resumen") { CalendarSummary(calendar) }
                    calendar.days.forEach { day ->
                        item(key = "calendario-dia-" + day.date) {
                            CalendarDayHeader(day, calendar.today)
                        }
                        item(key = "calendario-grupo-" + day.date) {
                            GroupedGroup {
                                day.entries.forEachIndexed { index, entry ->
                                    CalendarLineRow(entry)
                                    if (index < day.entries.lastIndex) GroupSeparator()
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                item(key = "cuenta-resumen") { AccountSummary(credit) }
                item(key = "movimientos-h") { GroupHeader("Movimientos") }
                val recent = transactions.take(200)
                if (recent.isEmpty()) {
                    item(key = "sin-movimientos") {
                        Text(
                            text = "Sin movimientos todavía.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                } else {
                    item(key = "movimientos") {
                        GroupedGroup {
                            recent.forEachIndexed { index, tx ->
                                TxRow(
                                    tx = tx,
                                    accountName = null,
                                    onClick = { editingTx = tx },
                                    categoryName = tx.transaction.categoryId?.let { catById[it]?.name },
                                    categoryColorHex = tx.transaction.categoryId?.let { catById[it]?.colorHex },
                                    showSeparator = index < recent.lastIndex,
                                )
                            }
                        }
                    }
                }
                item(key = "editar-cuenta") {
                    TextButton(
                        onClick = { onOpenAccount(credit.accountId) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text("Editar cuenta") }
                }
            }
        }
    }

    if (showAdd) {
        AddPurchaseSheet(
            defaultCurrency = credit?.currency ?: "USD",
            accounts = liquidAccounts,
            onDismiss = { showAdd = false },
            onImportScreenshot = {
                showAdd = false
                onImportScreenshot()
            },
            onSave = { description, totalText, initialText, installments, purchaseAt, currency, initialAccountId ->
                viewModel.addPurchase(
                    description = description,
                    totalText = totalText,
                    initialText = initialText,
                    installments = installments,
                    purchaseAt = purchaseAt,
                    currency = currency,
                    initialPaymentAccountId = initialAccountId,
                )
                showAdd = false
            },
        )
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
                markPaidFromUi(target.line) { paying = null }
            },
        )
    }

    detailLine?.let { line ->
        val creditItem = credit
        if (creditItem != null) {
            InstallmentDetailSheet(
                line = line,
                onDismiss = { detailLine = null },
                onPay = {
                    detailLine = null
                    paying = PayTarget(
                        creditItem,
                        line,
                        suggested = line.suggestedPayment != null,
                    )
                },
                onMarkPaid = {
                    markPaidFromUi(line) { detailLine = null }
                },
                onEdit = {
                    detailLine = null
                    editingInstallment = line
                },
            )
        }
    }

    deleting?.let { group ->
        val purchaseId = group.purchaseTxId
        if (purchaseId != null) {
            val merchant = group.merchant.trim().ifBlank { "esta compra" }
            val totalText = MoneyFormatter.formatMinor(group.totalMinor, group.currency)
            ConfirmDeleteDialog(
                title = "¿Eliminar compra de «$merchant»?",
                message = "Se eliminará la compra por $totalText, sus cuotas y los pagos registrados o " +
                    "vinculados. Los pagos avisados por el banco se conservan. " +
                    "Puedes deshacerlo desde el aviso.",
                confirmLabel = "Eliminar",
                onConfirm = {
                    scope.launch {
                        if (viewModel.deletePurchase(purchaseId)) {
                            snackbar?.show("Compra eliminada", "Deshacer") {
                                viewModel.undoDelete(purchaseId)
                            }
                        }
                    }
                },
                onDismiss = { deleting = null },
            )
        }
    }

    editingTx?.let { tx ->
        var hasInstallments by remember(tx.transaction.id) { mutableStateOf(false) }
        var savingsMessage by remember(tx.transaction.id) { mutableStateOf<String?>(null) }
        var loanMessage by remember(tx.transaction.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(tx.transaction.id) {
            hasInstallments = viewModel.isPurchaseWithInstallments(tx.transaction.id)
            savingsMessage = viewModel.savingsContributionMessage(tx.transaction.id)
            loanMessage = viewModel.loanMovementMessage(tx.transaction.id)
        }
        TagTransactionDialog(
            tx = tx,
            allTags = allTags,
            categories = categories,
            accounts = listOfNotNull(account),
            moveBlockedReason = "No se puede mover desde aquí.",
            amountEditBlockedReason = movementAmountEditBlockedReason(
                savingsMessage = savingsMessage,
                loanMessage = loanMessage,
                hasInstallments = hasInstallments,
                isTransferLeg = tx.transaction.transferPairId != null,
            ),
            onDismiss = { editingTx = null },
            onTag = { tagName, learn ->
                viewModel.tagTransaction(tx.transaction.id, tagName, learn)
                editingTx = null
            },
            onCategory = { categoryId ->
                viewModel.setTransactionCategory(tx.transaction.id, categoryId)
                editingTx = null
            },
            onSplits = { parts ->
                viewModel.setSplits(tx.transaction.id, parts)
                editingTx = null
            },
            onUpdateDetails = { newDesc, newMinor ->
                viewModel.updateTransactionDetails(
                    tx.transaction.id,
                    newDesc,
                    newMinor,
                    tx.transaction.currency,
                )
                editingTx = null
            },
            onUpdateMovement = { newDesc, newMinor, newAt, newAccountId ->
                viewModel.updateMovement(
                    tx.transaction.id,
                    newDesc,
                    newMinor,
                    tx.transaction.currency,
                    newAt,
                    newAccountId,
                )
                editingTx = null
            },
            onDelete = {
                viewModel.deleteTransaction(tx.transaction.id)
                editingTx = null
                snackbar?.show(
                    message = "Movimiento eliminado",
                    actionLabel = "Deshacer",
                ) { viewModel.undoDeleteTransaction(tx.transaction.id) }
            },
            deleteMessage = when {
                hasInstallments -> "Se anularán también las cuotas y sus pagos."
                savingsMessage != null -> "Se quitará también el aporte registrado en la meta."
                else -> null
            },
        )
    }

    editingInstallment?.let { line ->
        EditInstallmentDialog(
            line = line,
            saving = savingInstallment,
            onDismiss = { if (!savingInstallment) editingInstallment = null },
            onSave = { amountText, dueAt ->
                val minor = AmountNormalizer.parseMinor(amountText, line.currency)
                if (!savingInstallment && minor != null && minor > 0L) {
                    savingInstallment = true
                    scope.launch {
                        try {
                            if (viewModel.updateInstallment(line.id, minor, dueAt)) {
                                editingInstallment = null
                            }
                        } finally {
                            savingInstallment = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun PurchasesSummary(
    item: CreditItem,
    nextPending: InstallmentLine?,
    onPayNext: (InstallmentLine) -> Unit,
    onNewPurchase: () -> Unit,
) {
    val total = item.paidInstallments + item.pendingInstallments
    val progress = if (total > 0) item.paidInstallments.toFloat() / total else 0f
    val pendingMinor = item.pendingInstallmentsMinor
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = "Cuotas por pagar",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = MoneyFormatter.formatMinor(pendingMinor, item.currency),
            style = MaterialTheme.typography.displayMedium.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = TNUM,
            ),
            color = TubolsilloColors.negative,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.debtMinor != pendingMinor) {
            Text(
                text = "Deuda de la línea: " +
                    MoneyFormatter.formatMinor(item.debtMinor, item.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (nextPending != null) {
            Text(
                text = "Próximo pago: " +
                    MoneyFormatter.formatMinor(nextPending.amountMinor, nextPending.currency) +
                    " · " + formatDate(nextPending.dueAt),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TNUM,
                ),
                color = if (nextPending.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
            nextPending.overdueDays?.let { days ->
                Text(
                    text = "Vencida hace " + overdueLabel(days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            SecondaryButton(
                onClick = { onPayNext(nextPending) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) { Text("Pagar próxima cuota") }
        } else {
            Text(
                text = "Sin cuotas pendientes",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        ThinBar(progress = progress, over = false)
        Text(
            text = item.paidInstallments.toString() + " de " + total + " cuotas pagadas",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        PrimaryButton(
            onClick = onNewPurchase,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
        ) { Text("Nueva compra") }
    }
}

@Composable
private fun AccountSummary(item: CreditItem) {
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        AccountMetric("Deuda de la línea", MoneyFormatter.formatMinor(item.debtMinor, item.currency))
        item.limitMinor?.let {
            AccountMetric("Límite", MoneyFormatter.formatMinor(it, item.currency))
        }
        item.availableMinor?.let {
            AccountMetric("Disponible", MoneyFormatter.formatMinor(it, item.currency))
        }
    }
}

@Composable
private fun AccountMetric(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 150.dp),
        )
    }
}

@Composable
private fun PurchaseCard(
    group: PurchaseGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenDetail: (InstallmentLine) -> Unit,
    onUndo: (InstallmentLine) -> Unit,
    onPay: (InstallmentLine) -> Unit,
    onEditInstallment: (InstallmentLine) -> Unit,
    onDelete: (PurchaseGroup) -> Unit,
) {
    val pending = group.lines.filter { !it.isPaid }
    val paid = group.lines.filter { it.isPaid }
    val nextPending = pending.firstOrNull()
    TubolsilloCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        onClick = onToggle,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.merchant,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                group.purchaseAt?.let { purchaseAt ->
                    Text(
                        text = formatDate(purchaseAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = MoneyFormatter.formatMinor(group.totalMinor, group.currency),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = TNUM,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            PurchaseStatusChip(group)
        }
        Spacer(Modifier.height(10.dp))
        ThinBar(
            progress = if (group.totalCount > 0) {
                group.paidCount.toFloat() / group.totalCount
            } else {
                0f
            },
            over = false,
        )
        Text(
            text = group.paidCount.toString() + " de " + group.totalCount +
                " cuotas pagadas · restante " +
                MoneyFormatter.formatMinor(group.remainingMinor, group.currency),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )

        AnimatedVisibility(visible = expanded) {
            Column {
                if (pending.isNotEmpty()) {
                    Text(
                        text = "Por pagar",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                    )
                    pending.forEach { line ->
                        PendingLineRow(
                            line = line,
                            onOpenDetail = { onOpenDetail(line) },
                            onEdit = { onEditInstallment(line) },
                        )
                    }
                    nextPending?.let { line ->
                        SecondaryButton(
                            onClick = { onPay(line) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        ) { Text("Pagar desde una cuenta") }
                    }
                } else {
                    Text(
                        text = "Sin cuotas pendientes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }

                if (paid.isNotEmpty()) {
                    Text(
                        text = "Pagadas",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
                    )
                    paid.forEach { line ->
                        PaidLineRow(
                            line = line,
                            onUndo = { onUndo(line) },
                            onEdit = { onEditInstallment(line) },
                        )
                    }
                }

                if (group.lines.any { it.isCaptured }) {
                    Text(
                        text = "Esta compra tiene un pago avisado por el banco; " +
                            "no se puede eliminar completa.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else if (group.purchaseTxId != null) {
                    TextButton(
                        onClick = { onDelete(group) },
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            text = "Eliminar compra",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PurchaseStatusChip(group: PurchaseGroup) {
    val label = statusLabel(group)
    val color = when {
        group.allPaid -> TubolsilloColors.positive
        group.overdueDays != null -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = Modifier.widthIn(max = 120.dp),
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun PendingLineRow(
    line: InstallmentLine,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail)
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Cuota " + line.numberInGroup + " · " + pendingDateLabel(line),
                style = MaterialTheme.typography.bodySmall,
                color = if (line.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = MoneyFormatter.formatMinor(line.amountMinor, line.currency),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TNUM,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(
            onClick = onEdit,
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Editar") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaidLineRow(
    line: InstallmentLine,
    onUndo: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = TubolsilloColors.positive,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Cuota " + line.numberInGroup + " · " + paidMethodLabel(line),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatDate(line.paymentAt ?: line.dueAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!line.isCaptured) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Editar") }
                TextButton(
                    onClick = onUndo,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Deshacer") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstallmentDetailSheet(
    line: InstallmentLine,
    onDismiss: () -> Unit,
    onPay: () -> Unit,
    onMarkPaid: () -> Unit,
    onEdit: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("Detalle de cuota", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = line.description,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            line.purchaseAt?.let { purchaseAt ->
                Text(
                    text = "Compra del " + formatDate(purchaseAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "Cuota " + line.numberInGroup + " de " + line.groupSize + " · " +
                    MoneyFormatter.formatMinor(line.amountMinor, line.currency),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
            )
            Text(
                text = if (line.isOverdue) {
                    "Vencida hace " + overdueLabel(line.overdueDays!!)
                } else {
                    "Vence " + formatDate(line.dueAt)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (line.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            line.suggestedPayment?.let { suggested ->
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Posible pago sugerido",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = MoneyFormatter.formatMinor(
                        abs(suggested.amountMinor),
                        suggested.currency,
                    ) + " · " + suggested.accountName + " · " + formatDate(suggested.occurredAt),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                )
            }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                onClick = onPay,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Pagar desde una cuenta") }
            SecondaryButton(
                onClick = onMarkPaid,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) { Text("Marcar como pagada") }
            TextButton(
                onClick = onEdit,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = 48.dp),
            ) { Text("Editar monto/fecha") }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Cerrar") }
        }
    }
}

@Composable
private fun CalendarSummary(view: CalendarView) {
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = "Esta semana: " + formatTotals(view.thisWeek) +
                " · Próxima semana: " + formatTotals(view.nextWeek),
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Próximas 4 semanas",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        view.upcomingWeeks.forEach { week ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dayMonthLabel(week.weekStart) + " – " + dayMonthLabel(week.weekEnd),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatTotals(week.totals),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = TNUM,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
            }
        }
    }
}

@Composable
private fun CalendarDayHeader(day: CalendarDay, today: LocalDate) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = calendarDayTitle(day.date, day.dayStartMs, today),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatTotals(day.totals),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 130.dp),
        )
    }
}

@Composable
private fun CalendarLineRow(entry: CalendarEntry) {
    val line = entry.line
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.merchant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Cuota " + line.numberInGroup + " de " + line.groupSize +
                    (entry.overdueDays?.let { " · Vencida hace " + overdueLabel(it) } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = MoneyFormatter.formatMinor(line.amountMinor, line.currency),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = TNUM,
            ),
            color = if (entry.isOverdue) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 130.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditInstallmentDialog(
    line: InstallmentLine,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (amountText: String, dueAt: Long) -> Unit,
) {
    var amountText by remember(line.id) {
        mutableStateOf(MinorText.of(line.amountMinor, Currency.of(line.currency)))
    }
    var dueAt by remember(line.id) { mutableStateOf(line.dueAt) }
    var showDate by remember { mutableStateOf(false) }
    val amountMinor = AmountNormalizer.parseMinor(amountText, line.currency)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar cuota " + line.numberInGroup) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AmountField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = "Monto (" + line.currency + ")",
                    currencyCode = line.currency,
                )
                TextButton(
                    onClick = { showDate = true },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Vencimiento: " + formatDate(dueAt))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && amountMinor != null && amountMinor > 0L,
                onClick = { amountMinor?.let { onSave(amountText, dueAt) } },
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancelar") }
        },
    )

    if (showDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = MonthBuckets.toPickerMillis(dueAt),
        )
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { picked ->
                            val timeOfDay = dueAt - MonthBuckets.startOfDay(dueAt)
                            dueAt = MonthBuckets.fromPickerMillis(picked) + timeOfDay
                        }
                        showDate = false
                    },
                ) { Text("Listo") }
            },
            dismissButton = {
                TextButton(onClick = { showDate = false }) { Text("Cancelar") }
            },
        ) {
            DatePicker(state = picker)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddPurchaseSheet(
    defaultCurrency: String,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onImportScreenshot: () -> Unit,
    onSave: (
        description: String,
        totalText: String,
        initialText: String,
        installments: Int,
        purchaseAt: Long,
        currency: String,
        initialAccountId: Long?,
    ) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var total by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(if (defaultCurrency == "VES") "VES" else "USD") }
    var installments by remember { mutableStateOf(6) }
    var initialEnabled by remember { mutableStateOf(false) }
    var initialText by remember { mutableStateOf("") }
    var initialPaid by remember { mutableStateOf(true) }
    var initialAccountId by remember { mutableStateOf<Long?>(null) }
    var description by remember { mutableStateOf("") }
    var purchaseAt by remember { mutableStateOf(nowMillis()) }
    var showDate by remember { mutableStateOf(false) }

    val totalMinor = AmountNormalizer.parseMinor(total, currency) ?: 0L
    val initialMinor = if (initialEnabled) {
        AmountNormalizer.parseMinor(initialText.ifBlank { "0" }, currency) ?: 0L
    } else {
        0L
    }
    val financed = (totalMinor - initialMinor).coerceAtLeast(0L)
    val perInstallment = if (installments > 0) financed / installments else 0L
    val invalidInitial = initialEnabled && totalMinor > 0L && initialMinor >= totalMinor
    val canSave = totalMinor > 0L && !invalidInitial &&
        (!initialEnabled || initialPaid || initialAccountId != null)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            TextButton(
                onClick = onImportScreenshot,
                contentPadding = PaddingValues(horizontal = 0.dp),
            ) { Text("Importar desde una captura") }
            Text("Nueva compra", style = MaterialTheme.typography.titleLarge)

            Text(
                text = "1. Monto total",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                FilterChip(
                    selected = currency == "USD",
                    onClick = { currency = "USD" },
                    label = { Text("USD") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = currency == "VES",
                    onClick = { currency = "VES" },
                    label = { Text("Bs.") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            AmountField(
                value = total,
                onValueChange = { total = it },
                label = "Monto total (" + currencyLabel(currency) + ")",
                currencyCode = currency,
                textStyle = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = TNUM),
            )
            if (total.isNotBlank() && totalMinor <= 0L) {
                Text(
                    text = "Escribe el monto total de la compra.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Text(
                text = "2. Cuotas",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(3, 6, 9, 12).forEach { option ->
                    FilterChip(
                        selected = installments == option,
                        onClick = { installments = option },
                        label = { Text(option.toString()) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            Text(
                text = installments.toString() + " cuotas de " +
                    MoneyFormatter.formatMinor(perInstallment, currency) +
                    " cada 15 días",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "3. Diste una inicial",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = initialEnabled,
                    onCheckedChange = {
                        initialEnabled = it
                        if (!it) {
                            initialText = ""
                            initialAccountId = null
                        }
                    },
                )
            }
            if (initialEnabled) {
                AmountField(
                    value = initialText,
                    onValueChange = { initialText = it },
                    label = "Inicial (" + currencyLabel(currency) + ")",
                    currencyCode = currency,
                )
                if (invalidInitial) {
                    Text(
                        text = "La inicial debe ser menor que el total.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Ya la pagué",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = initialPaid,
                        onCheckedChange = {
                            initialPaid = it
                            if (it) initialAccountId = null
                        },
                    )
                }
                if (!initialPaid) {
                    Text(
                        text = "Pagada desde",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                    )
                    accounts.forEach { account ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = initialAccountId == account.id,
                                    role = Role.RadioButton,
                                    onClick = { initialAccountId = account.id },
                                )
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = initialAccountId == account.id, onClick = null)
                            Spacer(Modifier.size(8.dp))
                            Text(account.name, modifier = Modifier.weight(1f))
                            Text(
                                text = account.currency,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Text(
                text = "4. Detalles",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Qué compraste (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Fecha de la compra",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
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
                                dayMonthLabel(purchaseAt)
                            else "Otra fecha"
                        )
                    },
                )
            }

            PrimaryButton(
                onClick = {
                    onSave(
                        description,
                        total,
                        if (initialEnabled) initialText else "",
                        installments,
                        purchaseAt,
                        currency,
                        if (initialEnabled && !initialPaid) initialAccountId else null,
                    )
                },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp),
            ) { Text("Guardar compra") }
        }
    }

    if (showDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = MonthBuckets.toPickerMillis(purchaseAt),
        )
        DatePickerDialog(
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
            DatePicker(state = picker)
        }
    }
}

private const val DAY_MS = 86_400_000L

private fun statusLabel(group: PurchaseGroup): String {
    if (group.allPaid) return "Pagada"
    if (group.overdueDays != null) return "Vencida"
    // Con cuotas pendientes siempre hay un próximo vencimiento.
    val dueAt = group.nextDueAt ?: return "Pagada"
    val today = MonthBuckets.startOfDay(nowMillis())
    val days = ((MonthBuckets.startOfDay(dueAt) - today) / DAY_MS).toInt()
    return when {
        days <= 0 -> "Vence hoy"
        days <= 7 -> "Vence en " + days + if (days == 1) " día" else " días"
        else -> "Próxima: " + dayMonthLabel(dueAt)
    }
}

private fun pendingDateLabel(line: InstallmentLine): String = if (line.isOverdue) {
    "venció hace " + overdueLabel(line.overdueDays ?: 0)
} else {
    "vence " + formatDate(line.dueAt)
}

private fun paidMethodLabel(line: InstallmentLine): String =
    when (InstallmentPaymentKind.fromKey(line.paymentKind)) {
        InstallmentPaymentKind.MARKED -> "marcada"
        InstallmentPaymentKind.LINKED -> line.paymentAccountName?.let { "vinculada a " + it }
            ?: "vinculada"
        InstallmentPaymentKind.REGISTERED -> line.paymentAccountName?.let { "desde " + it }
            ?: "desde una cuenta"
        InstallmentPaymentKind.CAPTURED -> "aviso de pago"
        null -> "pagada"
    }

private fun currencyLabel(code: String): String = if (code == "VES") "Bs." else "USD"

private fun formatTotals(totals: Map<String, Long>): String =
    if (totals.isEmpty()) {
        "Sin cuotas"
    } else {
        totals.entries.joinToString(" · ") {
            MoneyFormatter.formatMinor(it.value, it.key)
        }
    }

private fun calendarDayTitle(date: LocalDate, dayStartMs: Long, today: LocalDate): String {
    val diff = date.toEpochDays() - today.toEpochDays()
    return when (diff) {
        0L -> "Hoy"
        1L -> "Mañana"
        -1L -> "Ayer"
        else -> {
            val label = if (date.year == today.year) {
                dayMonthLabel(date)
            } else {
                formatDate(dayStartMs)
            }
            weekdayShort(date.dayOfWeek) + " " + label
        }
    }
}

private fun weekdayShort(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "lun"
    DayOfWeek.TUESDAY -> "mar"
    DayOfWeek.WEDNESDAY -> "mié"
    DayOfWeek.THURSDAY -> "jue"
    DayOfWeek.FRIDAY -> "vie"
    DayOfWeek.SATURDAY -> "sáb"
    DayOfWeek.SUNDAY -> "dom"
}
