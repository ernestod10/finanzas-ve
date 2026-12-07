package dev.tubolsillo.app.core.platform

import androidx.compose.runtime.Composable

/**
 * Disponibilidad del bloqueo del teléfono, sin exponer tipos de Android:
 * huella, rostro o PIN/patrón configurados en el sistema.
 */
enum class AppLockAvailability {
    Available,
    /** El teléfono ya no tiene huella ni credencial de pantalla. */
    NoCredentials,
    /** Hay hardware o una actualización de seguridad que impide pedirlo. */
    Unavailable,
}

/** Solo se puede activar el bloqueo si el sistema puede autenticar. */
fun canEnableAppLock(availability: AppLockAvailability): Boolean =
    availability == AppLockAvailability.Available

/** Qué hacer cuando el desbloqueo no se puede pedir. */
enum class UnlockFailureAction {
    /** Se mantiene la pantalla de bloqueo y se ofrece reintentar. */
    Retry,
    /** Se desactiva el ajuste para no dejar al usuario afuera. */
    DisableLockAndExit,
}

fun unlockFailureAction(availability: AppLockAvailability): UnlockFailureAction =
    when (availability) {
        AppLockAvailability.NoCredentials -> UnlockFailureAction.DisableLockAndExit
        AppLockAvailability.Available,
        AppLockAvailability.Unavailable -> UnlockFailureAction.Retry
    }

/** Re-evalúa la disponibilidad al volver a la app (puede cambiar el PIN). */
@Composable
expect fun rememberAppLockAvailability(): AppLockAvailability
