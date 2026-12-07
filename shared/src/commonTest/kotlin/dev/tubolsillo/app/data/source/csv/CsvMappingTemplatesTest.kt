package dev.tubolsillo.app.data.source.csv

import dev.tubolsillo.app.domain.ai.CsvColumnMapping
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CsvMappingTemplatesTest {

    private val zone = TimeZone.of("America/Caracas")

    @Test
    fun `detecta punto y coma`() {
        assertEquals(';', CsvMappingTemplates.detectDelimiter("Fecha;Descripción;Monto"))
    }

    @Test
    fun `detecta coma`() {
        assertEquals(',', CsvMappingTemplates.detectDelimiter("Fecha,Descripción,Monto"))
    }

    @Test
    fun `detecta tabulador`() {
        assertEquals('\t', CsvMappingTemplates.detectDelimiter("Fecha\tDescripción\tMonto"))
    }

    @Test
    fun `sin separadores usa coma por defecto`() {
        assertEquals(',', CsvMappingTemplates.detectDelimiter("Fecha"))
    }

    @Test
    fun `mapea monto unico`() {
        val template = CsvMappingTemplates.templateFromMapping(
            mapping = CsvColumnMapping(date = 0, description = 1, amount = 2),
            displayName = "Detectado con IA",
            delimiter = ';',
            defaultCurrency = "USD",
        )
        assertNotNull(template)
        assertEquals(0, template.columnMap[CsvField.DATE])
        assertEquals(1, template.columnMap[CsvField.DESCRIPTION])
        assertEquals(2, template.columnMap[CsvField.AMOUNT])
        assertNull(template.columnMap[CsvField.INFLOW])
        assertNull(template.columnMap[CsvField.OUTFLOW])
        assertEquals(1, template.skipLines)
        assertEquals(';', template.delimiter)
        assertEquals("USD", template.defaultCurrency)
        assertEquals(CsvPresets.GENERIC.datePattern, template.datePattern)
    }

    @Test
    fun `mapea debito y credito separados`() {
        val template = CsvMappingTemplates.templateFromMapping(
            mapping = CsvColumnMapping(date = 0, description = 1, debit = 2, credit = 3),
            displayName = "Detectado con IA",
            delimiter = ',',
            defaultCurrency = "VES",
        )
        assertNotNull(template)
        assertEquals(2, template.columnMap[CsvField.OUTFLOW])
        assertEquals(3, template.columnMap[CsvField.INFLOW])
        assertNull(template.columnMap[CsvField.AMOUNT])
    }

    @Test
    fun `sin fecha o monto no es usable`() {
        assertNull(
            CsvMappingTemplates.templateFromMapping(
                mapping = CsvColumnMapping(date = 0),
                displayName = "Detectado con IA",
                delimiter = ',',
                defaultCurrency = "VES",
            )
        )
        assertNull(
            CsvMappingTemplates.templateFromMapping(
                mapping = CsvColumnMapping(amount = 2),
                displayName = "Detectado con IA",
                delimiter = ',',
                defaultCurrency = "VES",
            )
        )
    }

    @Test
    fun `infiere dd barra MM barra yyyy`() {
        assertEquals(
            "dd/MM/yyyy",
            CsvMappingTemplates.inferDatePattern(listOf("15/08/2026", "01/12/2026"), zone),
        )
    }

    @Test
    fun `infiere fecha con hora`() {
        assertEquals(
            "dd/MM/yyyy HH:mm",
            CsvMappingTemplates.inferDatePattern(listOf("15/08/2026 10:30", "01/12/2026 08:05"), zone),
        )
    }

    @Test
    fun `ISO parseada sin patron devuelve null`() {
        assertNull(
            CsvMappingTemplates.inferDatePattern(
                listOf("2026-08-15T10:30:00", "2026-12-01T08:05:00"),
                zone,
            )
        )
    }

    @Test
    fun `MM barra dd cuando el dia supera 12 en segunda posicion`() {
        assertEquals(
            "MM/dd/yyyy",
            CsvMappingTemplates.inferDatePattern(listOf("03/25/2026", "01/31/2026"), zone),
        )
    }

    @Test
    fun `sin fechas reconocibles devuelve null`() {
        assertNull(CsvMappingTemplates.inferDatePattern(listOf("no-es-fecha", "otra"), zone))
        assertNull(CsvMappingTemplates.inferDatePattern(emptyList(), zone))
    }
}
