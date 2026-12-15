package dev.tubolsillo.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.SouthWest
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Wallet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import dev.tubolsillo.app.ui.components.QuickActionItem
import dev.tubolsillo.app.ui.dashboard.AddAccountDialog
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.tubolsillo.app.ui.account.AccountDetailScreen
import dev.tubolsillo.app.ui.categories.CategoriesScreen
import dev.tubolsillo.app.ui.components.AppBottomBar
import dev.tubolsillo.app.ui.components.BottomBarItem
import dev.tubolsillo.app.ui.components.LocalSnackbarHostState
import dev.tubolsillo.app.ui.csv.CsvImportScreen
import dev.tubolsillo.app.ui.dashboard.DashboardViewModel
import dev.tubolsillo.app.ui.events.EventsScreen
import dev.tubolsillo.app.ui.events.ReplayScreen
import dev.tubolsillo.app.ui.health.ConnectionsHealthScreen
import dev.tubolsillo.app.ui.home.ArchivedAccountsScreen
import dev.tubolsillo.app.ui.home.HomeScreen
import dev.tubolsillo.app.ui.plan.PlanScreen
import dev.tubolsillo.app.ui.portal.PortalScreen
import dev.tubolsillo.app.ui.record.InvoiceScreen
import dev.tubolsillo.app.ui.record.NewRecordScreen
import dev.tubolsillo.app.domain.repo.UpdateState
import dev.tubolsillo.app.ui.review.EntryDraftHolder
import dev.tubolsillo.app.ui.review.ReviewScreen
import dev.tubolsillo.app.ui.classifier.ClassifierScreen
import dev.tubolsillo.app.ui.savings.SavingsScreen
import dev.tubolsillo.app.ui.loans.LoansScreen
import dev.tubolsillo.app.ui.credits.CreditsScreen
import dev.tubolsillo.app.ui.credits.PurchasesScreen
import dev.tubolsillo.app.ui.settings.AiModelScreen
import dev.tubolsillo.app.ui.settings.BinanceSettingsScreen
import dev.tubolsillo.app.ui.settings.RatesScreen
import dev.tubolsillo.app.ui.settings.SettingsScreen
import dev.tubolsillo.app.ui.settings.UpdatePrompt
import dev.tubolsillo.app.ui.settings.UpdateViewModel
import dev.tubolsillo.app.ui.stats.StatsScreen
import dev.tubolsillo.app.ui.transactions.TransactionsScreen
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Rutas de la app.
 *
 * Los cuatro destinos NO son rutas de navegación: son páginas de un
 * [HorizontalPager] que vive en [Routes.TABS]. Sus constantes quedan como
 * identidad de cada destino. Lo que se empuja encima —detalle de cuenta, plan,
 * tasas, nuevo registro— sí son rutas.
 */
object Routes {
    /** Anfitrión de las pestañas: la única ruta del pager. */
    const val TABS = "tabs"

    // Identidad de los destinos del pager, no destinos de navegación.
    const val HOME = "home"
    const val RECORDS = "records"
    const val STATS = "stats"
    const val MENU = "menu"

    // Pantallas empujadas sobre el pager.
    const val ACCOUNT = "account/{accountId}"
    const val RATES = "rates"
    const val BINANCE = "binance"
    const val EVENTS = "events"
    const val REPLAY = "replay"
    const val CATEGORIES = "categories"
    const val PORTAL = "portal"
    const val AI_MODEL = "ai_model"
    const val CREDITS = "credits"
    const val CASHEA = "cashea_purchases"
    const val UBII = "ubii_purchases"
    const val CLASSIFIER = "classifier"
    const val SAVINGS = "savings"
    const val LOANS = "loans"
    const val PLAN = "plan"
    const val RECORD = "record/{income}?scan={scan}&repeat={repeat}"
    const val REVIEW = "review"
    const val INVOICE = "invoice"
    const val SCREENSHOT_IMPORT = "screenshot_import"
    const val SUBSCRIPTIONS = "subscriptions"
    const val CSV_IMPORT = "csv_import"
    const val HEALTH = "health"
    const val ARCHIVED_ACCOUNTS = "archived_accounts"

    fun account(accountId: Long) = "account/$accountId"

    /**
     * Alta manual: [income] preselecciona Ingreso en vez de Gasto y [scan]
     * abre el escáner de factura apenas entra (lo usa el menú del "+").
     */
    fun record(income: Boolean, scan: Boolean = false, repeat: Boolean = false) =
        "record/" + (if (income) 1 else 0) + "?scan=" + (if (scan) 1 else 0) +
            "&repeat=" + (if (repeat) 1 else 0)
}

/** Empuje al estilo iOS: 260ms ágil a 120Hz, la anterior se corre un tercio sin recrear objetos. */
private const val PUSH_MS = 260

private val PushEnterTransition: EnterTransition = slideInHorizontally(
    initialOffsetX = { it },
    animationSpec = tween(PUSH_MS, easing = FastOutSlowInEasing),
)

private val PushExitTransition: ExitTransition = slideOutHorizontally(
    targetOffsetX = { -it / 3 },
    animationSpec = tween(PUSH_MS, easing = FastOutSlowInEasing),
)

private val PopEnterTransition: EnterTransition = slideInHorizontally(
    initialOffsetX = { -it / 3 },
    animationSpec = tween(PUSH_MS, easing = FastOutSlowInEasing),
)

private val PopExitTransition: ExitTransition = slideOutHorizontally(
    targetOffsetX = { it },
    animationSpec = tween(PUSH_MS, easing = FastOutSlowInEasing),
)

/**
 * Los cuatro destinos en su orden visual. El FAB del centro no es un destino:
 * se dibuja superpuesto en la barra.
 */
private val TabDestinations = listOf(
    TopLevelDestination(Routes.HOME, "Inicio", Icons.Filled.Home),
    TopLevelDestination(Routes.RECORDS, "Registros", Icons.Filled.ReceiptLong),
    TopLevelDestination(Routes.STATS, "Estadísticas", Icons.Filled.BarChart),
    TopLevelDestination(Routes.MENU, "Menú", Icons.Filled.Menu),
)

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

@Composable
fun TubolsilloNavHost(
    startNewRecord: Boolean = false,
    openBudgets: Boolean = false,
    onBudgetsOpened: () -> Unit = {},
    openRates: Boolean = false,
    onRatesOpened: () -> Unit = {},
    openHome: Boolean = false,
    onHomeOpened: () -> Unit = {},
    onNewRecordOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    var showQuickActions by remember { mutableStateOf(false) }
    var addAccountKind by remember { mutableStateOf<AccountKind?>(null) }
    val dashboardViewModel: DashboardViewModel = koinViewModel()

    // Aviso de actualización al abrir: se consulta GitHub una vez y, si hay
    // versión nueva, se pregunta con su changelog. "Ahora no" calla esta
    // sesión; "No avisar de esta versión" se guarda.
    val updateViewModel: UpdateViewModel = koinViewModel()
    val updateState by updateViewModel.state.collectAsState()
    val appSettings: dev.tubolsillo.app.domain.repo.SettingsRepository = koinInject()
    val skippedUpdate by appSettings.skippedUpdateVersion.collectAsState()
    var updateDismissed by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { updateViewModel.check() }

    // Alta rápida desde el widget: abre el formulario de gasto directamente.
    androidx.compose.runtime.LaunchedEffect(startNewRecord) {
        if (startNewRecord) {
            navController.navigate(Routes.record(false)) { launchSingleTop = true }
            onNewRecordOpened()
        }
    }

    // Widget de tasas: abre Tasas una sola vez y consume el evento.
    androidx.compose.runtime.LaunchedEffect(openRates) {
        if (openRates) {
            navController.navigate(Routes.RATES) { launchSingleTop = true }
            onRatesOpened()
        }
    }

    // El estado del pager se iza aquí para que la barra y el contenido miren lo
    // mismo: la barra lo lee para resaltar y él lo mueve al tocar un destino.
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { TabDestinations.size },
    )

    // Petición one-shot de sub-pestaña de Inicio: 0 = disponible, 1 = presupuesto.
    var initialTabRequest by remember { mutableStateOf<Int?>(null) }
    // Desde Inicio: llevar el pager a Menú y desplazar hasta Respaldo.
    var focusBackupRequest by remember { mutableStateOf(false) }

    // El widget de disponible vuelve al pager y a la pestaña de disponible.
    androidx.compose.runtime.LaunchedEffect(openHome) {
        if (openHome) {
            navController.popBackStack(Routes.TABS, inclusive = false)
            pagerState.scrollToPage(0)
            initialTabRequest = 0
            onHomeOpened()
        }
    }

    // Un aviso de presupuesto: vuelve al pager, entra a Inicio y pide su
    // pestaña "Presupuestos". Se consume una sola vez para no reaparecer al
    // recomponer ni al rotar.
    androidx.compose.runtime.LaunchedEffect(openBudgets) {
        if (openBudgets) {
            navController.popBackStack(Routes.TABS, inclusive = false)
            pagerState.scrollToPage(0)
            initialTabRequest = 1
            onBudgetsOpened()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val onTabs = backStackEntry?.destination?.route == Routes.TABS

    /**
     * Cambiar de destino. Si hay una pantalla empujada encima, primero se vuelve
     * al pager. Al tocar la barra se salta directo a la página destino; el gesto
     * de swipe horizontal con el dedo sigue animando.
     */
    fun selectTab(index: Int) {
        scope.launch {
            navController.popBackStack(Routes.TABS, inclusive = false)
            if (pagerState.currentPage != index) {
                pagerState.scrollToPage(index)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            // El Scaffold posiciona la snackbar encima de la barra inferior,
            // sin padding fijo ni depender de si la ruta la muestra.
            val hostState = LocalSnackbarHostState.current
            if (hostState != null) SnackbarHost(hostState)
        },
        bottomBar = {
            // Solo los destinos raíz muestran barra y FAB; lo empujado conserva
            // "Volver" (DESIGN.md §7).
            if (onTabs) {
                AppBottomBar(
                    items = TabDestinations.map { BottomBarItem(it.label, it.icon) },
                    selectedIndex = pagerState.currentPage,
                    onSelect = ::selectTab,
                    onAdd = { showQuickActions = !showQuickActions },
                    quickActionsOpen = showQuickActions,
                    quickActions = listOf(
                        QuickActionItem("Gasto", Icons.Filled.SouthWest) {
                            showQuickActions = false
                            navController.navigate(Routes.record(false))
                        },
                        QuickActionItem("Ingreso", Icons.Filled.NorthEast) {
                            showQuickActions = false
                            navController.navigate(Routes.record(true))
                        },
                        // La factura tiene su propia vista: foto, lectura y confirmar.
                        QuickActionItem("Factura", Icons.Filled.CameraAlt) {
                            showQuickActions = false
                            navController.navigate(Routes.INVOICE)
                        },
                        // Capturas de Cashea/Ubii con OCR: arman la deuda y sus cuotas.
                        QuickActionItem("Captura", Icons.Filled.Screenshot) {
                            showQuickActions = false
                            navController.navigate(Routes.SCREENSHOT_IMPORT)
                        },
                        QuickActionItem("Cuenta", Icons.Filled.Wallet) {
                            showQuickActions = false
                            addAccountKind = AccountKind.CHECKING
                        },
                        QuickActionItem("Tarjeta", Icons.Filled.CreditCard) {
                            showQuickActions = false
                            addAccountKind = AccountKind.CREDIT_CARD
                        },
                        QuickActionItem("Ahorro", Icons.Filled.Savings) {
                            showQuickActions = false
                            navController.navigate(Routes.SAVINGS)
                        },
                        QuickActionItem("Suscripciones", Icons.Filled.Subscriptions) {
                            showQuickActions = false
                            navController.navigate(Routes.SUBSCRIPTIONS)
                        },
                    ),
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.TABS,
            modifier = Modifier.padding(innerPadding),
            // El pager ya anima el cambio de destino, así que las transiciones
            // del NavHost son solo para lo que se empuja encima.
            enterTransition = { PushEnterTransition },
            exitTransition = { PushExitTransition },
            popEnterTransition = { PopEnterTransition },
            popExitTransition = { PopExitTransition },
        ) {
            composable(Routes.TABS) {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .background(androidx.compose.material3.MaterialTheme.colorScheme.background),
                ) {
                    TabPager(
                        pagerState = pagerState,
                        navController = navController,
                        initialTabRequest = initialTabRequest,
                        onInitialTabApplied = { initialTabRequest = null },
                        onOpenBackupSettings = {
                            focusBackupRequest = true
                            selectTab(3)
                        },
                        focusBackupRequest = focusBackupRequest,
                        onBackupFocused = { focusBackupRequest = false },
                    )
                    dev.tubolsillo.app.ui.assistant.AssistantOverlay()
                }
            }
            composable(Routes.CATEGORIES) {
                CategoriesScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.REVIEW) {
                val draftHolder: EntryDraftHolder = koinInject()
                ReviewScreen(
                    onBack = { navController.popBackStack() },
                    onUseReading = { draft ->
                        draftHolder.put(draft)
                        navController.navigate(Routes.record(draft.income))
                    },
                )
            }
            composable(Routes.SUBSCRIPTIONS) {
                dev.tubolsillo.app.ui.subscriptions.SubscriptionsScreen(
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.CSV_IMPORT) {
                CsvImportScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.INVOICE) {
                val draftHolder: EntryDraftHolder = koinInject()
                InvoiceScreen(
                    onBack = { navController.popBackStack() },
                    onUse = { draft ->
                        draftHolder.put(draft)
                        navController.navigate(Routes.record(false))
                    },
                    onManual = { navController.navigate(Routes.record(false)) },
                )
            }
            composable(Routes.SCREENSHOT_IMPORT) {
                dev.tubolsillo.app.ui.capture.ScreenshotImportScreen(
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.PLAN) {
                PlanScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.RECORD,
                arguments = listOf(
                    navArgument("income") { type = NavType.IntType },
                    navArgument("scan") { type = NavType.IntType; defaultValue = 0 },
                    navArgument("repeat") { type = NavType.IntType; defaultValue = 0 },
                ),
            ) { entry ->
                NewRecordScreen(
                    initialIncome = (entry.arguments?.getInt("income") ?: 0) == 1,
                    initialScan = (entry.arguments?.getInt("scan") ?: 0) == 1,
                    repeatLast = (entry.arguments?.getInt("repeat") ?: 0) == 1,
                    onDone = { navController.popBackStack() },
                )
            }
            composable(Routes.RATES) {
                RatesScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.BINANCE) {
                BinanceSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.EVENTS) {
                EventsScreen(
                    onBack = { navController.popBackStack() },
                    onReplayClick = { navController.navigate(Routes.REPLAY) },
                )
            }
            composable(Routes.HEALTH) {
                ConnectionsHealthScreen(
                    onBack = { navController.popBackStack() },
                    onEventsClick = { navController.navigate(Routes.EVENTS) },
                )
            }
            composable(Routes.REPLAY) {
                ReplayScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.PORTAL) {
                PortalScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.AI_MODEL) {
                AiModelScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SAVINGS) {
                SavingsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.LOANS) {
                LoansScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.ARCHIVED_ACCOUNTS) {
                ArchivedAccountsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.CLASSIFIER) {
                ClassifierScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.CREDITS) {
                CreditsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAccount = { id -> navController.navigate(Routes.account(id)) },
                    onOpenPurchases = { institution ->
                        val route = when (institution) {
                            Institution.UBII -> Routes.UBII
                            else -> Routes.CASHEA
                        }
                        navController.navigate(route)
                    },
                )
            }
            composable(Routes.CASHEA) {
                PurchasesScreen(
                    institution = Institution.CASHEA,
                    onBack = { navController.popBackStack() },
                    onOpenAccount = { id -> navController.navigate(Routes.account(id)) },
                    onImportScreenshot = {
                        navController.navigate(Routes.SCREENSHOT_IMPORT)
                    },
                )
            }
            composable(Routes.UBII) {
                PurchasesScreen(
                    institution = Institution.UBII,
                    onBack = { navController.popBackStack() },
                    onOpenAccount = { id -> navController.navigate(Routes.account(id)) },
                    onImportScreenshot = {
                        navController.navigate(Routes.SCREENSHOT_IMPORT)
                    },
                )
            }
            composable(
                route = Routes.ACCOUNT,
                arguments = listOf(navArgument("accountId") { type = NavType.LongType }),
            ) { entry ->
                val accountId = entry.arguments?.getLong("accountId") ?: 0L
                AccountDetailScreen(
                    accountId = accountId,
                    onBack = { navController.popBackStack() },
                )
            }
        }

        // Scrim del speed dial: oscurece el contenido y cierra al tocar fuera.
        // La barra y sus acciones se dibujan por encima, así que siguen activas.
        if (showQuickActions) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // Sin velo: el panel del dial ya es opaco y el oscurecido
                    // a pantalla completa se veía como una barra negra sobre
                    // el contenido, sobre todo encima del teclado del alta.
                    .background(Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showQuickActions = false },
            )
        }

        addAccountKind?.let { kind ->
            AddAccountDialog(
                initialKind = kind,
                onDismiss = { addAccountKind = null },
                onSave = { institution, name, accountKind, currency, initialMinor, limitMinor, colorHex ->
                    dashboardViewModel.addAccount(
                        institution = institution,
                        name = name,
                        kind = accountKind,
                        currencyCode = currency,
                        initialBalanceMinor = initialMinor,
                        creditLimitMinor = limitMinor,
                        colorHex = colorHex,
                    )
                    addAccountKind = null
                },
            )
        }

        (updateState as? UpdateState.Available)?.let { available ->
            val pending = !updateDismissed && available.info.versionName != skippedUpdate
            if (pending) {
                UpdatePrompt(
                    info = available.info,
                    onUpdate = { updateViewModel.download(available.info) },
                    onLater = { updateDismissed = true },
                    onSkipVersion = {
                        updateDismissed = true
                        scope.launch {
                            appSettings.setSkippedUpdateVersion(available.info.versionName)
                        }
                    },
                )
            }
        }
    }
}

/**
 * Los cuatro destinos en un pager: se mantienen pre-compuestos para que
 * deslizar o tocar sea instantáneo.
 */
@Composable
private fun TabPager(
    pagerState: PagerState,
    navController: NavHostController,
    initialTabRequest: Int?,
    onInitialTabApplied: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    focusBackupRequest: Boolean,
    onBackupFocused: () -> Unit,
) {
    // Un solo DashboardViewModel para Inicio y Estadísticas: comparten período y
    // datos, así no hay dos consultas ni dos cálculos para lo mismo.
    val dashboardViewModel: DashboardViewModel = koinViewModel()

    HorizontalPager(
        state = pagerState,
        // Solo la página visible y una vecina: precomponer las cuatro duplica el
        // trabajo de arranque y de scroll sin que se note.
        beyondViewportPageCount = 1,
        key = { TabDestinations[it].route },
    ) { page ->
        when (TabDestinations[page].route) {
            Routes.HOME -> HomeScreen(
                onAccountClick = { id -> navController.navigate(Routes.account(id)) },
                onOpenPurchases = { key ->
                    val route = if (Institution.fromKey(key) == Institution.UBII) {
                        Routes.UBII
                    } else {
                        Routes.CASHEA
                    }
                    navController.navigate(route)
                },
                onNewRecord = { income -> navController.navigate(Routes.record(income)) },
                onRepeatLastExpense = { navController.navigate(Routes.record(false, repeat = true)) },
                onOpenPlan = { navController.navigate(Routes.PLAN) },
                onOpenRates = { navController.navigate(Routes.RATES) },
                onOpenCredits = { navController.navigate(Routes.CREDITS) },
                onConfigureBackup = onOpenBackupSettings,
                onManageCategories = { navController.navigate(Routes.CATEGORIES) },
                initialTab = initialTabRequest,
                onInitialTabApplied = onInitialTabApplied,
                viewModel = dashboardViewModel,
            )

            Routes.RECORDS -> TransactionsScreen(
                onAdd = { navController.navigate(Routes.record(false)) },
            )

            Routes.STATS -> StatsScreen(viewModel = dashboardViewModel)

            Routes.MENU -> SettingsScreen(
                onAiModelClick = { navController.navigate(Routes.AI_MODEL) },
                onCreditsClick = { navController.navigate(Routes.CREDITS) },
                onClassifierClick = { navController.navigate(Routes.CLASSIFIER) },
                onSavingsClick = { navController.navigate(Routes.SAVINGS) },
                onLoansClick = { navController.navigate(Routes.LOANS) },
                onSubscriptionsClick = { navController.navigate(Routes.SUBSCRIPTIONS) },
                onRatesClick = { navController.navigate(Routes.RATES) },
                onBinanceClick = { navController.navigate(Routes.BINANCE) },
                onEventsClick = { navController.navigate(Routes.EVENTS) },
                onSyncHealthClick = { navController.navigate(Routes.HEALTH) },
                onPortalClick = { navController.navigate(Routes.PORTAL) },
                onReviewClick = { navController.navigate(Routes.REVIEW) },
                onCsvImportClick = { navController.navigate(Routes.CSV_IMPORT) },
                onScreenshotImportClick = { navController.navigate(Routes.SCREENSHOT_IMPORT) },
                onArchivedAccountsClick = { navController.navigate(Routes.ARCHIVED_ACCOUNTS) },
                focusBackup = focusBackupRequest,
                onBackupFocused = onBackupFocused,
            )
        }
    }
}
