package com.example.pdftablas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvExportTest {
    @Test
    fun exportsCodesAsTextAndAddsPriceTotal() {
        val table = PdfTable(
            name = "Lista.pdf",
            headers = listOf("Codigo", "Codigo Alternativo", "Descripcion", "Precios"),
            rows = mutableListOf(
                listOf("001234567890123", "00042", "Caja", "16,92"),
                listOf("20126015", "00007", "Otro", "62,00"),
            ),
        )

        val csv = CsvExport.build(table).removePrefix("\uFEFF")

        assertTrue(csv.contains("'001234567890123;'00042;Caja;16,92\r\n"))
        assertTrue(csv.contains("'20126015;'00007;Otro;62,00\r\n"))
        assertTrue(csv.contains("TOTAL:;;;78,92\r\n"))
    }

    @Test
    fun labelsPartialValuationTotalInCsv() {
        val table = PdfTable(
            name = "Lista.pdf",
            headers = listOf("Codigo", "Precios"),
            rows = mutableListOf(listOf("001", "S/ 10.00")),
            pricesTotal = "S/ 10.00*",
        )

        val csv = CsvExport.build(table).removePrefix("\uFEFF")
        assertTrue(csv.contains("TOTAL PARCIAL:;10,00\\r\\n"))
    }


    @Test
    fun exportsOnlySelectedRowsAndRecalculatesTheirPriceTotal() {
        val table = PdfTable(
            name = "Lista.pdf",
            headers = listOf("Codigo", "Descripcion", "Precios"),
            rows = mutableListOf(
                listOf("001", "Primero", "10,00"),
                listOf("002", "Segundo", "25,50"),
                listOf("003", "Tercero", "4,50"),
            ),
            pricesTotal = "S/ 40.00",
        )

        val csv = CsvExport.build(table, listOf(0, 2)).removePrefix("\uFEFF")

        assertTrue(csv.contains("'001;Primero;10,00\\r\\n"))
        assertTrue(csv.contains("'003;Tercero;4,50\\r\\n"))
        assertTrue(!csv.contains("'002;Segundo"))
        assertTrue(csv.contains("TOTAL:;;14,50\\r\\n"))
    }

    @Test
    fun formatsInternationalPricesAndEscapesCsvValues() {
        assertEquals("1234,50", CsvExport.plainPrice("S/ 1,234.50"))
        assertEquals("1234,50", CsvExport.plainPrice("S/ 1.234,50"))
        assertEquals("\"Caja; \"\"grande\"\"\"", CsvExport.escape("Caja; \"grande\""))
    }
}
