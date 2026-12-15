package dev.tubolsillo.app.core.platform

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Ejecuta acciones "Deshacer" fuera del viewModelScope para que sobrevivan al cierre de la pantalla. */
class UndoRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun run(block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
        }
    }
}
