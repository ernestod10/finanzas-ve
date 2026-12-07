package dev.tubolsillo.app.ui.csv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.core.csv.CsvParser
import dev.tubolsillo.app.data.source.csv.CsvImportResult
import dev.tubolsillo.app.data.source.csv.CsvImporter
import dev.tubolsillo.app.data.source.csv.CsvMappingTemplates
import dev.tubolsillo.app.data.source.csv.CsvPresets
import dev.tubolsillo.app.data.source.csv.CsvRow
import dev.tubolsillo.app.data.source.csv.CsvTemplate
import dev.tubolsillo.app.domain.ai.AnalyzerAvailability
import dev.tubolsillo.app.domain.ai.CaptureAnalyzer
import dev.tubolsillo.app.domain.ai.CsvColumnMapping
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.usecase.BudgetAlertMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone

/**
 * Importación de estados de cuenta CSV: archivo, plantilla (manual o detectada
 * con IA), cuenta destino, vista previa y resultado. Nada sale del dispositivo.
 */
class CsvImportViewModel(
    private val importer: CsvImporter,
    private val accountRepository: AccountRepository,
    private val analyzer: CaptureAnalyzer,
    private val budgetAlertMonitor: BudgetAlertMonitor,
) : ViewModel() {

    val accounts = accountRepository.observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val templates: List<CsvTemplate> =
        CsvPresets.ALL.filter { it.columnMap.isNotEmpty() }

    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    private val _selectedAccountId = MutableStateFlow<Long?>(null)
    val selectedAccountId: StateFlow<Long?> = _selectedAccountId.asStateFlow()

    private val _selectedTemplate = MutableStateFlow<CsvTemplate?>(null)
    val selectedTemplate: StateFlow<CsvTemplate?> = _selectedTemplate.asStateFlow()

    private val _preview = MutableStateFlow<List<CsvRow>>(emptyList())
    val preview: StateFlow<List<CsvRow>> = _preview.asStateFlow()

    private val _totalRows = MutableStateFlow(0)
    val totalRows: StateFlow<Int> = _totalRows.asStateFlow()

    private val _parseError = MutableStateFlow<String?>(null)
    val parseError: StateFlow<String?> = _parseError.asStateFlow()

    private val _availability = MutableStateFlow(AnalyzerAvailability.CHECKING)
    val availability: StateFlow<AnalyzerAvailability> = _availability.asStateFlow()

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _result = MutableStateFlow<CsvImportResult?>(null)
    val result: StateFlow<CsvImportResult?> = _result.asStateFlow()

    private var content: String? = null
    private var parsedRows: List<CsvRow> = emptyList()
    private var aiMapping: CsvColumnMapping? = null
    private var aiDelimiter: Char = ','
    private var aiDatePattern: String? = null
    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            _availability.value = runCatching { analyzer.availability() }
                .getOrDefault(AnalyzerAvailability.UNAVAILABLE)
        }
        viewModelScope.launch {
            accounts.collect { list ->
                if (_selectedAccountId.value == null) {
                    _selectedAccountId.value = list.firstOrNull()?.id
                }
            }
        }
    }

    fun loadFile(content: String?, name: String?) {
        this.content = content?.removePrefix("\uFEFF")
        _fileName.value = name
        _result.value = null
        _message.value = null
        if (_selectedTemplate.value?.id == CsvMappingTemplates.AI_TEMPLATE_ID) {
            _selectedTemplate.value = null
            aiMapping = null
            aiDelimiter = ','
            aiDatePattern = null
        }
        refreshPreview()
    }

    fun selectAccount(accountId: Long) {
        _selectedAccountId.value = accountId
        _result.value = null
        // La moneda de la cuenta define los decimales al detectar con IA.
        val mapping = aiMapping
        if (_selectedTemplate.value?.id == CsvMappingTemplates.AI_TEMPLATE_ID && mapping != null) {
            viewModelScope.launch {
                val rebuilt = CsvMappingTemplates.templateFromMapping(
                    mapping = mapping,
                    displayName = "Detectado con IA",
                    delimiter = aiDelimiter,
                    defaultCurrency = selectedCurrency(),
                    datePattern = aiDatePattern,
                )
                if (rebuilt != null) {
                    _selectedTemplate.value = rebuilt
                    refreshPreview()
                }
            }
        }
    }

    fun selectTemplate(template: CsvTemplate) {
        _selectedTemplate.value = template
        _result.value = null
        _message.value = null
        refreshPreview()
    }

    fun detectWithAi() {
        if (_aiBusy.value) return
        val file = content ?: return
        viewModelScope.launch {
            _aiBusy.value = true
            _message.value = null
            try {
                val lines = file.lineSequence()
                    .map { it.trimEnd('\r') }
                    .filter { it.isNotBlank() }
                    .toList()
                if (lines.isEmpty()) {
                    _message.value = "El archivo está vacío."
                    return@launch
                }
                val headerLine = lines.first()
                val delimiter = CsvMappingTemplates.detectDelimiter(headerLine)
                val header = CsvParser.readAll(headerLine, delimiter).firstOrNull().orEmpty()
                val samples = lines.drop(1).take(5)
                val mapping = analyzer.mapCsvColumns(header, samples)
                val currency = selectedCurrency()
                val zone = TimeZone.currentSystemDefault()
                val dateValues = mapping?.date?.let { dateIndex ->
                    samples.mapNotNull { line ->
                        CsvParser.readAll(line, delimiter).firstOrNull()
                            ?.getOrNull(dateIndex)?.trim()?.takeIf { it.isNotEmpty() }
                    }
                }.orEmpty()
                val datePattern = CsvMappingTemplates.inferDatePattern(dateValues, zone)
                val template = mapping?.let {
                    CsvMappingTemplates.templateFromMapping(
                        mapping = it,
                        displayName = "Detectado con IA",
                        delimiter = delimiter,
                        defaultCurrency = currency,
                        datePattern = datePattern,
                        timeZone = zone,
                    )
                }
                if (template != null) {
                    aiMapping = mapping
                    aiDelimiter = delimiter
                    aiDatePattern = datePattern
                    _selectedTemplate.value = template
                    refreshPreview()
                } else {
                    _message.value =
                        "La IA no reconoció la fecha y el monto. Elige una plantilla manual."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = "No se pudo analizar el archivo: " +
                    (e.message ?: "error inesperado.") +
                    " Prueba con una plantilla manual."
            } finally {
                _availability.value = runCatching { analyzer.availability() }
                    .getOrDefault(_availability.value)
                _aiBusy.value = false
            }
        }
    }

    fun import() {
        if (_busy.value) return
        val accountId = _selectedAccountId.value
        if (accountId == null) {
            _message.value = "Elige una cuenta destino."
            return
        }
        val template = _selectedTemplate.value
        if (template == null) {
            _message.value = "Elige una plantilla."
            return
        }
        val rows = parsedRows
        if (rows.isEmpty()) {
            _message.value = "No hay movimientos para importar."
            return
        }
        viewModelScope.launch {
            _busy.value = true
            _message.value = null
            try {
                _result.value = withContext(Dispatchers.Default) {
                    budgetAlertMonitor.runSilenced {
                        importer.importRows(accountId, rows, template)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _result.value = null
                _message.value = "No se pudo importar: " + (e.message ?: "error desconocido.")
            } finally {
                _busy.value = false
            }
        }
    }

    fun dismissMessage() {
        _message.value = null
    }

    private fun refreshPreview() {
        previewJob?.cancel()
        val file = content
        val template = _selectedTemplate.value
        if (file == null || template == null) {
            parsedRows = emptyList()
            _preview.value = emptyList()
            _totalRows.value = 0
            _parseError.value = null
            return
        }
        previewJob = viewModelScope.launch {
            try {
                val rows = withContext(Dispatchers.Default) { importer.parseRows(file, template) }
                parsedRows = rows
                _preview.value = rows.take(PREVIEW_LIMIT)
                _totalRows.value = rows.size
                _parseError.value = if (rows.isEmpty()) {
                    "El archivo no tiene filas que esta plantilla pueda interpretar."
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                parsedRows = emptyList()
                _preview.value = emptyList()
                _totalRows.value = 0
                _result.value = null
                _parseError.value = "No se pudo leer el archivo: " +
                    (e.message ?: "formato no válido.")
            }
        }
    }

    private suspend fun selectedCurrency(): String {
        val id = _selectedAccountId.value ?: return "VES"
        return withContext(Dispatchers.Default) {
            accountRepository.getById(id)?.currency ?: "VES"
        }
    }

    private companion object {
        const val PREVIEW_LIMIT = 10
    }
}
