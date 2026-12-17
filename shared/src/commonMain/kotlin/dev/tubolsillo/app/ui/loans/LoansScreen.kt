package dev.tubolsillo.app.ui.loans

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.AmountValidation
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.LoanDirection
import dev.tubolsillo.app.domain.model.LoanPaymentView
import dev.tubolsillo.app.domain.model.LoanStatus
import dev.tubolsillo.app.domain.model.PersonalLoanView
import dev.tubolsillo.app.domain.usecase.LoanMovementCandidate
import dev.tubolsillo.app.domain.usecase.LoanMovementMatcher
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.EmptyState
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.MoneyText
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.ThinBar
import dev.tubolsillo.app.ui.TestTags
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs

/**
 * Préstamos personales: lo que presté (me deben) y lo que me prestaron (debo).
 * El saldo pendiente es la cifra protagonista de cada fila.
 */
@Composable
fun LoansScreen(
    onBack: () -> Unit,
    viewModel: LoansViewModel = koinViewModel(),
) {
    val loans by viewModel.loans.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val personNames by viewModel.personNames.collectAsState()
    val recent by viewModel.recentTransactions.collectAsState()
    val linkedTxIds by viewModel.linkedTxIds.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var adding by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf<PersonalLoanView?>(null) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<PersonalLoanView?>(null) }
    var deletingPayment by remember { mutableStateOf<Pair<PersonalLoanView, LoanPaymentView>?>(null) }
    val detail = detailId?.let { id -> loans.firstOrNull { it.id == id } }

    LaunchedEffect(message) {
        message?.let { text ->
            snackbar?.show(text)
            viewModel.clearMessage()
        }
    }

    val lent = loans.filter { it.isLent }
    val borrowed = loans.filter { !it.isLent }

    IOSScreen(
        title = "Préstamos",
        onBack = onBack,
        actions = { TextButton(onClick = { adding = true }) { Text("Nuevo") } },
    ) {
        if (loans.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    title = "Sin préstamos",
                    text = "Anota lo que prestaste o lo que te prestaron y sigue el saldo. " +
                        "Puedes registrar el movimiento en una cuenta o solo llevar la cuenta aparte.",
                    actionLabel = "Registrar el primero",
                    onAction = { adding = true },
                )
            }
        } else {
            item(key = "totals-h") { GroupHeader("Totales") }
            item(key = "totals") {
                GroupedGroup {
                    TotalRow("Te deben", "Nada por cobrar", lent.filter { it.isOpen }, TubolsilloColors.positive)
                    GroupSeparator()
                    TotalRow("Debes", "Sin deudas", borrowed.filter { it.isOpen }, TubolsilloColors.negative)
                }
            }
            if (lent.isNotEmpty()) {
                item(key = "lent-h") { GroupHeader("Te deben") }
                item(key = "lent") {
                    GroupedGroup {
                        lent.forEachIndexed { index, loan ->
                            if (index > 0) GroupSeparator()
                            LoanRow(
                                loan = loan,
                                nowMs = viewModel.now(),
                                onOpen = { detailId = loan.id },
                                onPay = { paying = loan },
                                onSettle = { viewModel.markSettled(loan) },
                                onForgive = { viewModel.forgive(loan) },
                            )
                        }
                    }
                }
            }
            if (borrowed.isNotEmpty()) {
                item(key = "borrowed-h") { GroupHeader("Debes") }
                item(key = "borrowed") {
                    GroupedGroup {
                        borrowed.forEachIndexed { index, loan ->
                            if (index > 0) GroupSeparator()
                            LoanRow(
                                loan = loan,
                                nowMs = viewModel.now(),
                                onOpen = { detailId = loan.id },
                                onPay = { paying = loan },
                                onSettle = { viewModel.markSettled(loan) },
                                onForgive = null,
                            )
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        AddLoanSheet(
            accounts = accounts,
            personNames = personNames,
            recent = recent,
            linkedTxIds = linkedTxIds,
            onDismiss = { adding = false },
            onSave = { direction, person, amount, currency, startedAt, dueAt, note, accountId, txId ->
                viewModel.create(
                    direction = direction,
                    personName = person,
                    amountText = amount,
                    currency = currency,
                    startedAt = startedAt,
                    dueAt = dueAt,
                    note = note,
                    accountId = accountId,
                    existingTxId = txId,
                )
                adding = false
            },
        )
    }

    paying?.let { loan ->
        PaymentSheet(
            loan = loan,
            accounts = accounts,
            recent = recent,
            linkedTxIds = linkedTxIds,
            onDismiss = { paying = null },
            onSave = { amount, currency, paidAt, accountId, txId, note, allowOverpayment ->
                scope.launch {
                    val ok = viewModel.recordPayment(
                        loan = loan,
                        amountText = amount,
                        currency = currency,
                        paidAt = paidAt,
                        accountId = accountId,
                        existingTxId = txId,
                        note = note,
                        allowOverpayment = allowOverpayment,
                    )
                    if (ok) paying = null
                }
            },
            onPreview = { amount, from, to, at ->
                viewModel.previewAmount(amount, from, to, at)
            },
        )
    }

    detail?.let { loan ->
        DetailDialog(
            loan = loan,
            onDismiss = { detailId = null },
            onPay = { detailId = null; paying = loan },
            onSettle = { viewModel.markSettled(loan) },
            onForgive = { viewModel.forgive(loan) },
            onReopen = { viewModel.reopen(loan) },
            onDeletePayment = { payment -> detailId = null; deletingPayment = loan to payment },
            onDeleteLoan = { detailId = null; deleting = loan },
        )
    }

    deleting?.let { loan ->
        ConfirmDeleteDialog(
            title = "¿Borrar el préstamo con ${loan.personName}?",
            message = "Se borrará el préstamo y su historial. Los movimientos que creó la app " +
                "se revierten; las capturas del banco no se tocan.",
            onConfirm = {
                scope.launch {
                    if (viewModel.deleteLoan(loan)) {
                        snackbar?.show(
                            message = "Préstamo borrado",
                            actionLabel = "Deshacer",
                        ) { scope.launch { viewModel.undoDeleteLoan() } }
                    }
                }
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }

    deletingPayment?.let { (loan, payment) ->
        ConfirmDeleteDialog(
            title = "¿Borrar este movimiento?",
            message = "Se borrará el registro de " +
                MoneyFormatter.formatMinor(payment.amountMinor, payment.currency) +
                " del " + formatDate(payment.paidAt) + ".",
            onConfirm = {
                scope.launch {
                    if (viewModel.deletePayment(loan, payment.id)) {
                        snackbar?.show(
                            message = "Movimiento borrado",
                            actionLabel = "Deshacer",
                        ) { scope.launch { viewModel.undoDeletePayment() } }
                    }
                }
                deletingPayment = null
            },
            onDismiss = { deletingPayment = null },
        )
    }
}

@Composable
private fun TotalRow(
    label: String,
    emptyLabel: String,
    loans: List<PersonalLoanView>,
    color: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.size(8.dp))
        Column(
            modifier = Modifier.widthIn(max = 160.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (loans.isEmpty()) {
                Text(
                    text = emptyLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            } else {
                val byCurrency = loans.groupBy { it.currency }
                    .mapValues { (_, list) -> list.sumOf { it.remainingMinor } }
                Text(
                    text = byCurrency.entries.joinToString(" · ") { (currency, minor) ->
                        MoneyFormatter.formatMinor(minor, currency)
                    },
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFeatureSettings = TNUM,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = color,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoanRow(
    loan: PersonalLoanView,
    nowMs: Long,
    onOpen: () -> Unit,
    onPay: () -> Unit,
    onSettle: () -> Unit,
    onForgive: (() -> Unit)?,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = loan.personName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusLabel(loan),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.size(8.dp))
            Column(
                modifier = Modifier.widthIn(max = 140.dp),
                horizontalAlignment = Alignment.End,
            ) {
                MoneyText(
                    amountMinor = loan.remainingMinor,
                    currency = loan.currency,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 140.dp),
                )
                Text(
                    text = if (loan.isOpen) "pendiente" else "saldo",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        ThinBar(progress = loan.progress, over = false)
        Spacer(Modifier.height(6.dp))
        Text(
            text = buildString {
                append(if (loan.isLent) "Cobrado " else "Pagado ")
                append(MoneyFormatter.formatMinor(loan.paidMinor, loan.currency))
                append(" de ")
                append(MoneyFormatter.formatMinor(loan.principalMinor, loan.currency))
                dueLabel(loan.dueAt, nowMs)?.let { append(" · ").append(it) }
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
            color = if (isOverdue(loan.dueAt, nowMs)) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (loan.note != null) {
            Text(
                text = loan.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (loan.isOpen) {
                TextButton(onClick = onPay) {
                    Text(if (loan.isLent) "Registrar cobro" else "Registrar pago", maxLines = 1)
                }
                TextButton(onClick = onSettle) { Text("Saldado", maxLines = 1) }
                if (onForgive != null) {
                    TextButton(onClick = onForgive) { Text("Perdonar", maxLines = 1) }
                }
            } else {
                TextButton(onClick = onOpen) { Text("Ver detalle", maxLines = 1) }
            }
        }
    }
}

private fun statusLabel(loan: PersonalLoanView): String = when (loan.status) {
    LoanStatus.OPEN -> if (loan.isLent) "Te debe" else "Le debes"
    LoanStatus.SETTLED -> "Saldado"
    LoanStatus.FORGIVEN -> "Perdonado"
}

private fun dueLabel(dueAt: Long?, nowMs: Long): String? {
    if (dueAt == null) return null
    val days = (MonthBuckets.startOfDay(dueAt) - MonthBuckets.startOfDay(nowMs)) / 86_400_000L
    return when {
        days > 1L -> "vence en $days días"
        days == 1L -> "vence en 1 día"
        days == 0L -> "vence hoy"
        days == -1L -> "vencido hace 1 día"
        else -> "vencido hace ${-days} días"
    }
}

private fun isOverdue(dueAt: Long?, nowMs: Long): Boolean =
    dueAt != null && MonthBuckets.startOfDay(dueAt) < MonthBuckets.startOfDay(nowMs)

@Composable
private fun DetailDialog(
    loan: PersonalLoanView,
    onDismiss: () -> Unit,
    onPay: () -> Unit,
    onSettle: () -> Unit,
    onForgive: () -> Unit,
    onReopen: () -> Unit,
    onDeletePayment: (LoanPaymentView) -> Unit,
    onDeleteLoan: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(loan.personName) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Pendiente",
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(
                        amountMinor = loan.remainingMinor,
                        currency = loan.currency,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 2,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                }
                Text(
                    text = "Prestado " + MoneyFormatter.formatMinor(loan.principalMinor, loan.currency) +
                        (if (loan.isLent) " · Cobrado " else " · Pagado ") +
                        MoneyFormatter.formatMinor(loan.paidMinor, loan.currency),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Desde el " + formatDate(loan.startedAt) +
                        (loan.dueAt?.let { " · vence el " + formatDate(it) } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                loan.note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    text = "Historial",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (loan.payments.isEmpty()) {
                    Text(
                        text = "Todavía no hay cobros ni pagos registrados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    loan.payments.forEach { payment ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = formatDate(payment.paidAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                payment.note?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                            MoneyText(
                                amountMinor = payment.amountMinor,
                                currency = payment.currency,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(max = 110.dp),
                            )
                            TextButton(onClick = { onDeletePayment(payment) }) {
                                Text("Borrar", color = MaterialTheme.colorScheme.error, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        },
        dismissButton = {
            Row {
                if (loan.isOpen) {
                    TextButton(onClick = onSettle) { Text("Saldado") }
                    if (loan.isLent) {
                        TextButton(onClick = onForgive) { Text("Perdonar") }
                    }
                } else {
                    TextButton(onClick = onReopen) { Text("Reabrir") }
                }
                TextButton(onClick = onDeleteLoan) {
                    Text("Borrar", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}

private enum class LoanMode { NONE, ACCOUNT, LINK }

private enum class PaymentMode { ACCOUNT, LINK, MARK }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddLoanSheet(
    accounts: List<AccountEntity>,
    personNames: List<String>,
    recent: List<TransactionEntity>,
    linkedTxIds: Set<Long>,
    onDismiss: () -> Unit,
    onSave: (
        direction: LoanDirection,
        person: String,
        amount: String,
        currency: String,
        startedAt: Long,
        dueAt: Long?,
        note: String,
        accountId: Long?,
        txId: Long?,
    ) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var direction by remember { mutableStateOf(LoanDirection.LENT) }
    var person by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("USD") }
    var note by remember { mutableStateOf("") }
    var startedAt by remember { mutableStateOf(nowMillis()) }
    var hasDue by remember { mutableStateOf(false) }
    var dueAt by remember { mutableStateOf(MonthBuckets.dateInMonths(nowMillis(), 1)) }
    var mode by remember {
        mutableStateOf(if (accounts.isEmpty()) LoanMode.NONE else LoanMode.ACCOUNT)
    }
    var accountId by remember {
        mutableStateOf(accounts.firstOrNull()?.id)
    }
    var selectedTx by remember { mutableStateOf<Long?>(null) }

    val expectedSign = if (direction == LoanDirection.LENT) -1 else 1
    val candidates = remember(recent, accounts, linkedTxIds, expectedSign) {
        LoanMovementMatcher.candidates(
            transactions = recent,
            accountsById = accounts.associateBy { it.id },
            expectedSign = expectedSign,
            linkedTxIds = linkedTxIds,
            nowMs = nowMillis(),
        )
    }
    LaunchedEffect(mode) {
        if (mode == LoanMode.LINK && selectedTx == null) {
            selectedTx = candidates.firstOrNull()?.transactionId
        }
        if (mode == LoanMode.LINK && candidates.isEmpty()) {
            mode = if (accounts.isEmpty()) LoanMode.NONE else LoanMode.ACCOUNT
        }
    }
    val validAmount = if (mode == LoanMode.LINK) {
        selectedTx != null
    } else {
        AmountValidation.parsePositive(amount, currency) != null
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
            Text("Nuevo préstamo", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = direction == LoanDirection.LENT,
                    onClick = { direction = LoanDirection.LENT; selectedTx = null },
                    label = { Text("Presté (me deben)") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = direction == LoanDirection.BORROWED,
                    onClick = { direction = LoanDirection.BORROWED; selectedTx = null },
                    label = { Text("Me prestaron (debo)") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            OutlinedTextField(
                value = person,
                onValueChange = { person = it },
                label = { Text("Persona") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag(TestTags.LOAN_PERSON),
            )
            if (personNames.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    personNames.take(5).forEach { name ->
                        FilterChip(
                            selected = person == name,
                            onClick = { person = name },
                            label = { Text(name) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                listOf("USD", "VES").forEach { code ->
                    FilterChip(
                        selected = currency == code,
                        onClick = { currency = code },
                        label = { Text(code) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            if (mode != LoanMode.LINK) {
                AmountField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Monto (" + currency + ")",
                    currencyCode = currency,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag(TestTags.LOAN_AMOUNT),
                )
            }
            DateRow("Fecha", startedAt) { startedAt = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = hasDue, onCheckedChange = { hasDue = it })
                Text(
                    text = "Tiene vencimiento",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (hasDue) {
                DateRow("Vence", dueAt) { dueAt = it }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Nota (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Text(
                text = "Movimiento",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 12.dp),
            )
            ModeOption(
                selected = mode == LoanMode.ACCOUNT,
                title = "Registrar en una cuenta",
                onSelect = { mode = LoanMode.ACCOUNT },
            )
            if (mode == LoanMode.ACCOUNT) {
                if (accounts.isEmpty()) {
                    Text(
                        text = "No hay cuentas líquidas. Puedes anotarlo sin movimiento.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                    )
                } else {
                    accounts.forEach { account ->
                        AccountChoice(
                            account = account,
                            selected = accountId == account.id,
                            onClick = { accountId = account.id },
                        )
                    }
                }
            }
            ModeOption(
                selected = mode == LoanMode.LINK,
                title = "Ya lo registré en el banco",
                onSelect = { mode = LoanMode.LINK },
            )
            if (mode == LoanMode.LINK) {
                CandidateList(
                    candidates = candidates,
                    selectedTx = selectedTx,
                    onSelect = { selectedTx = it },
                )
            }
            ModeOption(
                selected = mode == LoanMode.NONE,
                title = "Sin movimiento (solo la cuenta aparte)",
                onSelect = { mode = LoanMode.NONE },
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                onClick = {
                    onSave(
                        direction,
                        person,
                        amount,
                        currency,
                        startedAt,
                        if (hasDue) dueAt else null,
                        note,
                        if (mode == LoanMode.ACCOUNT) accountId else null,
                        if (mode == LoanMode.LINK) selectedTx else null,
                    )
                },
                enabled = person.isNotBlank() && validAmount,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.LOAN_SAVE),
            ) { Text("Guardar préstamo") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaymentSheet(
    loan: PersonalLoanView,
    accounts: List<AccountEntity>,
    recent: List<TransactionEntity>,
    linkedTxIds: Set<Long>,
    onDismiss: () -> Unit,
    onSave: (
        amount: String,
        currency: String,
        paidAt: Long,
        accountId: Long?,
        txId: Long?,
        note: String,
        allowOverpayment: Boolean,
    ) -> Unit,
    onPreview: suspend (Long, String, String, Long) -> Long?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var amount by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(loan.currency) }
    var paidAt by remember { mutableStateOf(nowMillis()) }
    var note by remember { mutableStateOf("") }
    var mode by remember {
        mutableStateOf(if (accounts.isEmpty()) PaymentMode.MARK else PaymentMode.ACCOUNT)
    }
    var accountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var selectedTx by remember { mutableStateOf<Long?>(null) }
    var equivalent by remember { mutableStateOf<Long?>(null) }
    var confirmOverpayment by remember { mutableStateOf(false) }

    val expectedSign = if (loan.isLent) 1 else -1
    val candidates = remember(recent, accounts, linkedTxIds, expectedSign) {
        LoanMovementMatcher.candidates(
            transactions = recent,
            accountsById = accounts.associateBy { it.id },
            expectedSign = expectedSign,
            linkedTxIds = linkedTxIds,
            nowMs = nowMillis(),
        )
    }
    LaunchedEffect(mode) {
        if (mode == PaymentMode.LINK && selectedTx == null) {
            selectedTx = candidates.firstOrNull()?.transactionId
        }
        if (mode == PaymentMode.LINK && candidates.isEmpty()) {
            mode = if (accounts.isEmpty()) PaymentMode.MARK else PaymentMode.ACCOUNT
        }
    }
    val parsed = AmountNormalizer.parseMinor(amount, currency)
    LaunchedEffect(parsed, currency, paidAt, loan.id) {
        equivalent = parsed?.let { onPreview(it, currency, loan.currency, paidAt) }
    }
    val overpay = equivalent != null && equivalent!! > loan.remainingMinor

    fun submit(allowOverpayment: Boolean) {
        onSave(
            amount,
            currency,
            paidAt,
            if (mode == PaymentMode.ACCOUNT) accountId else null,
            if (mode == PaymentMode.LINK) selectedTx else null,
            note,
            allowOverpayment,
        )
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
            Text(
                text = if (loan.isLent) "Registrar cobro" else "Registrar pago",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = loan.personName + " · pendiente " +
                    MoneyFormatter.formatMinor(loan.remainingMinor, loan.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ModeOption(
                selected = mode == PaymentMode.ACCOUNT,
                title = "Desde una cuenta",
                onSelect = { mode = PaymentMode.ACCOUNT },
            )
            if (mode == PaymentMode.ACCOUNT) {
                if (accounts.isEmpty()) {
                    Text(
                        text = "No hay cuentas líquidas para mover el dinero.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
                    )
                } else {
                    accounts.forEach { account ->
                        AccountChoice(
                            account = account,
                            selected = accountId == account.id,
                            onClick = { accountId = account.id },
                        )
                    }
                }
            }
            ModeOption(
                selected = mode == PaymentMode.LINK,
                title = "Ya lo registré en el banco",
                onSelect = { mode = PaymentMode.LINK },
            )
            if (mode == PaymentMode.LINK) {
                CandidateList(
                    candidates = candidates,
                    selectedTx = selectedTx,
                    onSelect = { selectedTx = it },
                )
            }
            ModeOption(
                selected = mode == PaymentMode.MARK,
                title = "Solo anotar (sin movimiento)",
                onSelect = { mode = PaymentMode.MARK },
            )
            if (mode != PaymentMode.LINK) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    listOf(loan.currency, if (loan.currency == "USD") "VES" else "USD")
                        .distinct()
                        .forEach { code ->
                            FilterChip(
                                selected = currency == code,
                                onClick = { currency = code },
                                label = { Text(code) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                }
                AmountField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Monto (" + currency + ")",
                    currencyCode = currency,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag(TestTags.LOAN_PAYMENT_AMOUNT),
                )
                if (currency != loan.currency && equivalent != null) {
                    Text(
                        text = "Equivale a " +
                            MoneyFormatter.formatMinor(equivalent!!, loan.currency),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DateRow("Fecha", paidAt) { paidAt = it }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Nota (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            if (overpay && mode != PaymentMode.LINK) {
                Text(
                    text = "El monto supera el saldo pendiente.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            val canSave = when (mode) {
                PaymentMode.ACCOUNT -> accountId != null && parsed != null && parsed > 0L
                PaymentMode.LINK -> selectedTx != null
                PaymentMode.MARK -> parsed != null && parsed > 0L
            }
            PrimaryButton(
                onClick = {
                    if (overpay && mode != PaymentMode.LINK) {
                        confirmOverpayment = true
                    } else {
                        submit(false)
                    }
                },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.LOAN_PAYMENT_SUBMIT),
            ) { Text(if (loan.isLent) "Registrar cobro" else "Registrar pago") }
        }
    }

    if (confirmOverpayment) {
        ConfirmDeleteDialog(
            title = "El monto supera el saldo",
            message = "Vas a registrar más de lo pendiente. ¿Continuar?",
            confirmLabel = "Continuar",
            destructive = false,
            onConfirm = { confirmOverpayment = false; submit(true) },
            onDismiss = { confirmOverpayment = false },
        )
    }
}

@Composable
private fun ModeOption(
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
private fun AccountChoice(
    account: AccountEntity,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = 44.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = account.currency + moneySuffix(account),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private fun moneySuffix(account: AccountEntity): String =
    account.lastBalanceMinor?.let { " · " + MoneyFormatter.formatMinor(it, account.currency) } ?: ""

@Composable
private fun CandidateList(
    candidates: List<LoanMovementCandidate>,
    selectedTx: Long?,
    onSelect: (Long) -> Unit,
) {
    if (candidates.isEmpty()) {
        Text(
            text = "No encontramos movimientos recientes que coincidan. Puedes registrarlo " +
                "desde una cuenta.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 44.dp, bottom = 8.dp),
        )
    } else {
        candidates.forEach { candidate ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = selectedTx == candidate.transactionId,
                        role = Role.RadioButton,
                        onClick = { onSelect(candidate.transactionId) },
                    )
                    .padding(start = 44.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selectedTx == candidate.transactionId, onClick = null)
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
                Text(
                    text = MoneyFormatter.formatMinor(abs(candidate.amountMinor), candidate.currency),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 110.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRow(label: String, epochMs: Long, onChange: (Long) -> Unit) {
    var show by remember { mutableStateOf(false) }
    TextButton(
        onClick = { show = true },
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(label + ": " + formatDate(epochMs))
    }
    if (show) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = MonthBuckets.toPickerMillis(epochMs),
        )
        DatePickerDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { picked ->
                            val timeOfDay = epochMs - MonthBuckets.startOfDay(epochMs)
                            onChange(MonthBuckets.fromPickerMillis(picked) + timeOfDay)
                        }
                        show = false
                    },
                ) { Text("Listo") }
            },
            dismissButton = {
                TextButton(onClick = { show = false }) { Text("Cancelar") }
            },
        ) {
            DatePicker(state = picker)
        }
    }
}
