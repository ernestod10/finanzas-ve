package dev.tubolsillo.app.data.source.csv

import dev.tubolsillo.app.core.csv.CsvParser
import dev.tubolsillo.app.core.time.DateParser
import dev.tubolsillo.app.domain.ai.CsvColumnMapping
import kotlinx.datetime.TimeZone

/**
 * Traduce el mapeo de columnas que propone la IA a un [CsvTemplate] del
 * importador. Todo es puro para poder probarlo sin modelo ni archivos.
 */
object CsvMappingTemplates {

    /** Delimitadores que se prueban; la coma gana un empate de una columna. */
    private val CANDIDATES = listOf(',', ';', '\t')

    /**
     * Elige el delimitador que más columnas produce en la línea de encabezado.
     * Si ninguno separa, devuelve la coma (el default del importador).
     */
    fun detectDelimiter(headerLine: String): Char {
        var best = ','
        var bestCount = 1
        for (delimiter in CANDIDATES) {
            val columns = CsvParser.readAll(headerLine, delimiter).firstOrNull()?.size ?: 0
            if (columns > bestCount) {
                best = delimiter
                bestCount = columns
            }
        }
        return best
    }

    /**
     * Patrones candidatos, en orden de preferencia. Los estados de cuenta
     * venezolanos usan dd/MM/yyyy, y ante una fecha ambigua (05/03/2026) gana
     * esa lectura por ir primero.
     */
    private val DATE_PATTERNS = listOf(
        "dd/MM/yyyy",
        "dd-MM-yyyy",
        "dd.MM.yyyy",
        "yyyy-MM-dd",
        "yyyy/MM/dd",
        "dd/MM/yyyy HH:mm",
        "dd/MM/yyyy HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "dd/MM/yy",
        "MM/dd/yyyy",
    )

    /**
     * Deduce el patrón de fecha a partir de los valores de la columna. Devuelve
     * el primer candidato que parsea todas las muestras no vacías. Si ya son
     * ISO o epoch (DateParser las resuelve sin patrón), devuelve null. Sin
     * muestras, también null.
     */
    fun inferDatePattern(samples: List<String>, zone: TimeZone): String? {
        val values = samples.map { it.trim() }.filter { it.isNotEmpty() }
        if (values.isEmpty()) return null
        if (values.all { DateParser.parse(it, null, zone) != null }) return null
        return DATE_PATTERNS.firstOrNull { pattern ->
            values.all { DateParser.parse(it, pattern, zone) != null }
        }
    }

    /**
     * Construye el template a partir del mapeo del modelo. `null` si el mapeo
     * no tiene fecha y monto (o débito/crédito), es decir, si no es usable.
     * El patrón de fecha sale de las muestras cuando se conoce; el resto de
     * los datos sale del archivo o de la cuenta destino.
     */
    fun templateFromMapping(
        mapping: CsvColumnMapping,
        displayName: String,
        delimiter: Char,
        defaultCurrency: String,
        datePattern: String? = CsvPresets.GENERIC.datePattern,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): CsvTemplate? {
        if (!mapping.isUsable) return null
        val columnMap = mutableMapOf<CsvField, Int>()
        mapping.date?.let { columnMap[CsvField.DATE] = it }
        mapping.description?.let { columnMap[CsvField.DESCRIPTION] = it }
        mapping.amount?.let { columnMap[CsvField.AMOUNT] = it }
        mapping.debit?.let { columnMap[CsvField.OUTFLOW] = it }
        mapping.credit?.let { columnMap[CsvField.INFLOW] = it }
        return CsvTemplate(
            id = AI_TEMPLATE_ID,
            displayName = displayName,
            delimiter = delimiter,
            skipLines = 1,
            columnMap = columnMap,
            datePattern = datePattern,
            timeZone = timeZone,
            defaultCurrency = defaultCurrency,
            institution = null,
            hasBalanceColumn = false,
        )
    }

    const val AI_TEMPLATE_ID = "ai_detected"
}
