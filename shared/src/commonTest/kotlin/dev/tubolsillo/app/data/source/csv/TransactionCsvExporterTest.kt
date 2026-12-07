@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.data.source.csv

import dev.tubolsillo.app.core.csv.CsvParser
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TransactionCsvExporterTest {

    private val zone = TimeZone.of("America/Caracas")

    private fun tx(
        id: Long = 1,
        occurredAt: Long = 0,
        amountMinor: Long = -1250,
        currency: String = "VES",
        description: String = "Compra",
        categoryId: Long? = null,
        source: String = "MANUAL",
        usdEquivalentMinor: Long? = null,
    ) = TransactionEntity(
        id = id,
        accountId = 1,
        occurredAt = occurredAt,
        amountMinor = amountMinor,
        currency = currency,
        description = description,
        category = "MERCHANT",
        status = "CONFIRMED",
        source = source,
        usdEquivalentMinor = usdEquivalentMinor,
        categoryId = categoryId,
    )

    private fun row(
        tx: TransactionEntity,
        tags: List<TagEntity> = emptyList(),
        splits: List<TransactionSplitEntity> = emptyList(),
    ) = TransactionWithTags(transaction = tx, tags = tags, splits = splits)

    private fun rows(csv: String): List<List<String>> =
        CsvParser.readAll(csv.removePrefix("\uFEFF"), ';')

    @Test
    fun `incluye BOM y encabezados`() {
        val csv = TransactionCsvExporter.export(emptyList(), emptyMap(), emptyMap(), zone)
        assertTrue(csv.startsWith("\uFEFF"))
        val parsed = rows(csv)
        assertEquals(
            listOf(
                "Fecha", "Cuenta", "Descripción", "Categoría", "Etiquetas",
                "Moneda", "Monto", "Monto USD", "Fuente",
            ),
            parsed[0],
        )
        assertEquals(1, parsed.size)
    }

    @Test
    fun `fecha local con formato`() {
        val epoch = LocalDateTime(2026, 8, 15, 10, 30).toInstant(zone).toEpochMilliseconds()
        val csv = TransactionCsvExporter.export(
            transactions = listOf(row(tx(occurredAt = epoch))),
            accountNames = mapOf(1L to "Banco"),
            categoryNames = emptyMap(),
            zone = zone,
        )
        assertEquals("2026-08-15 10:30", rows(csv)[1][0])
    }

    @Test
    fun `escapa punto y coma comillas y saltos`() {
        val description = "Cafe; \"Central\"\r\nsegunda linea"
        val csv = TransactionCsvExporter.export(
            transactions = listOf(row(tx(description = description))),
            accountNames = emptyMap(),
            categoryNames = emptyMap(),
            zone = zone,
        )
        assertTrue(csv.contains("\"Cafe; \"\"Central\"\"\r\nsegunda linea\""))
        assertEquals(description, rows(csv)[1][2])
    }

    @Test
    fun `signo negativo para egresos y positivo sin signo`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(tx(id = 1, amountMinor = -1250, currency = "VES")),
                row(tx(id = 2, amountMinor = 1000, currency = "VES")),
            ),
            accountNames = emptyMap(),
            categoryNames = emptyMap(),
            zone = zone,
        )
        val parsed = rows(csv)
        assertEquals("-12.50", parsed[1][6])
        assertEquals("10.00", parsed[2][6])
    }

    @Test
    fun `monto USD vacio cuando no hay equivalente`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(tx(id = 1, usdEquivalentMinor = null)),
                row(tx(id = 2, usdEquivalentMinor = -234)),
            ),
            accountNames = emptyMap(),
            categoryNames = emptyMap(),
            zone = zone,
        )
        val parsed = rows(csv)
        assertEquals("", parsed[1][7])
        assertEquals("-2.34", parsed[2][7])
    }

    @Test
    fun `decimales segun la moneda`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(tx(id = 1, amountMinor = 1234, currency = "VES")),
                row(tx(id = 2, amountMinor = 123456789, currency = "BTC")),
                row(tx(id = 3, amountMinor = -5, currency = "BTC")),
            ),
            accountNames = emptyMap(),
            categoryNames = emptyMap(),
            zone = zone,
        )
        val parsed = rows(csv)
        assertEquals("12.34", parsed[1][6])
        assertEquals("1.23456789", parsed[2][6])
        assertEquals("-0.00000005", parsed[3][6])
    }

    @Test
    fun `neutraliza formulas en columnas de texto`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(
                    tx = tx(
                        description = "=HYPERLINK(\"http://ejemplo\")",
                        categoryId = 7L,
                    ),
                    tags = listOf(TagEntity(1, "@cmd")),
                ),
            ),
            accountNames = mapOf(1L to "=SUM(A1)"),
            categoryNames = mapOf(7L to "+Peligro"),
            zone = zone,
        )
        val parsed = rows(csv)
        assertEquals("'=SUM(A1)", parsed[1][1])
        assertEquals("'=HYPERLINK(\"http://ejemplo\")", parsed[1][2])
        assertEquals("'+Peligro", parsed[1][3])
        assertEquals("'@cmd", parsed[1][4])
        assertEquals("-12.50", parsed[1][6])
    }

    @Test
    fun `resume los splits en la columna categoria`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(
                    tx = tx(categoryId = 7L),
                    splits = listOf(
                        TransactionSplitEntity(txId = 1, categoryId = 7L, amountMinor = 1250),
                        TransactionSplitEntity(txId = 1, categoryId = 8L, amountMinor = 300),
                    ),
                ),
            ),
            accountNames = emptyMap(),
            categoryNames = mapOf(7L to "Comida", 8L to "Mascotas"),
            zone = zone,
        )
        assertEquals("Repartido: Comida 12.50; Mascotas 3.00", rows(csv)[1][3])
    }

    @Test
    fun `sin categoria de presupuesto usa el nombre de la categoria del movimiento`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(row(tx(categoryId = null))),
            accountNames = emptyMap(),
            categoryNames = emptyMap(),
            zone = zone,
        )
        assertEquals("Comercio", rows(csv)[1][3])
    }

    @Test
    fun `resuelve cuenta categoria etiquetas y fuente`() {
        val csv = TransactionCsvExporter.export(
            transactions = listOf(
                row(
                    tx = tx(categoryId = 7L, source = "PORTAL"),
                    tags = listOf(TagEntity(1, "Comida"), TagEntity(2, "Semana")),
                ),
            ),
            accountNames = mapOf(1L to "Banco Mercantil"),
            categoryNames = mapOf(7L to "Restaurantes"),
            zone = zone,
        )
        val parsed = rows(csv)
        assertEquals("Banco Mercantil", parsed[1][1])
        assertEquals("Compra", parsed[1][2])
        assertEquals("Restaurantes", parsed[1][3])
        assertEquals("Comida, Semana", parsed[1][4])
        assertEquals("VES", parsed[1][5])
        assertEquals("Portal", parsed[1][8])
    }
}
