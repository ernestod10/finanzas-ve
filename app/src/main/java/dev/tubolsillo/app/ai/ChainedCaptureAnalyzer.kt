package dev.tubolsillo.app.ai

import dev.tubolsillo.app.domain.ai.AiEngine
import dev.tubolsillo.app.domain.ai.AnalyzerAvailability
import dev.tubolsillo.app.domain.ai.CaptureAnalyzer
import dev.tubolsillo.app.domain.ai.CaptureReading
import dev.tubolsillo.app.domain.ai.CsvColumnMapping
import dev.tubolsillo.app.domain.ai.SearchFilter
import kotlinx.coroutines.CancellationException

/**
 * Elige quién responde: Gemini Nano si el dispositivo lo tiene, si no el
 * modelo `.task` que importó el usuario. Si no hay ninguno, la app sigue
 * funcionando sin las funciones asistidas.
 *
 * Cualquier falla de un motor (incluidos `Error` nativos, que no son
 * `Exception`) se traduce a "sin resultado" para que la pantalla no quede
 * cargando; solo se propaga la cancelación de la corrutina.
 */
class ChainedCaptureAnalyzer(
    private val nano: CaptureAnalyzer,
    private val local: CaptureAnalyzer,
) : CaptureAnalyzer {

    private suspend fun availabilityOf(analyzer: CaptureAnalyzer): AnalyzerAvailability =
        try {
            analyzer.availability()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            android.util.Log.w("ChainedAnalyzer", "availability falló", t)
            AnalyzerAvailability.UNAVAILABLE
        }

    private suspend fun active(): CaptureAnalyzer =
        if (availabilityOf(nano) == AnalyzerAvailability.AVAILABLE) nano else local

    private suspend fun <T> safe(fallback: T, block: suspend () -> T): T =
        try {
            block()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            android.util.Log.w("ChainedAnalyzer", "operación del analizador falló", t)
            fallback
        }

    override suspend fun availability(): AnalyzerAvailability {
        val nanoState = availabilityOf(nano)
        if (nanoState == AnalyzerAvailability.AVAILABLE) return AnalyzerAvailability.AVAILABLE
        return availabilityOf(local)
    }

    override suspend fun statusDetail(): String? = safe<String?>(null) {
        val nanoState = availabilityOf(nano)
        if (nanoState == AnalyzerAvailability.AVAILABLE) {
            "Gemini Nano (" + (nano.statusDetail() ?: "AICore") + ")"
        } else {
            "Sin Nano (" + nanoState + "). " + (local.statusDetail() ?: "")
        }
    }

    override suspend fun ensureModel(onProgress: (Long, Long) -> Unit): Boolean =
        safe(false) {
            when (availabilityOf(nano)) {
                AnalyzerAvailability.AVAILABLE -> true
                AnalyzerAvailability.DOWNLOADABLE -> nano.ensureModel(onProgress)
                else -> local.ensureModel(onProgress)
            }
        }

    override suspend fun analyze(rawText: String, categories: List<String>): CaptureReading? =
        safe<CaptureReading?>(null) { active().analyze(rawText, categories) }

    override suspend fun interpretEntry(text: String): CaptureReading? =
        safe<CaptureReading?>(null) { active().interpretEntry(text) }

    override suspend fun summarize(instructions: String): String? =
        safe<String?>(null) { active().summarize(instructions) }

    override suspend fun parseSearch(text: String, categories: List<String>): SearchFilter? =
        safe<SearchFilter?>(null) { active().parseSearch(text, categories) }

    override suspend fun mapCsvColumns(
        header: List<String>,
        sampleRows: List<String>,
    ): CsvColumnMapping? =
        safe<CsvColumnMapping?>(null) { active().mapCsvColumns(header, sampleRows) }

    override suspend fun classifyBatch(
        descriptions: List<String>,
        categories: List<String>,
    ): List<String?> =
        safe<List<String?>>(List(descriptions.size) { null }) {
            active().classifyBatch(descriptions, categories)
        }

    override suspend fun engine(): AiEngine = safe(AiEngine.NONE) {
        when {
            availabilityOf(nano) == AnalyzerAvailability.AVAILABLE -> AiEngine.NANO
            availabilityOf(local) == AnalyzerAvailability.AVAILABLE -> AiEngine.LOCAL
            else -> AiEngine.NONE
        }
    }
}
