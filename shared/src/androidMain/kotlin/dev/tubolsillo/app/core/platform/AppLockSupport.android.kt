package dev.tubolsillo.app.core.platform

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Con una credencial de pantalla configurada (PIN, patrón o contraseña) el
 * sistema puede autenticar con biometría o con esa credencial; sin ella no hay
 * nada que pedir. La comprobación con [androidx.biometric.BiometricManager]
 * vive en el host porque el módulo compartido no depende de esa librería.
 */
private fun readAppLockAvailability(context: Context): AppLockAvailability {
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    return if (keyguard.isDeviceSecure) {
        AppLockAvailability.Available
    } else {
        AppLockAvailability.NoCredentials
    }
}

@Composable
actual fun rememberAppLockAvailability(): AppLockAvailability {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var availability by remember { mutableStateOf(readAppLockAvailability(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                availability = readAppLockAvailability(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return availability
}
