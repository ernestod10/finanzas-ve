package dev.tubolsillo.app.ui.credits

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.CreditItem
import dev.tubolsillo.app.domain.model.CreditsOverview
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.model.InstallmentLine
import dev.tubolsillo.app.domain.model.PayoffPlanner
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.DisclosureChevron
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupRow
import dev.tubolsillo.app.ui.components.GroupSeparator
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.TubolsilloCard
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
    onOpenPurchases: (Institution) -> Unit = {},
    viewModel: CreditsViewModel = koinViewModel(),
) {
    val overview by viewModel.overview.collectAsState()
    val ubiiEnabled by viewModel.ubiiEnabled.collectAsState()
    val liquidAccounts by viewModel.liquidAccounts.collectAsState()
    var editingLimit by remember { mutableStateOf<CreditItem?>(null) }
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

    // Ubii solo cuenta para las deudas visibles si está activada; si no, se
    // avisa abajo que hay compras ocultas.
    val hiddenUbii = !ubiiEnabled && overview.items.any {
        it.isBnpl && it.institutionKey == Institution.UBII.key
    }
    val visibleOverview = if (ubiiEnabled) {
        overview
    } else {
        overview.copy(items = overview.items.filterNot {
            it.institutionKey == Institution.UBII.key
        })
    }
    val casheaItem = visibleOverview.items.firstOrNull {
        it.isBnpl && it.institutionKey == Institution.CASHEA.key
    }
    val ubiiItem = visibleOverview.items.firstOrNull {
        it.isBnpl && it.institutionKey == Institution.UBII.key
    }

    IOSScreen(title = "Créditos", onBack = onBack) {
        item(key = "resumen") { CreditsSummary(visibleOverview) }

        val payoff = PayoffPlanner.plan(visibleOverview.items)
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
                                Text(
                                    step.item.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = MoneyFormatter.formatMinor(step.item.debtMinor, step.item.currency) +
                                        (step.months?.let { " · ~" + it + " meses con el mínimo" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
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

        item(key = "purchases-h") { GroupHeader("Compras a cuotas") }
        item(key = "purchases") {
            GroupedGroup {
                PurchasesLinkRow(Institution.CASHEA, casheaItem) {
                    onOpenPurchases(Institution.CASHEA)
                }
                if (ubiiEnabled) {
                    GroupSeparator()
                    PurchasesLinkRow(Institution.UBII, ubiiItem) {
                        onOpenPurchases(Institution.UBII)
                    }
                }
            }
        }
        if (hiddenUbii) {
            item(key = "ubii-oculta") {
                GroupFooter("Tienes compras de Ubii ocultas. Actívalas en Menú → Ubii.")
            }
        }

        if (visibleOverview.isEmpty) {
            item(key = "vacio") {
                GroupFooter(
                    "Sin deudas registradas. Cuando agregues una tarjeta de crédito o " +
                        "una compra a cuotas, aparecen aquí con su fecha de pago."
                )
            }
            return@IOSScreen
        }

        if (visibleOverview.cards.isNotEmpty()) {
            item(key = "cards-h") { GroupHeader("Tarjetas de crédito") }
            item(key = "cards") {
                GroupedGroup {
                    visibleOverview.cards.forEach { item ->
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

        val installmentRows = visibleOverview.installments.filterNot { it.isBnpl }
        if (installmentRows.isNotEmpty()) {
            item(key = "cuotas-h") { GroupHeader("Cuotas") }
            installmentRows.forEach { item ->
                item(key = "cuotas-" + item.accountId) {
                    GroupedGroup {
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

        val otherDebts = visibleOverview.otherDebts.filterNot { it.isBnpl }
        if (otherDebts.isNotEmpty()) {
            item(key = "otras-h") { GroupHeader("Otras deudas") }
            item(key = "otras") {
                GroupedGroup {
                    otherDebts.forEach { item ->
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

@Composable
private fun PurchasesLinkRow(
    institution: Institution,
    item: CreditItem?,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    GroupRow(
        onClick = onClick,
        leading = {
            Surface(shape = CircleShape, color = accent.copy(alpha = 0.16f), modifier = Modifier.size(38.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = initialsFor(institution.displayName),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                }
            }
        },
        trailing = { DisclosureChevron() },
    ) {
        Text(
            text = institution.displayName,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = when {
                item == null -> "Sin compras registradas"
                item.dueAt != null -> "Debes " +
                    MoneyFormatter.formatMinor(item.debtMinor, item.currency) +
                    " · próxima " + formatDate(item.dueAt)
                else -> "Debes " +
                    MoneyFormatter.formatMinor(item.debtMinor, item.currency)
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
            color = if (item?.isOverdue == true) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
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
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitleOf(item),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                color = if (item.isOverdue) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.isBnpl && item.pendingInstallments > 0) {
                Spacer(Modifier.height(6.dp))
                InstallmentProgress(item)
            }
            if (!item.isBnpl && item.installmentLines.isNotEmpty()) {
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
            if (item.isCard && item.limitMinor == null) {
                TextButton(
                    onClick = { onSetLimit(item) },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                ) { Text("Poner límite para calcular la deuda") }
            }
        }
        Spacer(Modifier.size(8.dp))
        Column(
            modifier = Modifier.widthIn(max = 130.dp),
            horizontalAlignment = Alignment.End,
        ) {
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
            if (primaryIsAvailable) {
                Text(
                    text = "Debes " + MoneyFormatter.formatMinor(item.debtMinor, item.currency),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    color = TubolsilloColors.negative,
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = paid.toString() + " de " + total + " pagadas" +
                    (first?.purchaseAt?.let { " · " + formatDate(it) } ?: "") +
                    " · restante " + MoneyFormatter.formatMinor(remaining, item.currency),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            sorted.forEach { line ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                ) {
                    Text(
                        text = when {
                            line.isPaid -> paidLabel(line)
                            line.isOverdue -> "Vencida hace " + overdueLabel(line.overdueDays!!)
                            else -> "Vence " + formatDate(line.dueAt)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (line.isOverdue) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = MoneyFormatter.formatMinor(line.amountMinor, line.currency),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                            TextButton(
                                onClick = { onPayLine(line, false) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Pagar cuota", maxLines = 1) }
                        } else {
                            TextButton(
                                onClick = { onUnpay(line) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Desmarcar", maxLines = 1) }
                        }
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
