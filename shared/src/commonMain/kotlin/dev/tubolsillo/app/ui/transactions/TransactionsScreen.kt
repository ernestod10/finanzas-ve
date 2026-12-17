package dev.tubolsillo.app.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.platform.rememberCsvExportPicker
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.TransactionFilterTotals
import dev.tubolsillo.app.domain.model.TransactionKindFilter
import dev.tubolsillo.app.ui.account.TagTransactionDialog
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupedItemSurface
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.MoneyText
import dev.tubolsillo.app.ui.components.TubolsilloCard
import dev.tubolsillo.app.ui.components.TxRow
import dev.tubolsillo.app.ui.components.dayMonthLabel
import dev.tubolsillo.app.ui.components.formatDate
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.viewmodel.koinViewModel

private const val DAY_MS = 24 * 60 * 60 * 1000L
private enum class DateField { FROM, TO }

/**
 * Movimientos: buscador instantáneo, filtro por cuenta y categoría, lista
 * agrupada por día y edición/categorización en vivo al tocar cualquier fila.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    viewModel: TransactionsViewModel = koinViewModel(),
    onAdd: () -> Unit = {},
) {
    val groupedByDay by viewModel.groupedByDay.collectAsState()
    val period by viewModel.period.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val allTags by viewModel.allTags.collectAsState()
    val accountNames by viewModel.accountNames.collectAsState()
    val categoryNames by viewModel.categoryNames.collectAsState()
    val selectedAccountId by viewModel.selectedAccountId.collectAsState()
    val selectedCategoryId by viewModel.selectedCategoryId.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val kindFilter by viewModel.kindFilter.collectAsState()
    val dateFromMs by viewModel.dateFromMs.collectAsState()
    val dateToMs by viewModel.dateToMs.collectAsState()
    val filterActive by viewModel.filterActive.collectAsState()
    val filterTotals by viewModel.filterTotals.collectAsState()
    val manualBankMatches by viewModel.manualBankMatches.collectAsState()
    val aiFilter by viewModel.aiFilter.collectAsState()
    val aiBusy by viewModel.aiBusy.collectAsState()
    val aiMessage by viewModel.aiMessage.collectAsState()
    val exportStatus by viewModel.exportStatus.collectAsState()
    val exportDate = Instant.fromEpochMilliseconds(nowMillis())
        .toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    val exportPicker = rememberCsvExportPicker("tubolsillo-movimientos-$exportDate.csv") { result ->
        viewModel.onExportResult(result)
    }
    var editingTx by remember { mutableStateOf<TransactionWithTags?>(null) }
    var datePickerTarget by remember { mutableStateOf<DateField?>(null) }
    var reviewingMatches by remember { mutableStateOf(false) }
    var combining by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbar = dev.tubolsillo.app.ui.components.LocalSnackbar.current

    LaunchedEffect(Unit) { viewModel.refreshManualBankMatches() }
    LaunchedEffect(manualBankMatches.isEmpty()) {
        if (manualBankMatches.isEmpty()) reviewingMatches = false
    }

    IOSScreen(
        title = "Registros",
        actions = {
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = "Nuevo registro")
            }
            IconButton(
                onClick = { viewModel.exportCsv(exportPicker) },
                enabled = groupedByDay.isNotEmpty(),
            ) {
                Icon(Icons.Filled.FileDownload, contentDescription = "Exportar CSV")
            }
        },
    ) {
        item(key = "search", contentType = "search") {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.updateSearchQuery(it) },
                    placeholder = { Text("Buscar comercio, categoría o etiqueta...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Limpiar búsqueda")
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                // Preguntar en lenguaje natural: el modelo traduce a filtro y el
                // filtrado ocurre aquí, así ninguna cifra la pone el modelo.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = aiMessage ?: "Pregunta: \"¿cuánto gasté en farmacia en septiembre?\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (aiBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            enabled = searchQuery.isNotBlank(),
                            onClick = { viewModel.askAi(searchQuery) },
                        ) { Text("Preguntar") }
                    }
                }
                aiFilter?.let { filter ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Filtro: " + filter.describe(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.clearAiFilter() }) { Text("Quitar") }
                    }
                }
            }
        }

        exportStatus?.let { status ->
            item(key = "export-status", contentType = "status") {
                GroupFooter(status)
            }
        }

        item(key = "filters", contentType = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(TransactionsPeriod.entries, key = { it.name }) { option ->
                        AccountFilterChip(
                            label = option.label,
                            selected = period == option,
                            onClick = { viewModel.selectPeriod(option) },
                        )
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(TransactionKindFilter.entries, key = { it.name }) { option ->
                        AccountFilterChip(
                            label = option.label,
                            selected = kindFilter == option,
                            onClick = { viewModel.selectKind(option) },
                        )
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "__all_acc") {
                        AccountFilterChip(
                            label = "Todas las cuentas",
                            selected = selectedAccountId == null,
                            onClick = { viewModel.selectAccount(null) },
                        )
                    }
                    items(accounts, key = { it.id }) { account ->
                        AccountFilterChip(
                            label = account.name,
                            selected = selectedAccountId == account.id,
                            onClick = { viewModel.selectAccount(account.id) },
                        )
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "__all_cat") {
                        AccountFilterChip(
                            label = "Todas las categorías",
                            selected = selectedCategoryId == null,
                            onClick = { viewModel.selectCategory(null) },
                        )
                    }
                    item(key = "__uncat") {
                        AccountFilterChip(
                            label = "Sin categoría",
                            selected = selectedCategoryId == -1L,
                            onClick = { viewModel.selectCategory(-1L) },
                        )
                    }
                    items(categories, key = { it.id }) { cat ->
                        AccountFilterChip(
                            label = cat.name,
                            selected = selectedCategoryId == cat.id,
                            onClick = { viewModel.selectCategory(cat.id) },
                        )
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "date_from") {
                        AccountFilterChip(
                            label = "Desde: " + (dateFromMs?.let { dayMonthLabel(it) } ?: "elegir"),
                            selected = dateFromMs != null,
                            onClick = { datePickerTarget = DateField.FROM },
                        )
                    }
                    item(key = "date_to") {
                        AccountFilterChip(
                            label = "Hasta: " + (dateToMs?.let { dayMonthLabel(it - 1) } ?: "elegir"),
                            selected = dateToMs != null,
                            onClick = { datePickerTarget = DateField.TO },
                        )
                    }
                    if (dateFromMs != null || dateToMs != null) {
                        item(key = "date_clear") {
                            AccountFilterChip(
                                label = "Quitar fechas",
                                selected = false,
                                onClick = {
                                    viewModel.setDateFrom(null)
                                    viewModel.setDateTo(null)
                                },
                            )
                        }
                    }
                }
            }
        }

        filterTotals?.takeIf { filterActive }?.let { totals ->
            item(key = "filter-summary", contentType = "summary") {
                FilterSummaryCard(
                    totals = totals,
                    onClear = { viewModel.clearFilters() },
                )
            }
        }

        if (manualBankMatches.isNotEmpty()) {
            item(key = "duplicate-banner", contentType = "banner") {
                DuplicateMatchesBanner(
                    count = manualBankMatches.size,
                    onReview = { reviewingMatches = true },
                )
            }
        }

        if (groupedByDay.isEmpty()) {
            item(key = "empty") {
                GroupFooter(
                    if (filterActive) "No hay movimientos con estos filtros"
                    else "No hay movimientos en este período."
                )
            }
        }

        val catColorById = categories.associate { it.id to it.colorHex }
        // Un grupo por día virtualizado fila por fila para scroll y cambio de página a 120Hz.
        groupedByDay.forEach { group ->
            val day = group.dayLabel
            val txs = group.transactions
            item(key = "h-$day", contentType = "header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GroupHeader(day, modifier = Modifier.weight(1f))
                    group.netUsd?.let { net ->
                        Text(
                            text = (if (net >= 0) "+" else "−") +
                                MoneyFormatter.formatUsd(kotlin.math.abs(net)),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM,
                            ),
                            color = if (net >= 0) TubolsilloColors.positive else TubolsilloColors.negative,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .widthIn(max = 120.dp),
                        )
                    }
                }
            }
            itemsIndexed(
                items = txs,
                key = { _, tx -> tx.transaction.id },
                contentType = { _, _ -> "tx_row" },
            ) { index, tx ->
                GroupedItemSurface(
                    isFirst = index == 0,
                    isLast = index == txs.lastIndex,
                ) {
                    TxRow(
                        tx = tx,
                        accountName = accountNames[tx.transaction.accountId],
                        onClick = { editingTx = tx },
                        categoryName = tx.transaction.categoryId?.let { categoryNames[it] },
                        categoryColorHex = tx.transaction.categoryId?.let { catColorById[it] },
                        showSeparator = index != txs.lastIndex,
                    )
                }
            }
        }
    }

    editingTx?.let { tx ->
        var hasInstallments by remember(tx.transaction.id) { mutableStateOf(false) }
        var loanMessage by remember(tx.transaction.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(tx.transaction.id) {
            hasInstallments = viewModel.isPurchaseWithInstallments(tx.transaction.id)
            loanMessage = viewModel.loanMovementMessage(tx.transaction.id)
        }
        TagTransactionDialog(
            tx = tx,
            allTags = allTags,
            categories = categories,
            amountEditBlockedReason = loanMessage,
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
            onDelete = {
                viewModel.deleteTransaction(tx.transaction.id)
                editingTx = null
                snackbar?.show(
                    message = "Movimiento eliminado",
                    actionLabel = "Deshacer",
                ) { viewModel.undoDelete(tx.transaction.id) }
            },
            deleteMessage = if (hasInstallments) {
                "Se anularán también las cuotas y sus pagos."
            } else {
                null
            },
        )
    }

    datePickerTarget?.let { target ->
        val initial = when (target) {
            DateField.FROM -> dateFromMs
            DateField.TO -> dateToMs?.minus(DAY_MS)
        } ?: nowMillis()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = MonthBuckets.toPickerMillis(initial),
        )
        DatePickerDialog(
            onDismissRequest = { datePickerTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { picked ->
                            val dayStart = MonthBuckets.fromPickerMillis(picked)
                            when (target) {
                                DateField.FROM -> viewModel.setDateFrom(dayStart)
                                DateField.TO -> viewModel.setDateTo(dayStart + DAY_MS)
                            }
                        }
                        datePickerTarget = null
                    },
                ) { Text("Listo") }
            },
            dismissButton = {
                TextButton(onClick = { datePickerTarget = null }) { Text("Cancelar") }
            },
        ) {
            DatePicker(state = picker)
        }
    }

    if (reviewingMatches && manualBankMatches.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { if (!combining) reviewingMatches = false },
            title = { Text("Movimientos parecidos") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "¿Combinar el registro manual con el movimiento del banco?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    manualBankMatches.forEach { match ->
                        val manual = match.manual
                        val bank = match.bank.transaction
                        val bankAccount = accountNames[bank.accountId] ?: "Cuenta"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    "Manual",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    manual.description.ifBlank { "Movimiento manual" },
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    formatDate(manual.occurredAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                MoneyText(
                                    amountMinor = manual.amountMinor,
                                    currency = manual.currency,
                                    style = MaterialTheme.typography.titleSmall,
                                    showSign = true,
                                    colorize = true,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Banco · $bankAccount",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    bank.description.ifBlank { "Movimiento bancario" },
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    formatDate(bank.occurredAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                MoneyText(
                                    amountMinor = bank.amountMinor,
                                    currency = bank.currency,
                                    style = MaterialTheme.typography.titleSmall,
                                    showSign = true,
                                    colorize = true,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        enabled = !combining,
                                        onClick = { viewModel.dismissManualBankMatch(manual.id) },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("Dejar ambos") }
                                    TextButton(
                                        enabled = !combining,
                                        onClick = {
                                            if (!combining) {
                                                combining = true
                                                scope.launch {
                                                    val result = runCatching {
                                                        viewModel.combineManualWithBank(manual.id, bank.id)
                                                    }.getOrNull()
                                                    combining = false
                                                    if (result == null) {
                                                        snackbar?.show("No se pudo combinar. Inténtalo otra vez.")
                                                    } else {
                                                        snackbar?.show(
                                                            message = "Movimientos combinados",
                                                            actionLabel = "Deshacer",
                                                        ) { viewModel.undoCombine(result) }
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("Combinar") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !combining,
                    onClick = { reviewingMatches = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Cerrar") }
            },
        )
    }
}

@Composable
private fun FilterSummaryCard(totals: TransactionFilterTotals, onClear: () -> Unit) {
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column {
            Text(
                text = if (totals.count == 1) "1 movimiento" else "${totals.count} movimientos",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (totals.inUsd) {
                Text(
                    text = "Totales en USD",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onClear,
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 48.dp),
            ) { Text("Limpiar filtros", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryTotal(
                label = "Ingresos",
                value = "+" + MoneyFormatter.formatMinor(totals.incomeMinor, totals.currency),
                color = TubolsilloColors.positive,
                modifier = Modifier.weight(1f),
            )
            SummaryTotal(
                label = "Gastos",
                value = "−" + MoneyFormatter.formatMinor(totals.expenseMinor, totals.currency),
                color = TubolsilloColors.negative,
                modifier = Modifier.weight(1f),
            )
            SummaryTotal(
                label = "Neto",
                value = (if (totals.netMinor < 0) "−" else "+") +
                    MoneyFormatter.formatMinor(kotlin.math.abs(totals.netMinor), totals.currency),
                color = if (totals.netMinor < 0) TubolsilloColors.negative
                else TubolsilloColors.positive,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryTotal(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM),
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DuplicateMatchesBanner(count: Int, onReview: () -> Unit) {
    TubolsilloCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (count == 1) {
                        "1 movimiento se parece a un movimiento bancario"
                    } else {
                        "$count movimientos se parecen a movimientos bancarios"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Revísalos para no contar el mismo gasto dos veces.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onReview,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Revisar", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun AccountFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape = RoundedCornerShape(50),
        modifier = Modifier.heightIn(min = 48.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}
