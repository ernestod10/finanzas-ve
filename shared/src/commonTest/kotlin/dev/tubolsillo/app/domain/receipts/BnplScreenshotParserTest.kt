@file:OptIn(kotlin.time.ExperimentalTime::class)

package dev.tubolsillo.app.domain.receipts

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BnplScreenshotParserTest {

    private val zone = TimeZone.of("America/Caracas")
    private val now = day(2026, 12, 7)
    private val dayMs = 86_400_000L

    private fun day(year: Int, month: Int, day: Int): Long =
        LocalDate(year, month, day).atStartOfDayIn(zone).toEpochMilliseconds()

    // OCR real (tesseract) de una captura de Cashea: título corto, total y
    // pendiente en la misma línea y una cuota ya pagada.
    private val casheaDetail = """
        Tu compra en Miniso
        = Compra con QR
        MiNi Orden #252213531 ©)
        Comprado el 23 de noviembre
        ${'$'}87.82 para terminar de pagar tu compra
        Precio total ${'$'}105.38 >
        Cargar factura
        Tu plan de pagos
        Plan 6 cuotas
        Inicial + 6 cuotas cada 14 dias
        O 23 de Nov ${'$'}0.00
        Inicial
        (${'$'}) Adelantar
        (?) Necesito ayuda
    """.trimIndent()

    private val casheaWithInitial = """
        Tu compra en Hacienda
        Santa Teresa
        a Compra con QR
        santdlerest Orden 4245623558 Y)
        Comprado el 13 de noviembre
        ${'$'}16.00 para terminar de pagar tu compra
        Precio total ${'$'}80.00 >
        Cargar factura
        Tu plan de pagos
        Plan 3 cuotas
        Inicial + 3 cuotas cada 14 días
        O 13 de Nov Aprobado ${'$'}32.00 >
        Inicial
        (${'$'}) Adelantar
        (?) Necesito ayuda
    """.trimIndent()

    private val casheaHistory = """
        Historial de compras
        ES Por pager © Pagadas ® Canceladas
        on Compra con QR Total
        Miniso ${'$'}105.38 ?
        23 de noviembre
        = Compra con QR Total
        Hacienda Santa Teresa ${'$'}80.00 ?
        13 de noviembre
    """.trimIndent()

    private val ubiiReal = """
        < Ubii credito personal
        Saldo disponible 5,40 Bs
        CREDITOS PENDIENTES
        ©) Pagar todas las cuotas
        2» Supermercado
        TO ${'$'}20,00 A
        Próxima cuota: 23 dic
        e Cuota 1 Pagado ${'$'}10,70
        O Cuota 2 23 dic ${'$'}8,53
        Abonar > Pagos parciales
        Farmacia
        % ${'$'}25,00 v
        Próxima cuota: 24 dic
        Farmacia
        % ${'$'}55,00 v
        Próxima cuota: 26 dic
        © Créditos finalizados :
    """.trimIndent()

    private val ubiiCollapsed = """
        Ubi credito personal
        CRÉDITOS PENDIENTES
        Supermercado
        Próxima cuota: 23 dic
        ${'$'}20,00
        Créditos finalizados
    """.trimIndent()

    @Test
    fun `cashea detalle real deriva cinco cuotas con una ya pagada`() {
        val result = BnplScreenshotParser.parse(casheaDetail, BnplProvider.CASHEA, now, zone)
        assertEquals(1, result.debts.size)
        val debt = result.debts.first()

        assertEquals(BnplProvider.CASHEA, debt.provider)
        assertEquals("Miniso", debt.merchant)
        assertEquals(10538L, debt.totalMinor)
        assertEquals("USD", debt.currencyCode)
        assertEquals(day(2026, 11, 23), debt.occurredAt)
        assertEquals(false, debt.needsDetail)

        assertEquals(5, debt.pendingInstallments.size)
        assertEquals(8782L, debt.pendingInstallments.sumOf { it.amountMinor })
        assertEquals(
            listOf(1756L, 1756L, 1756L, 1756L, 1758L),
            debt.pendingInstallments.map { it.amountMinor },
        )
        // La cuota pagada corre el primer vencimiento: compra + 28 días.
        assertEquals(
            day(2026, 11, 23) + 28L * dayMs,
            debt.pendingInstallments.first().dueAtMillis,
        )
        assertEquals(
            day(2026, 11, 23) + 84L * dayMs,
            debt.pendingInstallments.last().dueAtMillis,
        )
    }

    @Test
    fun `cashea real une el titulo partido y detecta la inicial aprobada`() {
        val result = BnplScreenshotParser.parse(casheaWithInitial, BnplProvider.CASHEA, now, zone)
        val debt = assertNotNull(result.debts.firstOrNull())

        assertEquals("Hacienda Santa Teresa", debt.merchant)
        assertEquals(8000L, debt.totalMinor)
        assertEquals(day(2026, 11, 13), debt.occurredAt)
        // Financiado 4800 / 3 = 1600: queda una sola cuota a compra + 42 días.
        assertEquals(1, debt.pendingInstallments.size)
        assertEquals(1600L, debt.pendingInstallments.first().amountMinor)
        assertEquals(
            day(2026, 11, 13) + 42L * dayMs,
            debt.pendingInstallments.first().dueAtMillis,
        )
    }

    @Test
    fun `cashea historial no importa y pide abrir el detalle`() {
        val result = BnplScreenshotParser.parse(casheaHistory, BnplProvider.CASHEA, now, zone)

        assertTrue(result.debts.isEmpty())
        assertEquals("Abre el detalle de cada compra y sube esa captura.", result.message)
    }

    @Test
    fun `ubii real toma el total de arriba y limpia los prefijos del comercio`() {
        val result = BnplScreenshotParser.parse(ubiiReal, BnplProvider.UBII, now, zone)

        assertEquals(3, result.debts.size)

        val supermercado = result.debts[0]
        assertEquals("Supermercado", supermercado.merchant)
        assertEquals(2000L, supermercado.totalMinor)
        assertEquals("USD", supermercado.currencyCode)
        assertEquals(1, supermercado.pendingInstallments.size)
        assertEquals(853L, supermercado.pendingInstallments.first().amountMinor)
        assertEquals(day(2026, 12, 23), supermercado.pendingInstallments.first().dueAtMillis)

        assertEquals("Farmacia", result.debts[1].merchant)
        assertEquals(2500L, result.debts[1].totalMinor)
        assertEquals(1, result.debts[1].pendingInstallments.size)
        assertEquals(2500L, result.debts[1].pendingInstallments.first().amountMinor)
        assertEquals(day(2026, 12, 24), result.debts[1].pendingInstallments.first().dueAtMillis)

        assertEquals("Farmacia", result.debts[2].merchant)
        assertEquals(5500L, result.debts[2].totalMinor)
        assertEquals(1, result.debts[2].pendingInstallments.size)
        assertEquals(5500L, result.debts[2].pendingInstallments.first().amountMinor)
        assertEquals(day(2026, 12, 26), result.debts[2].pendingInstallments.first().dueAtMillis)
    }

    @Test
    fun `cashea con filas de cuotas completas usa sus fechas y montos`() {
        val result = BnplScreenshotParser.parse(
            """
            Tu compra en Miniso
            Comprado el 23 de noviembre
            ${'$'}60.00 para terminar de pagar tu compra
            Precio total
            ${'$'}100.00
            Plan 3 cuotas
            7 de dic ${'$'}20.00
            21 de dic ${'$'}20.00
            4 de ene ${'$'}20.00
            """.trimIndent(),
            BnplProvider.CASHEA,
            now,
            zone,
        )
        val debt = assertNotNull(result.debts.firstOrNull())
        assertEquals(3, debt.pendingInstallments.size)
        assertEquals(day(2026, 12, 7), debt.pendingInstallments[0].dueAtMillis)
        assertEquals(day(2026, 12, 21), debt.pendingInstallments[1].dueAtMillis)
        assertEquals(day(2027, 1, 4), debt.pendingInstallments[2].dueAtMillis)
        assertEquals(6000L, debt.pendingInstallments.sumOf { it.amountMinor })
    }

    @Test
    fun `ubii colapsado deja una cuota pendiente por el total`() {
        val result = BnplScreenshotParser.parse(ubiiCollapsed, BnplProvider.UBII, now, zone)

        val debt = assertNotNull(result.debts.firstOrNull())
        assertEquals("Supermercado", debt.merchant)
        assertEquals(2000L, debt.totalMinor)
        assertEquals(1, debt.pendingInstallments.size)
        assertEquals(2000L, debt.pendingInstallments.first().amountMinor)
        assertEquals(day(2026, 12, 23), debt.pendingInstallments.first().dueAtMillis)
    }

    @Test
    fun `la proxima cuota que ya paso usa el ano siguiente`() {
        val result = BnplScreenshotParser.parse(
            ubiiCollapsed.replace("23 dic", "23 nov"),
            BnplProvider.UBII,
            now,
            zone,
        )
        val debt = assertNotNull(result.debts.firstOrNull())
        assertEquals(day(2027, 11, 23), debt.pendingInstallments.first().dueAtMillis)
    }

    @Test
    fun `la fecha de compra futura retrocede al ano anterior`() {
        val earlyYear = day(2026, 1, 5)
        val result = BnplScreenshotParser.parse(casheaDetail, BnplProvider.CASHEA, earlyYear, zone)
        val debt = assertNotNull(result.debts.firstOrNull())
        // 23 de noviembre de 2026 todavía no ocurrió: es la compra de 2025.
        assertEquals(day(2025, 11, 23), debt.occurredAt)
    }

    @Test
    fun `lee montos con coma de miles y coma decimal`() {
        val result = BnplScreenshotParser.parse(
            """
            Tu compra en Tienda
            Comprado el 23 de noviembre
            ${'$'}1.000,00 para terminar de pagar tu compra
            Precio total
            ${'$'}1.234,56
            Plan 3 cuotas
            """.trimIndent(),
            BnplProvider.CASHEA,
            now,
            zone,
        )
        val debt = assertNotNull(result.debts.firstOrNull())
        assertEquals(123456L, debt.totalMinor)
        assertEquals(100000L, debt.pendingInstallments.sumOf { it.amountMinor })
    }

    @Test
    fun `un credito de ubii en bolivares queda en VES`() {
        val result = BnplScreenshotParser.parse(
            """
            Ubi credito personal
            Farmacia
            Próxima cuota: 23 dic
            Bs 1.234,56
            Créditos finalizados
            """.trimIndent(),
            BnplProvider.UBII,
            now,
            zone,
        )
        val debt = assertNotNull(result.debts.firstOrNull())
        assertEquals("VES", debt.currencyCode)
        assertEquals(123456L, debt.totalMinor)
        assertEquals(123456L, debt.pendingInstallments.first().amountMinor)
    }

    @Test
    fun `texto basura no lanza y devuelve un motivo`() {
        val cashea = BnplScreenshotParser.parse("hola mundo", BnplProvider.CASHEA, now, zone)
        assertTrue(cashea.debts.isEmpty())
        assertNotNull(cashea.message)

        val ubii = BnplScreenshotParser.parse("cualquier cosa", BnplProvider.UBII, now, zone)
        assertTrue(ubii.debts.isEmpty())
        assertNotNull(ubii.message)

        val empty = BnplScreenshotParser.parse("", BnplProvider.UBII, now, zone)
        assertTrue(empty.debts.isEmpty())
        assertNotNull(empty.message)
    }

    // OCR de ML Kit en el teléfono: la columna derecha (el total) queda al
    // final del texto, lejos de "Precio total".
    @Test
    fun `cashea con el total al final del ocr lo encuentra igual`() {
        val raw = """
            Tu compra en Hacienda
            Santa Teresa
            EUNDADA EN 1796
            Santadleresa
            HACIENDA
            Compra con QR
            Orden #245623558
            Comprado el 13 de noviembre
            ${'$'}16.00 para terminar de pagar tu compra
            Precio total
            Cargar factura
            Tu plan de pagos
            Plan 3 cuotas
            Inicial + 3 cuotas cada 14 días
            Inicial
            13 de Nov
            Aprobado ${'$'}32.00 >
            P Adelantar
            ${'$'}80.00 )
            Necesito ayuda
        """.trimIndent()
        val result = BnplScreenshotParser.parse(raw, BnplProvider.CASHEA, now, zone)
        val debt = assertNotNull(result.debts.firstOrNull(), result.message)
        assertEquals("Hacienda Santa Teresa", debt.merchant)
        assertEquals(8_000L, debt.totalMinor)
        assertEquals(1, debt.pendingInstallments.size)
        assertEquals(1_600L, debt.pendingInstallments.single().amountMinor)
        assertEquals(day(2026, 12, 25), debt.pendingInstallments.single().dueAtMillis)
        assertEquals(day(2026, 11, 13), debt.occurredAt)
    }
}
