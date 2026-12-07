package dev.tubolsillo.app.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Acceso a la snackbar global desde cualquier pantalla sin pasar parámetros por
 * toda la jerarquía. La provee [dev.tubolsillo.app.ui.App] con un
 * [SnackbarHostState] único encima del contenido.
 */
class SnackbarController(
    private val hostState: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    fun show(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        scope.launch {
            val result = hostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }
}

val LocalSnackbar = staticCompositionLocalOf<SnackbarController?> { null }

/**
 * Host que dibuja la snackbar. El `Scaffold` de navegación lo usa para
 * posicionarla encima de la barra inferior cuando corresponde.
 */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }
