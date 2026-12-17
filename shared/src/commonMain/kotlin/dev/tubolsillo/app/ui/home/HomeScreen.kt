package dev.tubolsillo.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.BudgetMonthData
import dev.tubolsillo.app.domain.model.PlanMonthData
import dev.tubolsillo.app.domain.model.TagBudgetView
import dev.tubolsillo.app.domain.reminders.BudgetAlerts
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.RatesRefresher
import dev.tubolsillo.app.domain.repo.StatsData
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.SyncHealthSources
import dev.tubolsillo.app.ui.budget.BudgetViewModel
import dev.tubolsillo.app.ui.components.AccountTileGrid
import dev.tubolsillo.app.ui.components.AmountField
import dev.tubolsillo.app.ui.components.CaptureSetupBanner
import dev.tubolsillo.app.ui.components.CardAction
import dev.tubolsillo.app.ui.components.CardHeader
import dev.tubolsillo.app.ui.components.EmptyState
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.MetricCard
import dev.tubolsillo.app.ui.components.PeriodSelector
import dev.tubolsillo.app.ui.components.SectionHeader
import dev.tubolsillo.app.ui.components.SegmentedTabs
import dev.tubolsillo.app.ui.components.ThinBar
import dev.tubolsillo.app.ui.components.TubolsilloCard
import dev.tubolsillo.app.ui.components.dayMonthLabel
import dev.tubolsillo.app.ui.components.greetingForNow
import dev.tubolsillo.app.ui.components.monthLabel
import dev.tubolsillo.app.ui.components.parseAccountColor
import dev.tubolsillo.app.ui.dashboard.AddAccountDialog
import dev.tubolsillo.app.ui.dashboard.DashboardViewModel
import dev.tubolsillo.app.ui.settings.autoBackupStatusText
import dev.tubolsillo.app.ui.settings.backupHealthLine
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import dev.tubolsillo.app.ui.theme.TubolsilloShapes
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Inicio del rediseño, con la composición de la referencia: dos pestañas
 * superiores (Cuentas / Presupuestos), saludo, tasas del día, saldo, alta
 * rápida, grilla de cuentas y métricas del período.
 */

/**
 * Resumen de deudas en Inicio: cuánto se debe y cuándo es el próximo pago.
 * El detalle (tarjetas, Cashea, cuotas) vive en su propia pantalla.
 */
@Composable
private fun HomeCreditsCard(
    onOpenCredits: () -> Unit,
    viewModel: dev.tubolsillo.app.ui.credits.CreditsViewModel = koinViewModel(),
) {
    val overview by viewModel.overview.collectAsState()
    if (overview.isEmpty) return
    val next = overview.nextPayment
    TubolsilloCard(onClick = onOpenCredits) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Créditos",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (overview.items.size == 1) "1 deuda"
                    else overview.items.size.toString() + " deudas",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            overview.debtByCurrency.forEach { (currency, debt) ->
                Text(
                    text = dev.tubolsillo.app.core.money.MoneyFormatter.formatMinor(debt, currency),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            next?.dueAt?.let { due ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Próximo pago · " + dev.tubolsillo.app.ui.components.formatDate(due) +
                        (next.dueAmountMinor?.let { " · " + dev.tubolsillo.app.core.money.MoneyFormatter.formatMinor(it, next.currency) } ?: ""),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun HomeScreen(
    onAccountClick: (Long) -> Unit,
    onOpenPurchases: (String) -> Unit = {},
    onNewRecord: (Boolean) -> Unit,
    onOpenPlan: () -> Unit,
    onOpenRates: () -> Unit,
    onManageCategories: () -> Unit,
    onOpenCredits: () -> Unit = {},
    onConfigureBackup: () -> Unit = {},
    onRepeatLastExpense: () -> Unit = {},
    initialTab: Int? = null,
    onInitialTabApplied: () -> Unit = {},
    viewModel: DashboardViewModel = koinViewModel(),
    budgetViewModel: BudgetViewModel = koinViewModel(),
    creditsViewModel: dev.tubolsillo.app.ui.credits.CreditsViewModel = koinViewModel(),
) {
    val dashboard by viewModel.dashboard.collectAsState()
    val dashboardError by viewModel.dashboardError.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val plan by viewModel.planSummary.collectAsState()
    val rates by viewModel.rates.collectAsState()
    val ratesSnapshot by viewModel.ratesSnapshot.collectAsState()
    val month by viewModel.month.collectAsState()
    val budget by budgetViewModel.monthData.collectAsState()
    val budgetMessage by budgetViewModel.message.collectAsState()
    val budgetMutedKeys by budgetViewModel.mutedKeys.collectAsState()
    val pendingInstallments by creditsViewModel.pendingInstallments.collectAsState()
    val creditsOverview by creditsViewModel.overview.collectAsState()
    val lastManualExpense by viewModel.lastManualExpense.collectAsState()
    val settings: dev.tubolsillo.app.domain.repo.SettingsRepository = org.koin.compose.koinInject()
    val accountRepository: AccountRepository = org.koin.compose.koinInject()
    val ratesRefresher: RatesRefresher = org.koin.compose.koinInject()
    val hideBalance by settings.hideBalance.collectAsState()
    val autoBackupEnabled by settings.autoBackupEnabled.collectAsState()
    val autoBackupFrequency by settings.autoBackupFrequency.collectAsState()
    val lastAutoBackupAt by settings.lastAutoBackupAt.collectAsState()
    val syncHealthRepository: SyncHealthRepository = org.koin.compose.koinInject()
    val healthBySource by syncHealthRepository.observe().collectAsState(initial = emptyMap())
    val backupHealth = healthBySource[SyncHealthSources.BACKUP]
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(initialTab ?: 0) }
    // Evento one-shot del aviso de presupuesto: cambia a "Presupuestos" y avisa
    // que ya se aplicó para no repetirlo al recomponer ni al rotar.
    LaunchedEffect(initialTab) {
        if (initialTab != null) {
            tab = initialTab
            onInitialTabApplied()
        }
    }
    LaunchedEffect(budgetMessage) {
        budgetMessage?.let { text ->
            snackbar?.show(text)
            budgetViewModel.clearMessage()
        }
    }
    var showAddAccount by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<TagBudgetView?>(null) }
    // Long-press en una cuenta: acciones rápidas sin entrar al detalle.
    var accountActions by remember { mutableStateOf<dev.tubolsillo.app.domain.model.AccountBalanceView?>(null) }
    var archiving by remember { mutableStateOf<dev.tubolsillo.app.domain.model.AccountBalanceView?>(null) }

    val vesPerDollar = rates["VES"]?.let { if (it > 0) 1.0 / it else 1.0 } ?: 1.0
    val accounts = dashboard?.accountViews ?: emptyList()

    // "Cuánto te queda": saldo líquido menos lo comprometido del mes.
    val safeToSpend = dev.tubolsillo.app.domain.model.SafeToSpendCalculator.compute(
        liquidUsd = dashboard?.totals?.assetsUsd ?: 0.0,
        plan = plan,
        accounts = dashboard?.accounts.orEmpty(),
        vesPerDollar = vesPerDollar,
        nowMs = dev.tubolsillo.app.core.time.nowMillis(),
        installments = pendingInstallments,
        usdPerUnit = rates,
    )

    // El widget lee este número sin abrir la app; se actualiza cuando cambia.
    androidx.compose.runtime.LaunchedEffect(safeToSpend?.freeUsd) {
        scope.launch { settings.setSafeToSpendUsd(safeToSpend?.freeUsd ?: 0.0) }
    }

    // Arrastrar hacia abajo consulta los portales vinculados sin esperar a que
    // pasen los 10 minutos del sync automático, y actualiza las tasas.
    val autoSync: dev.tubolsillo.app.data.source.portal.PortalAutoSync = org.koin.compose.koinInject()
    var refreshing by remember { mutableStateOf(false) }
    var ratesRefreshing by remember { mutableStateOf(false) }

    fun refreshRates() {
        if (ratesRefreshing) return
        ratesRefreshing = true
        scope.launch {
            val result = runCatching { ratesRefresher.refreshDetailed() }.getOrNull()
            ratesRefreshing = false
            snackbar?.show(
                when {
                    result == null ->
                        "No se pudieron actualizar las tasas y no hay una guardada."
                    result.fromCache && result.stale ->
                        "Sin conexión. Se muestran tasas guardadas desactualizadas."
                    result.fromCache ->
                        "Sin conexión. Se muestran las últimas tasas guardadas."
                    else -> "Tasas actualizadas."
                },
            )
        }
    }

    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (refreshing) return@PullToRefreshBox
            refreshing = true
            ratesRefreshing = true
            scope.launch {
                val portalError = runCatching { autoSync.refreshNow() }.exceptionOrNull()
                val result = runCatching { ratesRefresher.refreshDetailed() }.getOrNull()
                refreshing = false
                ratesRefreshing = false
                snackbar?.show(
                    when {
                        portalError != null && result == null ->
                            "No se pudieron actualizar los datos. Revisa tu conexión."
                        portalError != null ->
                            "No se pudieron sincronizar los portales. Las tasas sí se actualizaron."
                        result == null ->
                            "Las tasas no se pudieron actualizar y no hay una guardada."
                        result.fromCache ->
                            "Sin conexión. Las tasas guardadas siguen vigentes."
                        else -> "Datos actualizados."
                    },
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
    // Lista perezosa: cada tarjeta es un ítem, así solo se compone lo visible.
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Text(
                text = "Inicio",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        item(key = "tabs") {
            SegmentedTabs(
                items = listOf("Cuentas", "Presupuestos", "Deudas"),
                selectedIndex = tab,
                onSelect = { tab = it },
            )
        }

        if (tab == 0) {
            item(key = "greeting") { GreetingCard() }
            if (dashboardError) {
                item(key = "load-error") {
                    HomeLoadErrorCard(onRetry = viewModel::retryDashboard)
                }
            } else if (dashboard == null) {
                item(key = "balance") {
                    BalanceCard(
                        assetsUsd = 0.0,
                        vesPerDollar = vesPerDollar,
                        hidden = false,
                        safe = null,
                        onToggleHidden = { scope.launch { settings.setHideBalance(!hideBalance) } },
                        loading = true,
                    )
                }
                item(key = "new-record") {
                    NewRecordCard(
                        onNewRecord = onNewRecord,
                        lastExpense = null,
                        onRepeatLastExpense = onRepeatLastExpense,
                    )
                }
                item(key = "accounts-h") { SectionHeader(title = "Mis cuentas") }
                item(key = "accounts") { AccountsSkeleton() }
                item(key = "rates") {
                    RatesCard(
                        snapshot = ratesSnapshot,
                        vesPerDollar = vesPerDollar,
                        refreshing = ratesRefreshing,
                        onOpenRates = onOpenRates,
                        onRefresh = { refreshRates() },
                    )
                }
                item(key = "metrics") { MetricsGrid(stats = null, loading = true) }
            } else if (accounts.isEmpty()) {
                item(key = "balance") {
                    BalanceCard(
                        assetsUsd = 0.0,
                        vesPerDollar = vesPerDollar,
                        hidden = hideBalance,
                        safe = null,
                        onToggleHidden = { scope.launch { settings.setHideBalance(!hideBalance) } },
                    )
                }
                item(key = "empty-accounts") {
                    EmptyState(
                        title = "Agrega tu primera cuenta",
                        text = "Así empieza a responder cuánto puedes gastar.",
                        actionLabel = "Agregar cuenta",
                        onAction = { showAddAccount = true },
                    )
                }
                item(key = "rates") {
                    RatesCard(
                        snapshot = ratesSnapshot,
                        vesPerDollar = vesPerDollar,
                        refreshing = ratesRefreshing,
                        onOpenRates = onOpenRates,
                        onRefresh = { refreshRates() },
                    )
                }
                item(key = "credits") { HomeCreditsCard(onOpenCredits = onOpenCredits) }
                item(key = "backup-status") {
                    BackupStatusRow(
                        status = autoBackupStatusText(
                            enabled = autoBackupEnabled,
                            lastAutoBackupAt = lastAutoBackupAt,
                            frequency = autoBackupFrequency,
                            nowMs = nowMillis(),
                        ),
                        healthLine = backupHealthLine(backupHealth, nowMillis()),
                        healthError = backupHealth?.lastError != null,
                        onConfigure = onConfigureBackup,
                    )
                }
            } else {
                item(key = "capture-banner") { CaptureSetupBanner() }
                item(key = "balance") {
                    BalanceCard(
                        assetsUsd = dashboard?.totals?.assetsUsd ?: 0.0,
                        vesPerDollar = vesPerDollar,
                        hidden = hideBalance,
                        safe = safeToSpend,
                        onToggleHidden = { scope.launch { settings.setHideBalance(!hideBalance) } },
                    )
                }
                item(key = "new-record") {
                    NewRecordCard(
                        onNewRecord = onNewRecord,
                        lastExpense = lastManualExpense,
                        onRepeatLastExpense = onRepeatLastExpense,
                    )
                }
                item(key = "accounts-h") { SectionHeader(title = "Mis cuentas") }
                item(key = "accounts") {
                    AccountTileGrid(
                        views = accounts,
                        onAccountClick = { view ->
                            if (AccountKind.fromKey(view.kindKey) == AccountKind.BNPL) {
                                onOpenPurchases(view.institutionKey)
                            } else {
                                onAccountClick(view.accountId)
                            }
                        },
                        onAddAccount = { showAddAccount = true },
                        onAccountLongClick = { accountActions = it },
                    )
                }
                val upcoming = upcomingPayments(creditsOverview, nowMillis())
                if (upcoming.isNotEmpty()) {
                    item(key = "upcoming") {
                        UpcomingDueCard(
                            items = upcoming,
                            onOpenCredits = onOpenCredits,
                            onOpenPurchases = onOpenPurchases,
                        )
                    }
                }
                // Las tasas son una utilidad: van después de lo que el usuario
                // mira todos los días (saldo, alta rápida y cuentas).
                item(key = "rates") {
                    RatesCard(
                        snapshot = ratesSnapshot,
                        vesPerDollar = vesPerDollar,
                        refreshing = ratesRefreshing,
                        onOpenRates = onOpenRates,
                        onRefresh = { refreshRates() },
                    )
                }
                item(key = "credits") { HomeCreditsCard(onOpenCredits = onOpenCredits) }
                item(key = "backup-status") {
                    BackupStatusRow(
                        status = autoBackupStatusText(
                            enabled = autoBackupEnabled,
                            lastAutoBackupAt = lastAutoBackupAt,
                            frequency = autoBackupFrequency,
                            nowMs = nowMillis(),
                        ),
                        healthLine = backupHealthLine(backupHealth, nowMillis()),
                        healthError = backupHealth?.lastError != null,
                        onConfigure = onConfigureBackup,
                    )
                }
                item(key = "period") {
                    PeriodSelector(
                        month = month,
                        onPrevious = viewModel::previousMonth,
                        onNext = viewModel::nextMonth,
                    )
                }
                item(key = "metrics") { MetricsGrid(stats = stats, loading = stats == null) }
            }
        } else if (tab == 2) {
            item(key = "credits-tab") {
                CreditsTabContent(
                    onOpenAccount = onAccountClick,
                    onOpenFull = onOpenCredits,
                )
            }
        } else {
            item(key = "period-b") {
                PeriodSelector(
                    month = month,
                    onPrevious = viewModel::previousMonth,
                    onNext = viewModel::nextMonth,
                )
            }
            item(key = "plan") { PlanCard(plan = plan, onOpenPlan = onOpenPlan) }
            item(key = "budget-h") {
                SectionHeader(
                    title = "Límites por categoría",
                    actionText = "Administrar",
                    onAction = onManageCategories,
                )
            }
            item(key = "budget") {
                BudgetCard(
                    budget = budget,
                    month = budget?.month ?: month,
                    mutedKeys = budgetMutedKeys,
                    onEdit = { editingBudget = it },
                    onToggleMute = { row, muted -> budgetViewModel.setMuted(row.tagName, muted) },
                    onCopyPrevious = { budgetViewModel.copyPreviousMonth() },
                )
            }
        }
    }
    }

    editingBudget?.let { row ->
        BudgetEditDialog(
            row = row,
            onDismiss = { editingBudget = null },
            onSave = { tagName, amount, currency ->
                budgetViewModel.setBudget(tagName, amount, currency)
                editingBudget = null
            },
        )
    }

    if (showAddAccount) {
        AddAccountDialog(
            onDismiss = { showAddAccount = false },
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
                showAddAccount = false
            },
        )
    }

    accountActions?.let { acc ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { accountActions = null },
            title = { Text(acc.name) },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                accountActions = null
                                onAccountClick(acc.accountId)
                            }
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Ver movimientos", style = MaterialTheme.typography.bodyLarge)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                accountActions = null
                                archiving = acc
                            }
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Archive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Archivar cuenta",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { accountActions = null }) { Text("Cerrar") }
            },
        )
    }

    archiving?.let { acc ->
        val accountId = acc.accountId
        val accountName = acc.name
        val balanceText = acc.balanceMinor?.let {
            "Saldo actual: " + MoneyFormatter.formatMinor(abs(it), acc.currencyCode) + ". "
        } ?: ""
        dev.tubolsillo.app.ui.components.ConfirmDeleteDialog(
            title = "¿Archivar «" + accountName + "»?",
            message = balanceText + "Deja de mostrarse en Inicio. Sus movimientos se conservan.",
            onConfirm = {
                viewModel.archiveAccount(accountId)
                archiving = null
                snackbar?.show(
                    message = "Cuenta archivada",
                    actionLabel = "Deshacer",
                ) { scope.launch { accountRepository.unarchive(accountId) } }
            },
            onDismiss = { archiving = null },
        )
    }
}

/** Tarjeta de saludo con degradado del acento y fecha a la derecha. */
@Composable
private fun GreetingCard() {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primary = MaterialTheme.colorScheme.primary
    val start = if (dark) MaterialTheme.colorScheme.primaryContainer else primary
    val end = if (dark) {
        lerp(MaterialTheme.colorScheme.primaryContainer, primary, 0.30f)
    } else {
        lerp(primary, Color.White, 0.22f)
    }
    val ink = if (dark) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onPrimary

    Surface(
        shape = TubolsilloShapes.card,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .clip(TubolsilloShapes.card)
                .background(Brush.horizontalGradient(listOf(start, end))),
        ) {
            // Dos círculos apenas visibles: dan profundidad sin textura.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 44.dp, y = (-36).dp)
                    .size(120.dp)
                    .background(ink.copy(alpha = 0.08f), CircleShape),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 70.dp, y = 46.dp)
                    .size(96.dp)
                    .background(ink.copy(alpha = 0.06f), CircleShape),
            )

            Column(modifier = Modifier.padding(16.dp)) {
                // Sin eslogan: el saludo es la línea principal de la tarjeta.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = greetingForNow(),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = dayMonthLabel(nowMillis()),
                        style = MaterialTheme.typography.labelSmall,
                        color = ink.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RatesCard(
    snapshot: dev.tubolsillo.app.domain.repo.RatesSnapshot?,
    vesPerDollar: Double,
    refreshing: Boolean,
    onOpenRates: () -> Unit,
    onRefresh: () -> Unit,
) {
    fun inBs(value: Double): String =
        MoneyFormatter.formatMinor((value * 100).toLong(), "VES")

    // Con snapshot se muestran las referencias REALES del endpoint (BCV y P2P),
    // no la tasa convertida que usa el patrimonio. Sin snapshot, la tasa
    // guardada se rotula sin apellido para no mentir sobre su fuente.
    val dollarLabel = if (snapshot != null) "Dólar BCV" else "Dólar"
    val dollarValue = if (snapshot != null) inBs(snapshot.bcvUsdBs)
    else if (vesPerDollar > 0) inBs(vesPerDollar) else "—"

    val euroLabel = if (snapshot != null) "Euro BCV" else "Euro"
    val euroValue = snapshot?.bcvEurBs?.takeIf { it > 0 }?.let { inBs(it) } ?: "—"

    val usdtLabel = "USDT P2P"
    val usdtValue = snapshot?.p2pUsdtVes?.takeIf { it > 0 }?.let { inBs(it) } ?: "—"

    val now = nowMillis()
    val bcvEffective = snapshot?.bcvEffectiveDate
        ?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
    val bcvStale = snapshot?.let {
        dev.tubolsillo.app.domain.model.RateFreshness.isStale(
            now, it.bcvFetchedAt, dev.tubolsillo.app.domain.model.RateSource.BCV,
            effectiveDate = bcvEffective,
        )
    } ?: false
    val p2pStale = snapshot?.let {
        dev.tubolsillo.app.domain.model.RateFreshness.isStale(
            now, it.p2pFetchedAt, dev.tubolsillo.app.domain.model.RateSource.PARALLEL,
        )
    } ?: false
    val bcvCaption = snapshot?.let {
        dev.tubolsillo.app.ui.components.rateAsOfLabel(it.bcvFetchedAt, bcvStale)
    }
    val p2pCaption = snapshot?.let {
        dev.tubolsillo.app.ui.components.rateAsOfLabel(it.p2pFetchedAt, p2pStale)
    }
    val gapPercent = snapshot
        ?.takeIf { it.bcvUsdBs > 0 && it.p2pUsdtVes > 0 }
        ?.let { (it.p2pUsdtVes / it.bcvUsdBs - 1.0) * 100.0 }

    TubolsilloCard {
        CardHeader(
            title = "Tasas de hoy",
            icon = Icons.Filled.CurrencyExchange,
            action = { CardAction("Calculadora", onOpenRates) },
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RateTile(dollarLabel, dollarValue, bcvCaption, Modifier.weight(1f))
            RateTile(euroLabel, euroValue, bcvCaption, Modifier.weight(1f))
            RateTile(usdtLabel, usdtValue, p2pCaption, Modifier.weight(1f))
        }
        gapPercent?.let { gap ->
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.AssistChip(
                onClick = onOpenRates,
                label = {
                    Text(
                        text = "Brecha " + homePercent(gap),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = TNUM,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                },
            )
        }
        when {
            refreshing -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Actualizando referencias…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            snapshot == null -> {
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = onRefresh,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                ) {
                    Text("Toca para actualizar")
                }
            }
        }
    }
}

@Composable
private fun RateTile(
    label: String,
    value: String,
    caption: String? = null,
    modifier: Modifier = Modifier,
) {
    val parts = rateTileParts(value)
    val footer = listOfNotNull(parts.symbol, caption).joinToString(" · ").ifEmpty { null }
    Surface(
        modifier = modifier,
        shape = TubolsilloShapes.tile,
        color = TubolsilloColors.tileFill,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = parts.number,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = TNUM,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            footer?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "34,2 %" para el chip de brecha; sin signo porque no es una variación. */
private fun homePercent(value: Double): String {
    val scaled = kotlin.math.round(value * 10.0).toLong()
    return (scaled / 10).toString() + "," + kotlin.math.abs(scaled % 10).toString() + " %"
}

internal data class UpcomingPayment(
    val key: String,
    val title: String,
    val dueAt: Long,
    val amountMinor: Long,
    val currency: String,
    val isInstallment: Boolean,
    val institutionKey: String,
)

/** Pagos de deudas que vencen desde hoy hasta [days] días después. */
internal fun upcomingPayments(
    overview: dev.tubolsillo.app.domain.model.CreditsOverview,
    nowMs: Long,
    days: Int = 7,
    zone: kotlinx.datetime.TimeZone = kotlinx.datetime.TimeZone.currentSystemDefault(),
): List<UpcomingPayment> {
    val start = dev.tubolsillo.app.core.time.MonthBuckets.startOfDay(nowMs, zone)
    val end = start + (days + 1) * 86_400_000L
    val payments = mutableListOf<UpcomingPayment>()
    overview.items.forEach { item ->
        if (item.kind == AccountKind.CREDIT_CARD) {
            val due = item.dueAt
            val amount = item.minPaymentMinor ?: item.nextInstallmentMinor ?: 0L
            if (due != null && due >= start && due < end && amount > 0L) {
                payments += UpcomingPayment(
                    key = "card:" + item.accountId,
                    title = item.name,
                    dueAt = due,
                    amountMinor = amount,
                    currency = item.currency,
                    isInstallment = false,
                    institutionKey = item.institutionKey,
                )
            }
        } else if (item.kind == AccountKind.BNPL ||
            item.institutionKey == dev.tubolsillo.app.domain.model.Institution.CASHEA.key ||
            item.institutionKey == dev.tubolsillo.app.domain.model.Institution.UBII.key
        ) {
            item.installmentLines
                .filter { !it.isPaid && it.amountMinor > 0L && it.dueAt >= start && it.dueAt < end }
                .forEach { line ->
                    val name = line.description.ifBlank { item.name }
                    val title = if (line.numberInGroup > 0) {
                        name + " · Cuota " + line.numberInGroup
                    } else {
                        name
                    }
                    payments += UpcomingPayment(
                        key = "inst:" + line.id,
                        title = title,
                        dueAt = line.dueAt,
                        amountMinor = line.amountMinor,
                        currency = line.currency,
                        isInstallment = true,
                        institutionKey = item.institutionKey,
                    )
                }
        }
    }
    return payments.sortedWith(compareBy({ it.dueAt }, { it.title }))
}

/** Total de los vencimientos solo cuando todos comparten moneda. */
internal fun upcomingPaymentsTotalMinor(items: List<UpcomingPayment>): Long? {
    if (items.isEmpty()) return null
    if (items.map { it.currency.uppercase() }.distinct().size != 1) return null
    return items.sumOf { it.amountMinor }
}

@Composable
private fun UpcomingDueCard(
    items: List<UpcomingPayment>,
    onOpenCredits: () -> Unit,
    onOpenPurchases: (String) -> Unit,
) {
    if (items.isEmpty()) return
    TubolsilloCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.CalendarMonth,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Próximos 7 días",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable {
                        if (item.isInstallment) onOpenPurchases(item.institutionKey)
                        else onOpenCredits()
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        text = dayMonthLabel(item.dueAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = MoneyFormatter.formatMinor(item.amountMinor, item.currency),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = TNUM,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
            }
            if (index != items.lastIndex) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                )
            }
        }
        val total = upcomingPaymentsTotalMinor(items)
        if (total != null) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Total",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = MoneyFormatter.formatMinor(total, items.first().currency),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = TNUM,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
            }
        }
    }
}

/** El total en cuentas, con su equivalencia en bolívares. */
@Composable
private fun BalanceCard(
    assetsUsd: Double,
    vesPerDollar: Double,
    hidden: Boolean,
    safe: dev.tubolsillo.app.domain.model.SafeToSpend?,
    onToggleHidden: () -> Unit,
    loading: Boolean = false,
) {
    var showSafeInfo by remember { mutableStateOf(false) }
    TubolsilloCard {
        if (loading) {
            Text(
                text = "Tu saldo en cuentas",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            SkeletonBlock(Modifier.width(170.dp), 34.dp)
            Spacer(Modifier.height(8.dp))
            SkeletonBlock(Modifier.width(120.dp), 12.dp)
            return@TubolsilloCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Tu saldo en cuentas",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onToggleHidden, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (hidden) "Mostrar saldo" else "Ocultar saldo",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (hidden) "••••••" else MoneyFormatter.formatUsd(assetsUsd),
            style = MaterialTheme.typography.displaySmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = TNUM,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "≈ " + MoneyFormatter.formatMinor((assetsUsd * vesPerDollar * 100).toLong(), "VES"),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // El "te queda" vive en la misma tarjeta: dos cifras grandes compitiendo
        // era el principal ruido de Inicio.
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showSafeInfo = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Te queda para gastar",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (safe != null) {
                    Text(
                        text = if (hidden) "••••••" else MoneyFormatter.formatUsd(safe.freeUsd),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = TNUM,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (hidden) "Comprometido este mes"
                        else MoneyFormatter.formatUsd(safe.perDayUsd) + " por día · " +
                            safe.daysLeft + " días",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "Agrega una cuenta o registra tu primer gasto para empezar a ver cuánto te queda.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = "¿Cómo se calcula?",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
    if (showSafeInfo) {
        SafeToSpendDialog(
            safe = safe,
            hidden = hidden,
            onDismiss = { showSafeInfo = false },
        )
    }
}

@Composable
private fun SafeToSpendDialog(
    safe: dev.tubolsillo.app.domain.model.SafeToSpend?,
    hidden: Boolean,
    onDismiss: () -> Unit,
) {
    fun amount(value: Double): String =
        if (hidden) "••••••" else MoneyFormatter.formatUsd(value)

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Cómo se calcula?") },
        text = {
            if (safe == null) {
                Text(
                    text = "Aún no hay datos suficientes",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                Column {
                    Text(
                        text = "Es tu saldo líquido menos lo comprometido del mes, repartido entre los días que quedan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    SafeRow("Saldo líquido", amount(safe.liquidUsd))
                    SafeRow("Gastos del plan del mes", if (hidden) "••••••" else "− " + amount(safe.planPendingUsd))
                    SafeRow("Cuotas pendientes", if (hidden) "••••••" else "− " + amount(safe.installmentDueUsd))
                    SafeRow("Otros compromisos", if (hidden) "••••••" else "− " + amount(safe.cardDueUsd))
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                    )
                    Spacer(Modifier.height(8.dp))
                    SafeRow("Disponible total", amount(safe.freeUsd), bold = true)
                    SafeRow(
                        "Por día (" + safe.daysLeft + (if (safe.daysLeft == 1) " día)" else " días)"),
                        amount(safe.perDayUsd),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        },
    )
}

@Composable
private fun SafeRow(label: String, value: String, bold: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = (if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall)
                .copy(fontFeatureSettings = TNUM),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 140.dp),
        )
    }
}

@Composable
private fun SkeletonBlock(modifier: Modifier = Modifier, height: Dp) {
    Box(
        modifier = modifier
            .height(height)
            .background(
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f),
                RoundedCornerShape(8.dp),
            ),
    )
}

@Composable
private fun AccountsSkeleton() {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) {
            SkeletonBlock(Modifier.weight(1f), 96.dp)
        }
    }
}

@Composable
private fun HomeLoadErrorCard(onRetry: () -> Unit) {
    TubolsilloCard {
        Text(
            text = "No se pudieron cargar tus cuentas",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Revisa que la app pueda leer tus datos e inténtalo de nuevo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
        ) {
            Text("Reintentar")
        }
    }
}

@Composable
private fun BackupStatusRow(
    status: dev.tubolsillo.app.ui.settings.AutoBackupStatus,
    healthLine: String?,
    healthError: Boolean,
    onConfigure: () -> Unit,
) {
    Surface(
        shape = TubolsilloShapes.field,
        color = TubolsilloColors.tileFill,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (!status.enabled) Modifier.clickable(onClick = onConfigure) else Modifier
            ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.warning) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!status.enabled) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onConfigure,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Configurar", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            healthLine?.let { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (healthError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Alta rápida compacta: dos acciones en un solo renglón. Antes era una tarjeta
 * verde grande con dos filas que ocupaba media pantalla y se confundía con un
 * botón de la app; el FAB ya ofrece el resto de las altas.
 */
@Composable
private fun NewRecordCard(
    onNewRecord: (Boolean) -> Unit,
    lastExpense: dev.tubolsillo.app.core.db.entity.TransactionEntity? = null,
    onRepeatLastExpense: () -> Unit = {},
) {
    val primary = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onPrimary
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickAction("Gasto", Icons.Filled.ArrowUpward, ink, Modifier.weight(1f)) { onNewRecord(false) }
            QuickAction("Ingreso", Icons.Filled.ArrowDownward, ink, Modifier.weight(1f)) { onNewRecord(true) }
        }
        if (lastExpense != null) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = TubolsilloShapes.field,
                color = TubolsilloColors.tileFill,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(TubolsilloShapes.field)
                    .clickable(onClick = onRepeatLastExpense),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.ReceiptLong,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Repetir último gasto",
                            style = MaterialTheme.typography.labelSmall,
                            color = primary,
                        )
                        Text(
                            text = lastExpense.description.ifBlank { "Gasto" } + " · " +
                                MoneyFormatter.formatMinor(abs(lastExpense.amountMinor), lastExpense.currency),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    ink: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = TubolsilloShapes.field,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(TubolsilloShapes.field)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
private fun MetricsGrid(stats: StatsData?, loading: Boolean = false) {
    if (loading) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkeletonMetricCard(Modifier.weight(1f))
            SkeletonMetricCard(Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkeletonMetricCard(Modifier.weight(1f))
            SkeletonMetricCard(Modifier.weight(1f))
        }
        return
    }

    val metrics = stats?.metrics
    val previous = stats?.previousMetrics

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetricCard(
            label = "Ingreso",
            value = MoneyFormatter.formatUsd(metrics?.incomeUsd ?: 0.0),
            icon = Icons.Filled.TrendingUp,
            delta = changeLabel(metrics?.incomeUsd, previous?.incomeUsd, higherIsBetter = true).first,
            deltaPositive = changeLabel(metrics?.incomeUsd, previous?.incomeUsd, true).second,
            modifier = Modifier.weight(1f),
        )
        MetricCard(
            label = "Gasto",
            value = MoneyFormatter.formatUsd(metrics?.expenseUsd ?: 0.0),
            icon = Icons.Filled.Payments,
            delta = changeLabel(metrics?.expenseUsd, previous?.expenseUsd, higherIsBetter = false).first,
            deltaPositive = changeLabel(metrics?.expenseUsd, previous?.expenseUsd, false).second,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetricCard(
            label = "Flujo neto",
            value = MoneyFormatter.formatUsd(metrics?.netUsd ?: 0.0),
            icon = Icons.Filled.Savings,
            delta = changeLabel(metrics?.netUsd, previous?.netUsd, higherIsBetter = true).first,
            deltaPositive = changeLabel(metrics?.netUsd, previous?.netUsd, true).second,
            modifier = Modifier.weight(1f),
        )
        MetricCard(
            label = "Movimientos",
            value = (metrics?.txCount ?: 0).toString(),
            icon = Icons.Filled.ReceiptLong,
            delta = if (previous?.txCount == 0) "— vs anterior"
            else signedDelta(metrics?.txCount?.toDouble(), previous?.txCount?.toDouble()) + " vs anterior",
            deltaPositive = null,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SkeletonMetricCard(modifier: Modifier = Modifier) {
    TubolsilloCard(
        modifier = modifier,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(Modifier.weight(1f), 12.dp)
            Spacer(Modifier.width(8.dp))
            SkeletonBlock(Modifier.size(28.dp), 28.dp)
        }
        Spacer(Modifier.height(10.dp))
        SkeletonBlock(Modifier.width(90.dp), 20.dp)
        Spacer(Modifier.height(6.dp))
        SkeletonBlock(Modifier.width(120.dp), 10.dp)
    }
}

@Composable
private fun PlanCard(plan: PlanMonthData?, onOpenPlan: () -> Unit) {
    TubolsilloCard(onClick = onOpenPlan) {
        CardHeader(
            title = "Plan del mes",
            icon = Icons.Filled.EventNote,
            action = { CardAction("Ver", onOpenPlan) },
        )
        Spacer(Modifier.height(12.dp))
        if (plan == null || plan.isEmpty) {
            Text(
                text = "Sin plan cargado",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Carga tus ingresos y pagos con fecha para ver qué te falta.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@TubolsilloCard
        }

        val hasExpenses = plan.expenses.isNotEmpty()
        val pending = if (hasExpenses) plan.pendingExpenseUsd else plan.pendingIncomeUsd
        val lines = if (hasExpenses) plan.expenses else plan.income
        val done = lines.count { it.isPaid }
        val label = if (hasExpenses) "Por pagar" else "Por cobrar"
        val progress = if (lines.isEmpty()) 0f else done.toFloat() / lines.size

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "$done de ${lines.size} listos",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = MoneyFormatter.formatUsd(pending),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = TNUM,
                ),
                color = if (plan.overdueCount > 0) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 140.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        ThinBar(progress = progress, over = hasExpenses && plan.expenseOver)
        if (plan.overdueCount > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${plan.overdueCount} vencido(s) este mes",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun BudgetCard(
    budget: BudgetMonthData?,
    month: String,
    mutedKeys: Set<String>,
    onEdit: (TagBudgetView) -> Unit,
    onToggleMute: (TagBudgetView, Boolean) -> Unit,
    onCopyPrevious: () -> Unit,
) {
    TubolsilloCard {
        if (budget == null || budget.rows.none { it.limitUsd != null || it.spentUsd > 0 }) {
            Text(
                text = "Todavía no hay límites por categoría.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Toca Administrar para crear tus categorías de gasto.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onCopyPrevious) {
                Text("Copiar presupuestos del mes anterior")
            }
            return@TubolsilloCard
        }

        val rows = budget.rows.filter { it.limitUsd != null || it.spentUsd > 0.0 }
        rows.forEachIndexed { index, row ->
            val color = parseAccountColor(row.colorHex) ?: MaterialTheme.colorScheme.primary
            val limit = row.limitUsd
            val progress = if (limit != null && limit > 0) (row.spentUsd / limit).toFloat() else 1f
            val over = limit != null && row.spentUsd > limit
            val muted = BudgetAlerts.muteKey(month, row.tagName) in mutedKeys

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEdit(row) }
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    text = row.tagName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (muted) {
                    Text(
                        text = "Silenciada este mes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = if (limit != null) {
                        MoneyFormatter.formatUsd(row.spentUsd) + " de " + MoneyFormatter.formatUsd(limit)
                    } else {
                        MoneyFormatter.formatUsd(row.spentUsd)
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                    color = if (over) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            CategoryBar(
                progress = progress,
                color = if (over) MaterialTheme.colorScheme.error else color,
            )
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(onClick = { onToggleMute(row, !muted) }) {
                    Text(if (muted) "Reactivar avisos" else "Silenciar por este mes")
                }
            }
            if (index != rows.lastIndex) Spacer(Modifier.height(6.dp))
        }
        TextButton(onClick = onCopyPrevious) {
            Text("Copiar presupuestos del mes anterior")
        }
    }
}

@Composable
private fun BudgetEditDialog(
    row: TagBudgetView,
    onDismiss: () -> Unit,
    onSave: (tagName: String, amount: String, currency: String) -> Unit,
) {
    val initialCurrency = row.limitCurrency ?: "USD"
    var amount by remember(row.tagName, row.limitMinor, initialCurrency) {
        mutableStateOf(
            row.limitMinor?.let {
                MoneyFormatter.formatMinor(it, initialCurrency, withSymbol = false)
            } ?: "",
        )
    }
    var currency by remember(row.tagName) { mutableStateOf(initialCurrency) }
    val valid = dev.tubolsillo.app.core.money.AmountValidation.parsePositive(amount, currency) != null
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Límite de " + row.tagName) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("USD", "VES").forEach { code ->
                        val selected = currency == code
                        Surface(
                            onClick = { currency = code },
                            shape = TubolsilloShapes.chip,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else TubolsilloColors.tileFill,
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
                AmountField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Límite mensual (" + currency + ")",
                    currencyCode = currency,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { onSave(row.tagName, amount, currency) },
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun CategoryBar(progress: Float, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(5.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f), RoundedCornerShape(50)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(5.dp)
                .background(color, RoundedCornerShape(50)),
        )
    }
}

/** "▲ 12 % vs anterior" con el color según si la dirección es buena. */
private fun changeLabel(
    current: Double?,
    previous: Double?,
    higherIsBetter: Boolean,
): Pair<String, Boolean?> {
    if (current == null || previous == null || previous == 0.0) {
        return "— vs período anterior" to null
    }
    val pct = (current - previous) / abs(previous) * 100.0
    val text = (if (pct >= 0) "+" else "−") + abs(pct).roundToInt() + " % vs anterior"
    return text to if (higherIsBetter) pct >= 0 else pct <= 0
}

private fun signedDelta(current: Double?, previous: Double?): String {
    if (current == null || previous == null) return "—"
    val diff = (current - previous).roundToInt()
    return (if (diff >= 0) "+" else "−") + abs(diff)
}

/**
 * Pestaña de deudas dentro de Inicio: el total, el próximo pago y cada tarjeta
 * o cuota con su monto. El detalle completo vive en su pantalla.
 */
@Composable
private fun CreditsTabContent(
    onOpenAccount: (Long) -> Unit,
    onOpenFull: () -> Unit,
    viewModel: dev.tubolsillo.app.ui.credits.CreditsViewModel = koinViewModel(),
) {
    val overview by viewModel.overview.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HomeCreditsCard(onOpenCredits = onOpenFull)
        if (overview.isEmpty) {
            Text(
                text = "Sin deudas registradas. Cuando agregues una tarjeta o una compra a cuotas, " +
                    "aparecen aquí con su fecha de pago.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        overview.items.forEach { item ->
            Surface(
                onClick = { onOpenAccount(item.accountId) },
                shape = TubolsilloShapes.field,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(dev.tubolsillo.app.domain.model.Institution.fromKey(item.institutionKey).displayName)
                                item.dueAt?.let { append(" · vence "); append(dev.tubolsillo.app.ui.components.formatDate(it)) }
                                if (item.pendingInstallments > 0) {
                                    append(" · "); append(item.paidInstallments); append(" de ")
                                    append(item.paidInstallments + item.pendingInstallments); append(" cuotas")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(
                        modifier = Modifier.widthIn(max = 130.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = when {
                                item.availableMinor != null -> "Disponible"
                                item.kind == dev.tubolsillo.app.domain.model.AccountKind.BNPL -> "Debes"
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
                                item.availableMinor != null ->
                                    dev.tubolsillo.app.core.money.MoneyFormatter.formatMinor(
                                        item.availableMinor!!, item.currency
                                    )
                                item.debtUnknown -> "—"
                                else -> dev.tubolsillo.app.core.money.MoneyFormatter.formatMinor(
                                    item.debtMinor, item.currency
                                )
                            },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM,
                            ),
                            color = if (item.availableMinor != null)
                                MaterialTheme.colorScheme.onSurface
                            else dev.tubolsillo.app.ui.theme.TubolsilloColors.negative,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                        if (item.availableMinor != null) {
                            Text(
                                text = "Debes " + dev.tubolsillo.app.core.money.MoneyFormatter.formatMinor(
                                    item.debtMinor, item.currency
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFeatureSettings = dev.tubolsillo.app.ui.theme.TNUM
                                ),
                                color = dev.tubolsillo.app.ui.theme.TubolsilloColors.negative,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
        }
        TextButton(onClick = onOpenFull) { Text("Ver créditos y cuotas") }
    }
}


