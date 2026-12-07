package dev.tubolsillo.app.smoke

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.LocalSnackbarHostState
import dev.tubolsillo.app.ui.components.SnackbarController
import dev.tubolsillo.app.ui.theme.AppAccent
import dev.tubolsillo.app.ui.theme.TubolsilloTheme

/**
 * Envoltorio mínimo para componer pantallas sueltas: tema y snackbar reales,
 * sin lanzar MainActivity ni el arranque de la base cifrada.
 */
@Composable
fun SmokeTestHost(content: @Composable () -> Unit) {
    TubolsilloTheme(accent = AppAccent.DEFAULT) {
        val hostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val controller = remember(hostState, scope) {
            SnackbarController(hostState, scope)
        }
        CompositionLocalProvider(
            LocalSnackbar provides controller,
            LocalSnackbarHostState provides hostState,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
                SnackbarHost(hostState)
            }
        }
    }
}
