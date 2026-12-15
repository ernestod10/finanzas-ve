package dev.tubolsillo.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.platform.BackupPermissionLostException
import dev.tubolsillo.app.core.platform.ExportResult
import dev.tubolsillo.app.domain.backup.AutoBackupOutcome
import dev.tubolsillo.app.domain.usecase.AutoBackupRunner
import dev.tubolsillo.app.domain.usecase.BackupExporter
import dev.tubolsillo.app.domain.usecase.BudgetAlertMonitor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Respaldo JSON: produce el contenido y lo entrega al picker de la plataforma. */
class ExportViewModel(
    private val backupExporter: BackupExporter,
    private val autoBackupRunner: AutoBackupRunner,
    private val budgetAlertMonitor: BudgetAlertMonitor,
) : ViewModel() {

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    private val _autoBackupRunning = MutableStateFlow(false)
    val autoBackupRunning: StateFlow<Boolean> = _autoBackupRunning

    private val _autoBackupOutcome = MutableSharedFlow<AutoBackupOutcome>(extraBufferCapacity = 1)
    val autoBackupOutcome: SharedFlow<AutoBackupOutcome> = _autoBackupOutcome

    /**
     * Exporta el respaldo. Con [password] el archivo sale cifrado (AES-GCM,
     * sobre "TUBS1:"); sin contraseña, JSON plano como antes.
     */
    fun exportWithPicker(picker: (String) -> Unit, password: String? = null) {
        viewModelScope.launch {
            _status.value = null
            runCatching {
                val json = backupExporter.exportJson()
                if (password.isNullOrBlank()) json
                else dev.tubolsillo.app.core.crypto.BackupCipher.encrypt(json, password)
            }
                .onSuccess { payload ->
                    picker(payload)
                    _status.value = if (password.isNullOrBlank()) {
                        "Respaldo generado"
                    } else {
                        "Respaldo cifrado generado — guarda la contraseña"
                    }
                }
                .onFailure { e -> _status.value = backupExportErrorMessage(e) }
        }
    }

    /** Error al escribir el archivo elegido por el picker del sistema. */
    fun onExportPickerResult(result: ExportResult) {
        if (result is ExportResult.Error) {
            _status.value = backupWriteErrorMessage(result.message)
        }
    }

    /** Escribe el respaldo automático ahora mismo, en segundo plano. */
    fun backupNow() {
        if (_autoBackupRunning.value) return
        viewModelScope.launch {
            _autoBackupRunning.value = true
            try {
                val result = autoBackupRunner.run()
                val error = result.exceptionOrNull()
                val outcome = when {
                    result.isSuccess ->
                        AutoBackupOutcome(true, "Respaldo guardado: " + result.getOrNull())
                    error is BackupPermissionLostException ->
                        AutoBackupOutcome(
                            success = false,
                            message = "No se pudo respaldar: se perdió el acceso a la carpeta. Elígela de nuevo.",
                            needsFolderPermission = true,
                        )
                    else ->
                        AutoBackupOutcome(
                            success = false,
                            message = error?.message?.takeIf { it.isNotBlank() }
                                ?.let { "No se pudo respaldar: $it" }
                                ?: "No se pudo hacer el respaldo automático. Revisa la carpeta elegida y la contraseña.",
                        )
                }
                _autoBackupOutcome.emit(outcome)
            } finally {
                _autoBackupRunning.value = false
            }
        }
    }

    /** Importa un respaldo; si viene cifrado, [password] es obligatoria. */
    fun importBackup(rawJson: String?, fileName: String?, password: String? = null) {
        if (rawJson.isNullOrBlank()) return
        viewModelScope.launch {
            _status.value = null
            runCatching {
                if (dev.tubolsillo.app.core.crypto.isEncryptedBackup(rawJson)) {
                    if (password.isNullOrBlank()) {
                        throw IllegalArgumentException("El respaldo está cifrado: falta la contraseña.")
                    }
                    dev.tubolsillo.app.core.crypto.BackupCipher.decrypt(rawJson, password)
                } else {
                    rawJson
                }
            }
                .mapCatching { json ->
                    budgetAlertMonitor.runSilenced { backupExporter.importJson(json) }
                }
                .onSuccess { s ->
                    _status.value = "Restaurado (${fileName ?: "JSON"}): " +
                        "${s.accounts} cuentas, ${s.transactions} movimientos, ${s.planItems} líneas del plan"
                }
                .onFailure { e ->
                    _status.value = backupImportErrorMessage(e)
                }
        }
    }

    fun dismissStatus() {
        _status.value = null
    }
}

/** Mensaje accionable para un fallo al generar el respaldo. */
fun backupExportErrorMessage(error: Throwable): String {
    val lower = error.message.orEmpty().lowercase()
    return when {
        lower.contains("space") || lower.contains("disk") ->
            "No se pudo generar el respaldo: falta espacio. Libera espacio e inténtalo otra vez."
        lower.contains("locked") || lower.contains("busy") ->
            "No se pudo generar el respaldo: la base de datos está ocupada. Espera un momento y reintenta."
        else ->
            "No se pudo generar el respaldo. Revisa que la app tenga espacio disponible e inténtalo otra vez."
    }
}

/** Mensaje accionable para un fallo al escribir el archivo elegido. */
fun backupWriteErrorMessage(detail: String?): String {
    val lower = detail.orEmpty().lowercase()
    return when {
        lower.contains("space") || lower.contains("disk") ->
            "No se pudo escribir el respaldo: falta espacio. Libera espacio y elige otra carpeta."
        else ->
            "No se pudo escribir el respaldo en el archivo elegido. Elige otra ubicación e inténtalo otra vez."
    }
}

/** Mensaje accionable para un fallo al restaurar un respaldo. */
fun backupImportErrorMessage(error: Throwable): String {
    val raw = error.message.orEmpty()
    val lower = raw.lowercase()
    val type = error::class.simpleName.orEmpty()
    return when {
        lower.contains("contraseña") || lower.contains("password") ->
            "No se pudo restaurar: la contraseña no es correcta o el archivo está dañado. " +
                "Verifica la contraseña e inténtalo otra vez."
        lower.contains("no es un respaldo cifrado") || lower.contains("incompleto") ->
            "El archivo no es un respaldo válido de TuBolsillo. Elige un JSON o un .tub exportado por la app."
        type.contains("Serialization", ignoreCase = true) ||
            lower.contains("json") || lower.contains("unexpected token") ||
            lower.contains("failed to parse") || lower.contains("expected start") ->
            "El archivo no es un respaldo válido: el JSON está dañado o incompleto. " +
                "Vuelve a exportarlo e inténtalo otra vez."
        lower.contains("locked") || lower.contains("busy") || lower.contains("no space") ->
            "No se pudo restaurar: la base de datos está ocupada o sin espacio. Cierra otras apps y reintenta."
        else ->
            "No se pudo restaurar el respaldo: el archivo está dañado o no pertenece a TuBolsillo. " +
                "Vuelve a exportarlo e inténtalo otra vez."
    }
}
