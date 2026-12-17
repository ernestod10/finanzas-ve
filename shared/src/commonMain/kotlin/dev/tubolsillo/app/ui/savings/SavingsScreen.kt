package dev.tubolsillo.app.ui.savings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.MinorConversion
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.SavingsAutoContribution
import dev.tubolsillo.app.domain.model.SavingsGoalView
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.EmptyState
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.MoneyText
import dev.tubolsillo.app.ui.components.ThinBar
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.dashboard.AddAccountDialog
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import dev.tubolsillo.app.ui.theme.TubolsilloShapes
import org.koin.compose.viewmodel.koinViewModel

/**
 * Objetivos de ahorro: cuánto llevas, cuánto falta y cuánto hay que apartar por
 * mes para llegar a la fecha límite.
 */
@Composable
fun SavingsScreen(
    onBack: () -> Unit,
    viewModel: SavingsViewModel = koinViewModel(),
) {
    val goals by viewModel.goals.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val rates by viewModel.rates.collectAsState()
    val message by viewModel.message.collectAsState()
    val autoContributions by viewModel.autoContributions.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var addingAccount by remember { mutableStateOf(false) }
    var contributing by remember { mutableStateOf<SavingsGoalView?>(null) }
    var autoGoal by remember { mutableStateOf<SavingsGoalView?>(null) }
    var deleting by remember { mutableStateOf<SavingsGoalView?>(null) }
    val snackbar = LocalSnackbar.current

    LaunchedEffect(message) {
        message?.let { msg ->
            val txId = msg.undoContributionTxId
            if (txId != null) {
                snackbar?.show(
                    message = msg.text,
                    actionLabel = "Deshacer",
                ) { viewModel.undoContribution(txId) }
            } else {
                snackbar?.show(msg.text)
            }
            viewModel.clearMessage()
        }
    }

    IOSScreen(
        title = "Objetivos de ahorro",
        onBack = onBack,
        actions = { TextButton(onClick = { adding = true }) { Text("Nuevo") } },
    ) {
        if (goals.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    title = "Sin objetivos",
                    text = "Aún no tienes objetivos. Crea uno con un monto y, si quieres, una " +
                        "fecha: la app te dirá cuánto apartar cada mes.",
                    actionLabel = "Crear mi primer objetivo",
                    onAction = { adding = true },
                )
            }
        } else {
            item(key = "list-h") { GroupHeader("Tus metas") }
            item(key = "list") {
                GroupedGroup {
                    goals.forEachIndexed { index, goal ->
                        if (index > 0) GroupSeparator()
                        GoalRow(
                            goal = goal,
                            nowMs = viewModel.now(),
                            autoContribution = autoContributions.firstOrNull { it.goalId == goal.id },
                            onContribute = { contributing = goal },
                            onQuickContribute = { viewModel.contributeSuggested(goal) },
                            onConfigureAuto = { autoGoal = goal },
                            onRemoveAuto = { viewModel.removeAutoContribution(goal) },
                            onDelete = { deleting = goal },
                        )
                    }
                }
            }
        }
    }

    if (adding) {
        AddGoalDialog(
            onDismiss = { adding = false },
            onSave = { name, target, deadline, currency ->
                viewModel.addGoal(name, target, deadline, currency)
                adding = false
            },
        )
    }
    if (addingAccount) {
        AddAccountDialog(
            onDismiss = { addingAccount = false },
            onSave = { institution, name, kind, currency, initialMinor, limitMinor, colorHex ->
                viewModel.addAccount(
                    institution = institution,
                    name = name,
                    kind = kind,
                    currencyCode = currency,
                    initialBalanceMinor = initialMinor,
                    creditLimitMinor = limitMinor,
                    colorHex = colorHex,
                )
                addingAccount = false
            },
        )
    }
    contributing?.let { goal ->
        ContributeDialog(
            goal = goal,
            accounts = accounts,
            usdPerUnit = rates,
            onDismiss = { contributing = null },
            onCreateAccount = { addingAccount = true },
            onSave = { amount, accountId ->
                viewModel.contribute(goal, amount, accountId)
                contributing = null
            },
        )
    }
    autoGoal?.let { goal ->
        AutoContributionDialog(
            goal = goal,
            existing = autoContributions.firstOrNull { it.goalId == goal.id },
            accounts = accounts,
            nowMs = viewModel.now(),
            onDismiss = { autoGoal = null },
            onCreateAccount = { addingAccount = true },
            onSave = { amount, day, accountId ->
                viewModel.saveAutoContribution(goal, amount, day, accountId)
                autoGoal = null
            },
        )
    }
    deleting?.let { goal ->
        val savedText = MoneyFormatter.formatMinor(goal.savedMinor, goal.currency)
        ConfirmDeleteDialog(
            title = "¿Archivar «${goal.name}»?",
            message = "El objetivo tiene $savedText ahorrados. Dejará de mostrarse y los aportes registrados se conservan.",
            confirmLabel = "Archivar",
            destructive = false,
            onConfirm = {
                viewModel.archive(goal)
                deleting = null
                snackbar?.show(
                    message = "Objetivo «${goal.name}» archivado",
                    actionLabel = "Deshacer",
                ) { viewModel.restore(goal) }
            },
            onDismiss = { deleting = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalRow(
    goal: SavingsGoalView,
    nowMs: Long,
    autoContribution: SavingsAutoContribution?,
    onContribute: () -> Unit,
    onQuickContribute: () -> Unit,
    onConfigureAuto: () -> Unit,
    onRemoveAuto: () -> Unit,
    onDelete: () -> Unit,
) {
    val overdue = goal.isOverdue(nowMs)
    val suggestion = goal.suggestedPerMonth(nowMs)
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = goal.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = MoneyFormatter.formatMinor(goal.savedMinor, goal.currency) + " de " +
                        MoneyFormatter.formatMinor(goal.targetMinor, goal.currency),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = (goal.progress * 100).toInt().toString() + " %",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = if (goal.isComplete) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 90.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        ThinBar(progress = goal.progress, over = false)
        Spacer(Modifier.height(6.dp))
        if (!goal.isComplete) {
            Text(
                text = "Faltan " + MoneyFormatter.formatMinor(goal.remainingMinor, goal.currency),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = when {
                goal.isComplete -> "Meta completada"
                overdue -> "Fecha vencida"
                suggestion != null && goal.deadlineAt != null ->
                    "Sugerido: " + MoneyFormatter.formatMinor(suggestion, goal.currency) +
                        " al mes para llegar en " + formatDate(goal.deadlineAt)
                suggestion != null ->
                    "Sin fecha · Sugerido: " + MoneyFormatter.formatMinor(suggestion, goal.currency) +
                        " al mes (a 6 meses)"
                else -> ""
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM),
            color = when {
                goal.isComplete -> MaterialTheme.colorScheme.primary
                overdue -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        FlowRow(
            horizontalArrangement = Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(onClick = onDelete) {
                Text("Eliminar", color = MaterialTheme.colorScheme.error, maxLines = 1)
            }
            if (!goal.isComplete && suggestion != null) {
                TextButton(onClick = onQuickContribute) { Text("Aportar este mes", maxLines = 1) }
            }
            TextButton(onClick = onContribute) { Text("Apartar", maxLines = 1) }
        }
        if (autoContribution != null || !goal.isComplete) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Aporte mensual automático",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (autoContribution != null) {
                        Text(
                            text = "Próximo aporte: " +
                                formatDate(autoContribution.nextContributionAt(nowMs)) +
                                " · " +
                                MoneyFormatter.formatMinor(
                                    autoContribution.amountMinor,
                                    autoContribution.currency,
                                ),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Switch(
                    checked = autoContribution != null,
                    onCheckedChange = { checked ->
                        if (checked) onConfigureAuto() else onRemoveAuto()
                    },
                )
            }
        }
    }
}

@Composable
private fun AddGoalDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, target: String, deadline: Long?, currency: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("USD") }
    val now = remember { nowMillis() }
    val monthsInt = months.toIntOrNull()?.takeIf { it > 0 }
    val deadline = monthsInt?.let { MonthBuckets.dateInMonths(now, it) }
    val targetValid = dev.tubolsillo.app.core.money.AmountValidation.parsePositive(target, currency) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo objetivo") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("¿Para qué? (ej. Viaje)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Moneda de la meta",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("USD", "VES").forEach { code ->
                        GoalCurrencyChoice(
                            code = code,
                            selected = currency == code,
                            onClick = { currency = code },
                        )
                    }
                }
                AmountField(
                    value = target,
                    onValueChange = { target = it },
                    label = "Monto objetivo (" + currency + ")",
                    currencyCode = currency,
                    modifier = Modifier.padding(top = 8.dp),
                )
                AmountField(
                    value = months,
                    onValueChange = { value -> months = value.filter { it.isDigit() } },
                    label = "¿En cuántos meses? (opcional)",
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (deadline != null) {
                    Text(
                        text = "Fecha estimada: " + formatDate(deadline),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && targetValid,
                onClick = { onSave(name, target, deadline, currency) },
            ) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun GoalCurrencyChoice(code: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { contentDescription = "Moneda " + code },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = TubolsilloShapes.chip,
            color = if (selected) MaterialTheme.colorScheme.primary else TubolsilloColors.tileFill,
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContributeDialog(
    goal: SavingsGoalView,
    accounts: List<AccountEntity>,
    usdPerUnit: Map<String, Double>,
    onDismiss: () -> Unit,
    onCreateAccount: () -> Unit,
    onSave: (amount: String, accountId: Long?) -> Unit,
) {
    var amount by remember(goal.id) { mutableStateOf("") }
    // Por defecto sale de una cuenta en la moneda de la meta si existe; si no,
    // de cualquier cuenta y el aporte se convierte con la tasa del día.
    var accountId by remember(goal.id, accounts, goal.currency) {
        mutableStateOf(
            (accounts.firstOrNull { it.currency.equals(goal.currency, ignoreCase = true) }
                ?: accounts.firstOrNull())?.id,
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apartar para «${goal.name}»") },
        text = {
            Column {
                Text(
                    text = "Faltan " + MoneyFormatter.formatMinor(goal.remainingMinor, goal.currency),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AmountField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Monto (" + goal.currency + ")",
                    currencyCode = goal.currency,
                    modifier = Modifier.padding(top = 8.dp),
                )
                // Montos redondos: casi todos los aportes son 10/25/50.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    listOf(10, 25, 50, 100).forEach { quick ->
                        Surface(
                            onClick = { amount = quick.toString() },
                            shape = TubolsilloShapes.chip,
                            color = TubolsilloColors.tileFill,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = quick.toString(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                if (accounts.isNotEmpty()) {
                    Text(
                        text = "Sale de",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    accounts.forEach { account ->
                        AccountChoice(
                            name = account.name,
                            detail = account.currency,
                            selected = accountId == account.id,
                            onClick = { accountId = account.id },
                        )
                    }
                    // Cuánto quedaría en la cuenta elegida tras apartar: saldo
                    // real resultante, con signo y color.
                    val chosen = accounts.firstOrNull { it.id == accountId }
                    val parsedAmount = AmountNormalizer.parseMinor(amount, goal.currency)
                    val debitMinor = when {
                        parsedAmount == null || chosen == null -> null
                        chosen.currency.equals(goal.currency, ignoreCase = true) -> parsedAmount
                        else -> MinorConversion.convert(
                            amountMinor = parsedAmount,
                            fromCurrency = goal.currency,
                            toCurrency = chosen.currency,
                            usdPerUnit = usdPerUnit,
                        )
                    }
                    if (chosen != null && debitMinor != null &&
                        !chosen.currency.equals(goal.currency, ignoreCase = true)
                    ) {
                        Text(
                            text = "Equivale a " + MoneyFormatter.formatMinor(debitMinor, chosen.currency) +
                                " en " + chosen.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    val balance = chosen?.lastBalanceMinor
                    if (chosen != null && balance != null && debitMinor != null) {
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(
                                text = "Quedarían ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                amountMinor = balance - debitMinor,
                                currency = chosen.currency,
                                style = MaterialTheme.typography.bodySmall,
                                showSign = false,
                                colorize = true,
                                maxLines = 2,
                            )
                            Text(
                                text = " en " + chosen.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    AccountChoice(
                        name = "No descontar de ninguna cuenta",
                        selected = accountId == null,
                        onClick = { accountId = null },
                    )
                } else {
                    Text(
                        text = "No tienes cuentas: crea una para descontar el aporte de su saldo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(
                        onClick = onCreateAccount,
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text("Crear cuenta") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = dev.tubolsillo.app.core.money.AmountValidation
                    .parsePositive(amount, goal.currency) != null,
                onClick = { onSave(amount, accountId) },
            ) { Text("Apartar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun AutoContributionDialog(
    goal: SavingsGoalView,
    existing: SavingsAutoContribution?,
    accounts: List<AccountEntity>,
    nowMs: Long,
    onDismiss: () -> Unit,
    onCreateAccount: () -> Unit,
    onSave: (amount: String, day: String, accountId: Long?) -> Unit,
) {
    val defaultMinor = existing?.amountMinor
        ?: goal.suggestedPerMonth(nowMs)?.let { minOf(it, goal.remainingMinor) }
        ?: goal.remainingMinor
    var amount by remember(goal.id, existing?.amountMinor) {
        mutableStateOf(
            if (defaultMinor > 0) MoneyFormatter.formatMinor(defaultMinor, goal.currency, withSymbol = false)
            else "",
        )
    }
    var day by remember(goal.id, existing?.dayOfMonth) {
        mutableStateOf((existing?.dayOfMonth ?: 1).toString())
    }
    var accountId by remember(goal.id, existing?.accountId, accounts) {
        mutableStateOf(
            existing?.accountId
                ?: (accounts.firstOrNull { it.currency.equals(goal.currency, ignoreCase = true) }
                    ?: accounts.firstOrNull())?.id,
        )
    }
    val dayInt = day.toIntOrNull()?.takeIf { it in 1..31 }
    val amountValid = AmountNormalizer.parseMinor(amount, goal.currency)?.let { it > 0 } == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aporte mensual para «${goal.name}»") },
        text = {
            Column {
                Text(
                    text = "Se apartará automáticamente cada mes el día indicado, desde la cuenta elegida.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AmountField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Monto (" + goal.currency + ")",
                    currencyCode = goal.currency,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = day,
                    onValueChange = { value -> day = value.filter { it.isDigit() }.take(2) },
                    label = { Text("Día del mes (1 a 31)") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (accounts.isNotEmpty()) {
                    Text(
                        text = "Sale de",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    accounts.forEach { account ->
                        AccountChoice(
                            name = account.name,
                            detail = account.currency,
                            selected = accountId == account.id,
                            onClick = { accountId = account.id },
                        )
                    }
                } else {
                    Text(
                        text = "No tienes cuentas: crea una para programar el aporte.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(
                        onClick = onCreateAccount,
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text("Crear cuenta") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = amountValid && dayInt != null && accountId != null,
                onClick = { dayInt?.let { onSave(amount, it.toString(), accountId) } },
            ) { Text("Programar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun AccountChoice(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "Elegida",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
