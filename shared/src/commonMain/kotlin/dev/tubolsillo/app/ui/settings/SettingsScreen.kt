package dev.tubolsillo.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.crypto.SecretStore
import dev.tubolsillo.app.core.platform.BackgroundScheduler
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.core.platform.canEnableAppLock
import dev.tubolsillo.app.core.platform.rememberAppLockAvailability
import dev.tubolsillo.app.core.platform.rememberFolderPicker
import dev.tubolsillo.app.core.platform.rememberJsonExportPicker
import dev.tubolsillo.app.core.platform.rememberJsonImportPicker
import dev.tubolsillo.app.core.platform.rememberPermissionActions
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.SyncHealthSources
import dev.tubolsillo.app.domain.repo.UpdateState
import dev.tubolsillo.app.ui.components.ConfirmDeleteDialog
import dev.tubolsillo.app.ui.components.DisclosureChevron
import dev.tubolsillo.app.ui.components.GroupFooter
import dev.tubolsillo.app.ui.components.GroupHeader
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.components.formatTime
import dev.tubolsillo.app.ui.theme.AppAccent
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import dev.tubolsillo.app.ui.widget.WidgetUi
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Ajustes con la estructura de iOS Settings: grupos con encabezado en
 * versalitas, iconos en cuadro de color, chevrons y el estado a la derecha.
 */
@Composable
fun SettingsScreen(
    onRatesClick: () -> Unit,
    onBinanceClick: () -> Unit,
    onEventsClick: () -> Unit,
    onSyncHealthClick: () -> Unit = {},
    onPortalClick: () -> Unit = {},
    onReviewClick: () -> Unit = {},
    onCsvImportClick: () -> Unit = {},
    onScreenshotImportClick: () -> Unit = {},
    onAiModelClick: () -> Unit = {},
    onCreditsClick: () -> Unit = {},
    onClassifierClick: () -> Unit = {},
    onSavingsClick: () -> Unit = {},
    onLoansClick: () -> Unit = {},
    onSubscriptionsClick: () -> Unit = {},
    onArchivedAccountsClick: () -> Unit = {},
    focusBackup: Boolean = false,
    onBackupFocused: () -> Unit = {},
    exportViewModel: ExportViewModel = koinViewModel(),
    updateViewModel: UpdateViewModel = koinViewModel(),
) {
    val permissions = rememberPermissionActions()
    val exportStatus by exportViewModel.status.collectAsState()
    // Dos pickers porque el nombre del archivo cambia si va cifrado.
    val exportPlain = rememberJsonExportPicker("tubolsillo-backup.json") {
        exportViewModel.onExportPickerResult(it)
    }
    val exportEncrypted = rememberJsonExportPicker("tubolsillo-backup.tub") {
        exportViewModel.onExportPickerResult(it)
    }
    var showExportPassword by remember { mutableStateOf(false) }
    // Archivo elegido, a la espera de confirmar que se reemplazan los datos.
    var pendingImport by remember { mutableStateOf<Pair<String, String?>?>(null) }
    // Contenido cifrado pendiente de contraseña para restaurar.
    var lockedImport by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val importPicker = rememberJsonImportPicker { content, name ->
        if (content != null) pendingImport = content to name
    }
    val settings: SettingsRepository = koinInject()
    val syncHealth: SyncHealthRepository = koinInject()
    val healthBySource by syncHealth.observe().collectAsState(initial = emptyMap())
    val hasSyncFailures = healthBySource.values.any { it.consecutiveFailures > 0 }
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val secretStore: SecretStore = koinInject()
    val backgroundScheduler: BackgroundScheduler = koinInject()
    val autoBackupEnabled by settings.autoBackupEnabled.collectAsState()
    val autoBackupFrequency by settings.autoBackupFrequency.collectAsState()
    val lastAutoBackupAt by settings.lastAutoBackupAt.collectAsState()
    val autoBackupTreeUri by settings.autoBackupTreeUri.collectAsState()
    val backupHealth = healthBySource[SyncHealthSources.BACKUP]
    val backupStatus = autoBackupStatusText(
        enabled = autoBackupEnabled,
        lastAutoBackupAt = lastAutoBackupAt,
        frequency = autoBackupFrequency,
        nowMs = dev.tubolsillo.app.core.time.nowMillis(),
    )
    val backupHealthText = backupHealthLine(backupHealth, dev.tubolsillo.app.core.time.nowMillis())
    val autoBackupRunning by exportViewModel.autoBackupRunning.collectAsState()
    val listState = rememberLazyListState()
    LaunchedEffect(focusBackup) {
        if (focusBackup) {
            // __status_spacer y __large_title van antes de los grupos; respaldo-h
            // es el décimo ítem fijo y se corre uno si hay estado de exportación.
            listState.scrollToItem(if (exportStatus != null) 11 else 10)
            onBackupFocused()
        }
    }
    var showAutoBackupPassword by remember { mutableStateOf(false) }
    var autoBackupFolderIntent by remember { mutableStateOf(AutoBackupFolderIntent.Enable) }
    val folderPicker = rememberFolderPicker { uri ->
        if (uri == null) {
            autoBackupFolderIntent = AutoBackupFolderIntent.Enable
        } else {
            scope.launch { settings.setAutoBackupTreeUri(uri) }
            if (autoBackupFolderIntent == AutoBackupFolderIntent.Enable ||
                secretStore.autoBackupPassword().isNullOrBlank()
            ) {
                showAutoBackupPassword = true
            } else {
                snackbar?.show("Carpeta de respaldo actualizada")
            }
        }
    }
    LaunchedEffect(exportViewModel) {
        exportViewModel.autoBackupOutcome.collect { outcome ->
            if (outcome.needsFolderPermission) {
                snackbar?.show(outcome.message, actionLabel = "Elegir") {
                    autoBackupFolderIntent = AutoBackupFolderIntent.Rechoose
                    folderPicker()
                }
            } else {
                snackbar?.show(outcome.message)
            }
        }
    }
    val setAutoBackupFrequency: (String) -> Unit = { frequency ->
        scope.launch {
            settings.setAutoBackupFrequency(frequency)
            backgroundScheduler.scheduleAutoBackup(frequency)
        }
    }
    val darkMode by settings.darkMode.collectAsState(initial = "SYSTEM")
    val accentKey by settings.accentColor.collectAsState(initial = AppAccent.DEFAULT_KEY)
    val autoSyncPortals by settings.autoSyncPortals.collectAsState()
    val budgetAlerts by settings.budgetAlertsEnabled.collectAsState()
    val ubiiEnabled by settings.ubiiEnabled.collectAsState()
    val appLock by settings.appLockEnabled.collectAsState()
    val widgetsShowAmounts by settings.widgetsShowAmounts.collectAsState()
    val showWidgetAmounts = WidgetUi.showAmounts(widgetsShowAmounts, appLock)
    val widgetUpdater: WidgetUpdater = koinInject()
    val appLockAvailability = rememberAppLockAvailability()
    val onAppLockChange: (Boolean) -> Unit = { checked ->
        if (checked && !canEnableAppLock(appLockAvailability)) {
            snackbar?.show("Configura huella o PIN del teléfono para usar el bloqueo")
        } else {
            scope.launch {
                settings.setAppLock(checked)
                widgetUpdater.refresh()
            }
        }
    }
    val currentAccent = AppAccent.fromKey(accentKey)
    val themeAction: (String) -> Unit = { mode ->
        scope.launch {
            settings.setDarkMode(mode)
            widgetUpdater.refresh()
        }
    }
    val accentAction: (AppAccent) -> Unit = { accent ->
        scope.launch {
            settings.setAccentColor(accent.key)
            widgetUpdater.refresh()
        }
    }

    IOSScreen(title = "Menú", listState = listState) {
        item(key = "dinero-h") { GroupHeader("Tu dinero") }
        item(key = "dinero") {
            GroupedGroup {
                LinkRow(Icons.Filled.CreditCard, Color(0xFFB3413B), "Deudas",
                    "Tarjetas, Cashea y cuotas con su fecha de pago", onCreditsClick)
                Separator()
                LinkRow(Icons.Filled.Savings, Color(0xFF1F7A3D), "Ahorro",
                    "Metas con monto y cuánto apartar por mes", onSavingsClick)
                Separator()
                LinkRow(Icons.Filled.Handshake, Color(0xFF0E7A54), "Préstamos",
                    "Lo que te deben y lo que debes, con su saldo", onLoansClick)
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { scope.launch { settings.setUbiiEnabled(!ubiiEnabled) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Ubii",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Muestra las compras a cuotas de Ubii en Deudas",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = ubiiEnabled,
                        onCheckedChange = { checked -> scope.launch { settings.setUbiiEnabled(checked) } },
                    )
                }
                Separator()
                LinkRow(Icons.Filled.Subscriptions, Color(0xFF2E6E9E), "Suscripciones",
                    "Lo que pagas cada mes, cuánto y qué día", onSubscriptionsClick)
                Separator()
                LinkRow(Icons.Filled.AutoAwesome, Color(0xFF7A3FA0), "Clasificar movimientos",
                    "Sugiere categoría para los movimientos sin ella", onClassifierClick)
                Separator()
                LinkRow(Icons.Filled.Archive, Color(0xFF6E6E73), "Cuentas archivadas",
                    "Cuentas que ya no se muestran en Inicio", onArchivedAccountsClick)
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { scope.launch { settings.setBudgetAlertsEnabled(!budgetAlerts) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Avisos de presupuesto",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Te aviso cuando una categoría se acerca o supera su límite",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = budgetAlerts,
                        onCheckedChange = { checked -> scope.launch { settings.setBudgetAlertsEnabled(checked) } },
                    )
                }
            }
        }



        exportStatus?.let { status ->
            item(key = "export-status") {
                GroupFooter(status)
            }
        }

        item(key = "captura-h") { GroupHeader("Captura") }
        item(key = "captura") {
            GroupedGroup {
                PermissionRow(
                    title = "Notificaciones",
                    subtitle = "Permite que la app te avise de capturas y recordatorios",
                    done = permissions.state.postNotifications,
                    onClick = permissions.requestPostNotifications,
                )
                Separator()
                PermissionRow(
                    title = "Acceso a notificaciones",
                    subtitle = "Con este permiso, TuBolsillo lee las notificaciones de tus bancos",
                    done = permissions.state.notificationListener,
                    onClick = permissions.openNotificationAccessSettings,
                )
                Separator()
                PermissionRow(
                    title = "Optimización de batería",
                    subtitle = "Para que la captura siga en segundo plano, permite que TuBolsillo no se optimice",
                    done = permissions.state.batteryUnrestricted,
                    onClick = permissions.requestBatteryUnrestricted,
                )
                Separator()
                LinkRow(
                    Icons.Filled.RateReview,
                    Color(0xFF7A3FA0),
                    "Revisión de capturas",
                    "Lo que el lector no pudo leer",
                    onReviewClick,
                )
                Separator()
                LinkRow(
                    Icons.Filled.DocumentScanner,
                    Color(0xFF2FA36B),
                    "Analizar captura",
                    "Crea compras de Cashea o Ubii desde una imagen",
                    onScreenshotImportClick,
                )
            }
        }

        item(key = "datos-h") { GroupHeader("Conexiones") }
        item(key = "datos") {
            GroupedGroup {
                LinkRow(
                    Icons.Filled.SyncProblem,
                    Color(0xFFC0392B),
                    "Estado de conexiones",
                    if (hasSyncFailures) "Hay sincronizaciones con fallas"
                    else "Última sincronización de cada fuente",
                    onSyncHealthClick,
                    showAlert = hasSyncFailures,
                )
                Separator()
                LinkRow(Icons.Filled.CurrencyExchange, Color(0xFF2A7C13), "Tasa de cambio",
                    "Bolívares por dólar para el total en USD", onRatesClick)
                Separator()
                LinkRow(Icons.Filled.Link, Color(0xFF1E6FA3), "Portales de banco",
                    "Leer movimientos con la sesión vinculada", onPortalClick)
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { scope.launch { settings.setAutoSyncPortals(!autoSyncPortals) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Consultar bancos al abrir",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Saldos y movimientos de los portales con clave guardada",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = autoSyncPortals,
                        onCheckedChange = { checked -> scope.launch { settings.setAutoSyncPortals(checked) } },
                    )
                }
                Separator()
                LinkRow(Icons.Filled.NotificationsActive, Color(0xFF7A3FA0), "Registro de capturas",
                    "Registro de capturas y notificaciones, con reproceso", onEventsClick)
                Separator()
                LinkRow(Icons.Filled.CurrencyExchange, Color(0xFFB08A3E), "Binance",
                    "Saldos, depósitos, retiros, P2P y Binance Pay", onBinanceClick)
            }
        }

        item(key = "privacidad-h") { GroupHeader("Privacidad") }
        item(key = "privacidad") {
            GroupedGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAppLockChange(!appLock) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Bloqueo con huella o PIN",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Al volver a la app pide la huella o el PIN del teléfono",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = appLock,
                        onCheckedChange = onAppLockChange,
                    )
                }
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch {
                                settings.setWidgetsShowAmounts(!showWidgetAmounts)
                                widgetUpdater.refresh()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Mostrar montos en widgets",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Si está desactivado, el widget de disponible siempre muestra \"Oculto\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = showWidgetAmounts,
                        onCheckedChange = { checked ->
                            scope.launch {
                                settings.setWidgetsShowAmounts(checked)
                                widgetUpdater.refresh()
                            }
                        },
                    )
                }
            }
        }

        item(key = "respaldo-h") { GroupHeader("Respaldo") }
        item(key = "respaldo") {
            GroupedGroup {
                LinkRow(Icons.Filled.SaveAlt, Color(0xFF3E7C74), "Exportar respaldo",
                    "Toda tu data a un JSON, incluye capturas crudas",
                    onClick = { showExportPassword = true })
                Separator()
                LinkRow(Icons.Filled.Restore, Color(0xFF2E5E43), "Restaurar respaldo",
                    "Importar un JSON o un respaldo cifrado",
                    onClick = { importPicker() })
                Separator()
                LinkRow(Icons.Filled.UploadFile, Color(0xFF3E6B9E), "Importar estado de cuenta (CSV)",
                    "Cargar movimientos desde el archivo del banco", onCsvImportClick)
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Respaldo automático",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (autoBackupEnabled) {
                                backupStatus.message + " · " + frequencyLabel(autoBackupFrequency)
                            } else {
                                backupStatus.message
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (backupStatus.warning) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (autoBackupEnabled) {
                            lastAutoBackupAt?.let { last ->
                                Text(
                                    text = "Última copia: " + formatDate(last) + " " + formatTime(last),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = "Copia cifrada a una carpeta que elijas",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = {
                                    autoBackupFolderIntent = AutoBackupFolderIntent.Enable
                                    folderPicker()
                                },
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Configurar") }
                        }
                        backupHealthText?.let { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (backupHealth?.lastError != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    androidx.compose.material3.Switch(
                        checked = autoBackupEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                autoBackupFolderIntent = AutoBackupFolderIntent.Enable
                                folderPicker()
                            } else {
                                scope.launch {
                                    backgroundScheduler.cancelAutoBackup()
                                    settings.setAutoBackupEnabled(false)
                                    settings.setAutoBackupTreeUri(null)
                                    secretStore.clearAutoBackupPassword()
                                }
                            }
                        },
                    )
                }
                if (autoBackupEnabled) {
                    Separator()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "Frecuencia",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SegmentedOption(
                                label = "Diario",
                                selected = autoBackupFrequency == "DAILY",
                                onClick = { setAutoBackupFrequency("DAILY") },
                                modifier = Modifier.weight(1f),
                            )
                            SegmentedOption(
                                label = "Semanal",
                                selected = autoBackupFrequency == "WEEKLY",
                                onClick = { setAutoBackupFrequency("WEEKLY") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (autoBackupEnabled || autoBackupTreeUri != null) {
                    Separator()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(enabled = !autoBackupRunning) {
                                exportViewModel.backupNow()
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Respaldar ahora",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (autoBackupRunning) "Guardando…"
                                else "Exporta y cifra en la carpeta elegida",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (autoBackupRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            DisclosureChevron()
                        }
                    }
                }
            }
        }

        item(key = "apariencia-h") { GroupHeader("Apariencia") }
        item(key = "apariencia") {
            GroupedGroup {
                Text(
                    text = "Tema",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("SYSTEM" to "Sistema", "LIGHT" to "Claro", "DARK" to "Oscuro").forEach { (mode, label) ->
                        SegmentedOption(
                            label = label,
                            selected = darkMode == mode,
                            onClick = { themeAction(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Separator()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Color de la app",
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = currentAccent.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppAccent.entries.forEach { accent ->
                        val isSelected = accent == currentAccent
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .clickable { accentAction(accent) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                width = 2.5.dp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                shape = CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(if (isSelected) 3.dp else 0.dp)
                                    .background(accent.primaryLight, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = accent.label,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Text(
                                text = accent.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        item(key = "app-h") { GroupHeader("Aplicación") }
        item(key = "app") {
            GroupedGroup {
                LinkRow(Icons.Filled.AutoAwesome, Color(0xFF7B3DEC), "Modelo de lenguaje",
                    "Quién lee tus capturas: Gemini Nano o un modelo local", onAiModelClick)
                Separator()
                UpdateRow(updateViewModel)
            }
        }

        item(key = "footer") {
            GroupFooter("TuBolsillo — tu información financiera nunca sale del teléfono.")
        }
    }

    if (showExportPassword) {
        BackupPasswordDialog(
            title = "Exportar respaldo",
            message = "Con contraseña el archivo queda cifrado (AES-256). Sin ella es un JSON legible.",
            confirmLabel = "Cifrar y exportar",
            allowPlain = true,
            onDismiss = { showExportPassword = false },
            onConfirm = { password ->
                showExportPassword = false
                if (password == null) {
                    exportViewModel.exportWithPicker(exportPlain)
                } else {
                    exportViewModel.exportWithPicker(exportEncrypted, password)
                }
            },
        )
    }

    pendingImport?.let { (content, name) ->
        val label = name ?: "el archivo elegido"
        val encrypted = dev.tubolsillo.app.core.crypto.isEncryptedBackup(content)
        ConfirmDeleteDialog(
            title = "¿Restaurar respaldo?",
            message = "Se reemplazarán los datos actuales de la app por los de «$label». " +
                "Los movimientos y ajustes que no estén en el archivo se perderán." +
                if (encrypted) " Después se pedirá la contraseña del respaldo." else "",
            confirmLabel = "Restaurar",
            onConfirm = {
                pendingImport = null
                if (encrypted) lockedImport = content to name
                else exportViewModel.importBackup(content, name)
            },
            onDismiss = { pendingImport = null },
        )
    }

    lockedImport?.let { pending ->
        BackupPasswordDialog(
            title = "Respaldo cifrado",
            message = "Escribe la contraseña con la que se generó este respaldo.",
            confirmLabel = "Restaurar",
            allowPlain = false,
            onDismiss = { lockedImport = null },
            onConfirm = { password ->
                lockedImport = null
                exportViewModel.importBackup(pending.first, pending.second, password)
            },
        )
    }

    if (showAutoBackupPassword) {
        AutoBackupPasswordDialog(
            onDismiss = { showAutoBackupPassword = false },
            onConfirm = { password ->
                showAutoBackupPassword = false
                scope.launch {
                    secretStore.saveAutoBackupPassword(password)
                    settings.setAutoBackupEnabled(true)
                    backgroundScheduler.scheduleAutoBackup(autoBackupFrequency)
                    snackbar?.show("Respaldo automático activado")
                }
            },
        )
    }
}

private enum class AutoBackupFolderIntent { Enable, Rechoose }

private fun frequencyLabel(frequency: String): String =
    if (frequency == "WEEKLY") "Semanal" else "Diario"

/**
 * Pide la contraseña del respaldo automático dos veces. Sin ella el respaldo
 * cifrado no se puede restaurar, por eso el mínimo de 8 caracteres.
 */
@Composable
private fun AutoBackupPasswordDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val valid = password.length >= 8 && password == repeated
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Contraseña del respaldo automático") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Sin esta contraseña el respaldo no se puede restaurar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = repeated,
                    onValueChange = { repeated = it },
                    label = { Text("Repetir contraseña") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (password.isNotEmpty() && password.length < 8) {
                    Text(
                        text = "Usa al menos 8 caracteres.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (repeated.isNotEmpty() && password != repeated) {
                    Text(
                        text = "Las contraseñas no coinciden.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(password) }) {
                Text("Activar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    )
}

/**
 * Pide la contraseña del respaldo. Con [allowPlain] se puede elegir exportar
 * sin cifrar (el JSON de siempre).
 */
@Composable
private fun BackupPasswordDialog(
    title: String,
    message: String,
    confirmLabel: String,
    allowPlain: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.material3.OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotBlank(),
                onClick = { onConfirm(password) },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            Row {
                if (allowPlain) {
                    TextButton(onClick = { onConfirm(null) }) { Text("Sin contraseña") }
                }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/**
 * Fila de versión: al tocarla busca actualizaciones en GitHub y, si hay una
 * nueva, descarga el APK y abre el instalador del sistema.
 */
@Composable
private fun UpdateRow(viewModel: UpdateViewModel) {
    val state by viewModel.state.collectAsState()
    val (subtitle, action, busy) = when (val s = state) {
        is UpdateState.Checking -> Triple("Buscando actualizaciones…", null, true)
        is UpdateState.Installing -> Triple("Abriendo la descarga…", null, true)
        is UpdateState.UpToDate -> Triple("Estás en la última versión", { viewModel.check() }, false)
        is UpdateState.Available -> Triple(
            "Versión " + s.info.versionName + " disponible — toca para descargarla en el navegador",
            { viewModel.download(s.info) },
            false,
        )
        is UpdateState.Failed -> Triple(s.message, { viewModel.check() }, false)
        UpdateState.Idle -> Triple("Toca para buscar actualizaciones", { viewModel.check() }, false)
    }
    val highlight = state is UpdateState.Available
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = action != null) { action?.invoke() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Versión " + viewModel.currentVersion,
                style = MaterialTheme.typography.bodyLarge,
                color = if (highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            DisclosureChevron()
        }
    }
}

@Composable
private fun Separator() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
    )
}

/** Fila con icono en cuadro de color, como Ajustes de iOS. */
@Composable
private fun LinkRow(
    icon: ImageVector?,
    iconColor: Color?,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    showAlert: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null && iconColor != null) {
            Box(
                modifier = Modifier
                    .size(29.dp)
                    .background(iconColor, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        // Título arriba y detalle debajo: antes iban lado a lado con la mitad
        // del ancho cada uno y los títulos largos se cortaban con "…".
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        if (showAlert) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(TubolsilloColors.negative, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
        }
        DisclosureChevron()
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    done: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (done) {
            Text(
                text = "Activado",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 110.dp),
            )
        } else {
            Column(
                modifier = Modifier.widthIn(max = 110.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = "Falta activar",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
                Text(
                    text = "Activar",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** Control segmentado: la forma en que iOS ofrece 2-4 opciones excluyentes. */
@Composable
private fun SegmentedOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .background(
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
