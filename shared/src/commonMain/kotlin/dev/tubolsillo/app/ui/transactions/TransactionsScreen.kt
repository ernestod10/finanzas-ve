package dev.tubolsillo.app.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.platform.rememberCsvExportPicker
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.ui.account.TagTransactionDialog
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupedItemSurface
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.TxRow
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.viewmodel.koinViewModel

/**
 * Movimientos: buscador instantáneo, filtro por cuenta y categoría, lista
 * agrupada por día y edición/categorización en vivo al tocar cualquier fila.
 */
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
    val snackbar = dev.tubolsillo.app.ui.components.LocalSnackbar.current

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
                                Icon(Icons.Filled.Clear, contentDescription = "Limpiar")
                            }
                        }
                    },
                    singleLine = true,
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
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransactionsPeriod.entries.forEach { option ->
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
                if (categories.isNotEmpty()) {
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
                }
            }
        }

        if (groupedByDay.isEmpty()) {
            item(key = "empty") {
                GroupFooter("No hay movimientos que coincidan con el filtro actual.")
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
}

@Composable
private fun AccountFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}
