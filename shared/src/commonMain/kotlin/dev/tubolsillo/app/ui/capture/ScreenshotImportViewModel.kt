package dev.tubolsillo.app.ui.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tubolsillo.app.domain.receipts.BnplProvider
import dev.tubolsillo.app.domain.receipts.BnplScreenshotParser
import dev.tubolsillo.app.domain.receipts.ParsedBnplDebt
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.ImportBnplDebt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Une el OCR de la captura con el parser y la importación. El texto se lee en
 * el teléfono; aquí solo se interpreta y, si el usuario confirma, se guarda.
 */
class ScreenshotImportViewModel(
    private val importer: ImportBnplDebt,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** Deuda revisable: el comercio se puede corregir antes de importar. */
    data class DebtDraft(
        val parsed: ParsedBnplDebt,
        val merchant: String,
    )

    private val _provider = MutableStateFlow<BnplProvider?>(null)
    val provider: StateFlow<BnplProvider?> = _provider.asStateFlow()

    private val _debts = MutableStateFlow<List<DebtDraft>>(emptyList())
    val debts: StateFlow<List<DebtDraft>> = _debts.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _needsDetail = MutableStateFlow(false)
    val needsDetail: StateFlow<Boolean> = _needsDetail.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _imported = MutableStateFlow<List<ImportBnplDebt.Result>>(emptyList())
    val imported: StateFlow<List<ImportBnplDebt.Result>> = _imported.asStateFlow()

    /** Fija la app elegida antes de abrir el selector de captura. */
    fun chooseProvider(provider: BnplProvider) {
        _provider.value = provider
        _message.value = null
        _needsDetail.value = false
        _debts.value = emptyList()
        _imported.value = emptyList()
    }

    fun analyze(provider: BnplProvider, rawText: String) {
        _provider.value = provider
        val result = runCatching { BnplScreenshotParser.parse(rawText, provider) }
            .getOrElse {
                dev.tubolsillo.app.domain.receipts.ParseResult(
                    message = "No pude leer la captura.",
                )
            }
        _needsDetail.value = result.debts.any { it.needsDetail }
        _debts.value = result.debts
            .filter { !it.needsDetail }
            .map { DebtDraft(parsed = it, merchant = it.merchant) }
        _message.value = result.message
    }

    /** Cierra la revisión sin importar (descartar la captura leída). */
    fun clearReview() {
        _debts.value = emptyList()
        _needsDetail.value = false
        _message.value = null
    }

    fun updateMerchant(index: Int, merchant: String) {
        _debts.value = _debts.value.mapIndexed { position, draft ->
            if (position == index) draft.copy(merchant = merchant) else draft
        }
    }

    fun importAll(userCategoryId: Long? = null) {
        val drafts = _debts.value
        if (drafts.isEmpty() || _busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                val results = drafts.map { draft ->
                    importer.execute(
                        provider = draft.parsed.provider,
                        merchant = draft.merchant.trim(),
                        totalMinor = draft.parsed.totalMinor,
                        currencyCode = draft.parsed.currencyCode,
                        occurredAt = draft.parsed.occurredAt,
                        pendingInstallments = draft.parsed.pendingInstallments,
                        userCategoryId = userCategoryId,
                    )
                }
                _imported.value = results
                // Ubii se oculta por defecto: al importar su deuda se activa
                // para que el usuario la vea en Créditos sin pasos extra.
                if (drafts.any { it.parsed.provider == BnplProvider.UBII }) {
                    runCatching { settings.setUbiiEnabled(true) }
                }
                _debts.value = emptyList()
                _needsDetail.value = false
                _message.value = null
            } catch (error: Exception) {
                _message.value = error.message ?: "No se pudo importar la deuda."
            } finally {
                _busy.value = false
            }
        }
    }

    fun undo() {
        val results = _imported.value
        if (results.isEmpty()) return
        viewModelScope.launch {
            results.forEach { runCatching { importer.undo(it) } }
            _imported.value = emptyList()
        }
    }
}
