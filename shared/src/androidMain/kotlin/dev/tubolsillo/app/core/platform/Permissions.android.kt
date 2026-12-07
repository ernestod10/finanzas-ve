package dev.tubolsillo.app.core.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Volatile
private var cachedPermissionState: PermissionState? = null

private fun readPermissionState(context: Context): PermissionState {
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return PermissionState(
        postNotifications = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true,
        notificationListener = NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName),
        batteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName),
    ).also { cachedPermissionState = it }
}

/**
 * Estado compartido por los lectores. Devuelve además la función de refresco
 * para que las acciones puedan re-evaluar después de un diálogo del sistema.
 */
@Composable
private fun rememberPermissionSnapshot(): Pair<PermissionState, () -> Unit> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var state by remember {
        mutableStateOf(
            cachedPermissionState ?: PermissionState()
        )
    }

    fun refreshAsync() {
        scope.launch {
            state = withContext(Dispatchers.Default) { readPermissionState(context) }
        }
    }

    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.Default) { readPermissionState(context) }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshAsync()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return state to { refreshAsync() }
}

@Composable
actual fun rememberPermissionActions(): PermissionActions {
    val context = LocalContext.current
    val (state, refresh) = rememberPermissionSnapshot()

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refresh() }

    val currentState by rememberUpdatedState(state)

    return PermissionActions(
        state = currentState,
        requestPostNotifications = {
            if (Build.VERSION.SDK_INT >= 33) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        openNotificationAccessSettings = {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        },
        requestBatteryUnrestricted = {
            val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(direct) }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        },
    )
}
