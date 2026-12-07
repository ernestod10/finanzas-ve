package dev.tubolsillo.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.platform.BackupPermissionLostException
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
                .onFailure { e -> _status.value = "Error exportando: " + (e.message ?: "no se pudo exportar") }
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
                            message = "Perdimos acceso a la carpeta, elígela de nuevo",
                            needsFolderPermission = true,
                        )
                    else ->
                        AutoBackupOutcome(
                            success = false,
                            message = error?.message ?: "No se pudo hacer el respaldo automático.",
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
                    _status.value = "Error restaurando respaldo: " + (e.message ?: "archivo inválido")
                }
        }
    }
}
