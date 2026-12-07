package dev.tubolsillo.app

import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import dev.tubolsillo.app.core.db.DatabaseBootstrap
import dev.tubolsillo.app.core.db.DatabaseStartup
import dev.tubolsillo.app.core.platform.AppLockAvailability
import dev.tubolsillo.app.core.platform.UnlockFailureAction
import dev.tubolsillo.app.core.platform.unlockFailureAction
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.BackupExporter
import dev.tubolsillo.app.ui.App
import dev.tubolsillo.app.ui.lock.LockGateScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/**
 * Host de la app. Además pinta la pantalla de bloqueo: si el usuario activó
 * "Bloqueo con huella o PIN" en Menú, al volver de fondo se tapa todo hasta
 * que el sistema confirme su identidad.
 */
class MainActivity : FragmentActivity() {

    // Null = todavía no se leyó el ajuste: no se pinta ni la app ni el bloqueo.
    private var lockKnown by mutableStateOf(false)
    private var locked by mutableStateOf(false)
    private var startNewRecord by mutableStateOf(false)
    // Un aviso de presupuesto abre Inicio en la pestaña "Presupuestos".
    private var openBudgets by mutableStateOf(false)
    // Un widget de tasas abre la pantalla de Tasas.
    private var openRates by mutableStateOf(false)
    // El widget de disponible lleva a Inicio.
    private var openHome by mutableStateOf(false)
    // La pila de navegación se conserva: tras el primer desbloqueo la app queda
    // compuesta debajo del velo en vez de recrearse.
    private var appStarted by mutableStateOf(false)
    private var lockEnabled = false
    private var lockMessage by mutableStateOf<String?>(null)
    // Credenciales borradas: no se entra hasta confirmar el aviso y desactivar.
    private var keepLockedUntilConfirmed by mutableStateOf(false)
    // El Keystore no permitió abrir la clave de la base: no se borra ni se
    // recrea nada; se ofrece reintentar o restaurar.
    private var dbError by mutableStateOf<String?>(null)
    // Hasta que el bootstrap en segundo plano termina no se pinta la app.
    private var dbReady by mutableStateOf(false)
    private var recoveryBusy by mutableStateOf(false)
    private var recoveryMessage by mutableStateOf<String?>(null)
    private var confirmReset by mutableStateOf(false)
    private val settings: SettingsRepository by lazy { GlobalContext.get().get() }

    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::restoreFromBackup)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appStarted = savedInstanceState?.getBoolean(KEY_APP_STARTED) == true
        lifecycleScope.launch {
            val result = DatabaseBootstrap.await(this@MainActivity)
            dbError = (result as? DatabaseStartup.Blocked)?.message
            dbReady = true
        }
        startNewRecord = intent?.getBooleanExtra(EXTRA_NEW_EXPENSE, false) == true
        openBudgets = if (savedInstanceState != null) {
            savedInstanceState.getBoolean(KEY_OPEN_BUDGETS, false)
        } else {
            intent?.getBooleanExtra(EXTRA_OPEN_BUDGETS, false) == true
        }
        openRates = if (savedInstanceState != null) {
            savedInstanceState.getBoolean(KEY_OPEN_RATES, false)
        } else {
            intent?.getBooleanExtra(EXTRA_OPEN_RATES, false) == true
        }
        openHome = if (savedInstanceState != null) {
            savedInstanceState.getBoolean(KEY_OPEN_HOME, false)
        } else {
            intent?.getBooleanExtra(EXTRA_OPEN_HOME, false) == true
        }
        lifecycleScope.launch {
            // Estado inicial: si el bloqueo está activo, arrancar tapado.
            lockEnabled = settings.appLockEnabled.first()
            locked = lockEnabled
            lockKnown = true
            settings.appLockEnabled.collect { enabled ->
                lockEnabled = enabled
                if (!enabled && !keepLockedUntilConfirmed) locked = false
            }
        }
        setContent {
            Box(Modifier.fillMaxSize()) {
                when {
                    !dbReady -> DatabaseLoadingScreen()
                    dbError != null -> DatabaseRecoveryScreen(
                        message = dbError.orEmpty(),
                        detail = recoveryMessage,
                        busy = recoveryBusy,
                        onRetry = { retryDatabase() },
                        onRestore = {
                            backupPicker.launch(
                                arrayOf(
                                    "application/json",
                                    "text/plain",
                                    "application/octet-stream",
                                )
                            )
                        },
                        onStartFresh = { confirmReset = true },
                    )
                    lockKnown -> {
                        if (!locked) {
                            androidx.compose.runtime.SideEffect { appStarted = true }
                        }
                        Box {
                            if (!locked || appStarted) {
                                Box(
                                    modifier = if (locked) Modifier.clearAndSetSemantics {}
                                    else Modifier,
                                ) {
                                    App(
                                        startNewRecord = startNewRecord,
                                        openBudgets = openBudgets,
                                        onBudgetsOpened = { openBudgets = false },
                                        openRates = openRates,
                                        onRatesOpened = { openRates = false },
                                        openHome = openHome,
                                        onHomeOpened = { openHome = false },
                                        onNewRecordOpened = { startNewRecord = false },
                                    )
                                }
                            }
                            if (locked) {
                                BackHandler { }
                                // Velo que consume cualquier toque/gesto que no
                                // caiga en el botón de desbloqueo, incluso si la
                                // app quedó debajo.
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    awaitPointerEvent(PointerEventPass.Initial)
                                                        .changes
                                                        .forEach { it.consume() }
                                                }
                                            }
                                        },
                                )
                                LockGateScreen(
                                    actionLabel = when {
                                        keepLockedUntilConfirmed -> "Entrar"
                                        lockMessage != null -> "Reintentar"
                                        else -> "Desbloquear"
                                    },
                                    onAction = { handleLockAction() },
                                    message = lockMessage,
                                )
                            }
                        }
                    }
                    else -> {
                        // Nada hasta saber si hay bloqueo: evita mostrar contenido
                        // un instante antes de taparlo.
                        Box(Modifier.fillMaxSize())
                    }
                }

                if (confirmReset) {
                    AlertDialog(
                        onDismissRequest = { confirmReset = false },
                        title = { Text("Empezar de cero") },
                        text = {
                            Text(
                                "La base actual se moverá a un archivo .unreadable y no " +
                                    "se borrará. ¿Quieres continuar?"
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmReset = false
                                    startFresh()
                                },
                            ) { Text("Empezar de cero") }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmReset = false }) {
                                Text("Cancelar")
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_APP_STARTED, appStarted)
        outState.putBoolean(KEY_OPEN_BUDGETS, openBudgets)
        outState.putBoolean(KEY_OPEN_RATES, openRates)
        outState.putBoolean(KEY_OPEN_HOME, openHome)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // El nuevo intent reemplaza al anterior para que una recreación no
        // vuelva a aplicar un destino ya consumido.
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_NEW_EXPENSE, false)) startNewRecord = true
        if (intent.getBooleanExtra(EXTRA_OPEN_BUDGETS, false)) openBudgets = true
        if (intent.getBooleanExtra(EXTRA_OPEN_RATES, false)) openRates = true
        if (intent.getBooleanExtra(EXTRA_OPEN_HOME, false)) openHome = true
    }

    override fun onStop() {
        super.onStop()
        // Al salir de la app (no al abrir un diálogo) se vuelve a bloquear.
        if (lockEnabled) {
            locked = true
            if (!keepLockedUntilConfirmed) lockMessage = null
        }
    }

    companion object {
        const val EXTRA_NEW_EXPENSE = "extra_new_expense"
        const val EXTRA_OPEN_BUDGETS = "extra_open_budgets"
        const val EXTRA_OPEN_RATES = "extra_open_rates"
        const val EXTRA_OPEN_HOME = "extra_open_home"
        private const val KEY_APP_STARTED = "state_app_started"
        private const val KEY_OPEN_BUDGETS = "state_open_budgets"
        private const val KEY_OPEN_RATES = "state_open_rates"
        private const val KEY_OPEN_HOME = "state_open_home"
    }

    private fun handleLockAction() {
        if (keepLockedUntilConfirmed) {
            keepLockedUntilConfirmed = false
            lockMessage = null
            locked = false
        } else {
            promptUnlock()
        }
    }

    private fun promptUnlock() {
        val availability = currentAppLockAvailability()
        when (unlockFailureAction(availability)) {
            UnlockFailureAction.DisableLockAndExit -> {
                // El teléfono dejó de tener credenciales: se desactiva el ajuste
                // para no dejar afuera al usuario; entra al confirmar el aviso.
                lockMessage = "Tu teléfono ya no tiene huella ni PIN. Desactivamos el bloqueo."
                keepLockedUntilConfirmed = true
                lifecycleScope.launch { settings.setAppLock(false) }
            }
            UnlockFailureAction.Retry -> {
                if (availability == AppLockAvailability.Available) {
                    authenticate()
                } else {
                    lockMessage = "No se pudo pedir la huella ni el PIN. Inténtalo de nuevo."
                }
            }
        }
    }

    private fun authenticate() {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    lockMessage = null
                    locked = false
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    when (unlockFailureAction(currentAppLockAvailability())) {
                        UnlockFailureAction.DisableLockAndExit -> {
                            lockMessage =
                                "Tu teléfono ya no tiene huella ni PIN. Desactivamos el bloqueo."
                            keepLockedUntilConfirmed = true
                            lifecycleScope.launch { settings.setAppLock(false) }
                        }
                        UnlockFailureAction.Retry ->
                            lockMessage = "No se pudo desbloquear. Inténtalo de nuevo."
                    }
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Desbloquear TuBolsillo")
                .setSubtitle("Huella o PIN del teléfono")
                .setAllowedAuthenticators(allowedAuthenticators())
                .build()
        )
    }

    private fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    private fun currentAppLockAvailability(): AppLockAvailability =
        when (BiometricManager.from(this).canAuthenticate(allowedAuthenticators())) {
            BiometricManager.BIOMETRIC_SUCCESS -> AppLockAvailability.Available
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> AppLockAvailability.NoCredentials
            else -> AppLockAvailability.Unavailable
        }

    private fun retryDatabase() {
        if (recoveryBusy) return
        lifecycleScope.launch {
            recoveryBusy = true
            recoveryMessage = null
            val result = DatabaseBootstrap.retry(this@MainActivity)
            dbError = (result as? DatabaseStartup.Blocked)?.message
            dbReady = true
            recoveryBusy = false
        }
    }

    private fun restoreFromBackup(uri: Uri) {
        if (recoveryBusy) return
        lifecycleScope.launch {
            recoveryBusy = true
            recoveryMessage = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = contentResolver.openInputStream(uri)?.use { input ->
                        input.bufferedReader().readText()
                    } ?: error("No se pudo leer el archivo seleccionado.")
                    val startup = DatabaseBootstrap.resetForRecovery(this@MainActivity)
                    if (startup is DatabaseStartup.Blocked) error(startup.message)
                    GlobalContext.get().get<BackupExporter>().importJson(raw)
                }
            }
            outcome.onSuccess {
                dbError = null
                recoveryMessage = null
                dbReady = true
            }.onFailure { e ->
                recoveryMessage = "No se pudo restaurar el respaldo: " +
                    (e.message ?: "archivo inválido.")
            }
            recoveryBusy = false
        }
    }

    private fun startFresh() {
        if (recoveryBusy) return
        lifecycleScope.launch {
            recoveryBusy = true
            recoveryMessage = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching { DatabaseBootstrap.resetForRecovery(this@MainActivity) }
            }
            outcome.onSuccess { result ->
                dbError = (result as? DatabaseStartup.Blocked)?.message
                recoveryMessage = if (dbError == null) null else
                    "No se pudo crear la base nueva. Reintenta."
                dbReady = true
            }.onFailure { e ->
                recoveryMessage = "No se pudo crear la base nueva: " +
                    (e.message ?: "error desconocido.")
            }
            recoveryBusy = false
        }
    }
}

@Composable
private fun DatabaseLoadingScreen() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = "Preparando tus datos…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DatabaseRecoveryScreen(
    message: String,
    detail: String?,
    busy: Boolean,
    onRetry: () -> Unit,
    onRestore: () -> Unit,
    onStartFresh: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "No se pudo abrir la base de datos",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
            if (busy) {
                CircularProgressIndicator()
                Text(
                    text = "Procesando…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onRetry, enabled = !busy) {
                Text("Reintentar")
            }
            Button(onClick = onRestore, enabled = !busy) {
                Text("Restaurar desde respaldo")
            }
            TextButton(onClick = onStartFresh, enabled = !busy) {
                Text("Empezar de cero")
            }
        }
    }
}
