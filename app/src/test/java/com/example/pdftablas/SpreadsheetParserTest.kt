package com.example.pdftablas

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SpreadsheetParserTest {
    private val header = "Nro LPN;Codigo;Codigo Alternativo;Descrip Artíc;Un Empac;Und x Caja\n"

    private fun stream(text: String) = ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8))

    private fun cell(ref: String, type: String, value: String) =
        "<c r=\"$ref\" t=\"$type\"><v>$value</v></c>"

    private fun entry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun assertRejected(csv: String, expectedLpn: String? = null, messagePart: String) {
        try {
            SpreadsheetParser.parseCsv(stream(csv), expectedLpn)
            fail("Se aceptó un CSV inválido")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message, expected.message!!.contains(messagePart))
        }
    }

    @Test
    fun groupsRepeatedProductsAndKeepsLeadingZeros() {
        val csv = header +
            "LPN1;=\"1234567890123\";=\"00000000123\";\"Descripción; uno\";4;2\n" +
            "LPN1;=\"9876543210987\";=\"00000000456\";Otro;3;2\n" +
            "LPN1;=\"1234567890123\";=\"00000000123\";\"Descripción; uno\";8;2.0\n"
        val result = SpreadsheetParser.parseCsv(stream(csv))
        assertEquals(2, result.rows.size)
        assertEquals("LPN1", result.lpn)
        assertEquals("7.5", result.totalBoxes)
        assertEquals("[00000000123, 1234567890123, Descripción; uno, 6.000 (2), 12]", result.rows[0].toString())
        assertEquals("1.500 (2)", result.rows[1][3])
    }

    @Test
    fun roundsBoxesToThreeDecimals() {
        val result = SpreadsheetParser.parseCsv(stream(header + "LPN1;123;456;Producto;2;3\n"))
        assertEquals("0.667 (3)", result.rows[0][3])
    }

    @Test
    fun acceptsRequestedLpnIgnoringCase() {
        val result = SpreadsheetParser.parseCsv(stream(header + "LPN1;123;456;Producto;2;3\n"), "lpn1")
        assertEquals(1, result.rows.size)
    }

    @Test
    fun rejectsDifferentLpn() {
        assertRejected(
            header + "LPN1;123;456;Producto;2;3\nLPN2;789;456;Otro;2;3\n",
            "LPN1",
            "LPN solicitado",
        )
    }

    @Test
    fun rejectsZeroBoxSize() {
        assertRejected(header + "LPN1;123;456;Producto;4;0\n", messagePart = "cantidad")
    }

    @Test
    fun rejectsConflictingProductDetails() {
        assertRejected(
            header + "LPN1;123;456;Producto;4;2\nLPN1;123;789;Producto;4;2\n",
            messagePart = "123",
        )
    }

    @Test
    fun rejectsDifferentBoxSizes() {
        assertRejected(
            header + "LPN1;123;456;Producto;4;2\nLPN1;123;456;Producto;8;4\n",
            messagePart = "Und x Caja",
        )
    }

    @Test
    fun rejectsMissingColumns() {
        assertRejected("A;B\n1;2\n", messagePart = "Faltan columnas")
    }

    @Test
    fun detectsCommaSeparatorAndStyleColumn() {
        val csv = "Nro LPN,Codigo,Codigo Alternativo,Descrip Artic,Un Empac,Und x Caja,Estilo\n" +
            "L1,10,20,Prod,4,2,E1\n"
        val result = SpreadsheetParser.parseCsv(stream(csv))
        assertEquals(
            listOf("Codigo Alternativo", "Codigo", "Estilo", "Descripcion", "Nro Cajas", "Nro Unids"),
            result.headers,
        )
        assertEquals("[20, 10, E1, Prod, 2.000 (2), 4]", result.rows[0].toString())
    }

    @Test
    fun parsesXlsxWithSharedStringsAndZeroPaddedFormat() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entry(
                zip, "xl/workbook.xml",
                "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
                    "<sheets><sheet name=\"Datos\" r:id=\"rId1\"/></sheets></workbook>",
            )
            entry(
                zip, "xl/_rels/workbook.xml.rels",
                "<Relationships><Relationship Id=\"rId1\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" " +
                    "Target=\"worksheets/sheet1.xml\"/></Relationships>",
            )
            entry(
                zip, "xl/styles.xml",
                "<styleSheet><numFmts><numFmt numFmtId=\"164\" formatCode=\"000000\"/></numFmts>" +
                    "<cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"164\"/></cellXfs></styleSheet>",
            )
            entry(
                zip, "xl/sharedStrings.xml",
                "<sst><si><t>Nro LPN</t></si><si><t>Codigo</t></si>" +
                    "<si><t>Codigo Alternativo</t></si><si><t>Descrip Artíc</t></si>" +
                    "<si><t>Un Empac</t></si><si><t>Und x Caja</t></si><si><t>LPN1</t></si>" +
                    "<si><r><t>Producto </t></r><r><t>uno</t></r></si></sst>",
            )
            entry(
                zip, "xl/worksheets/sheet1.xml",
                "<worksheet><sheetData><row>" +
                    cell("A1", "s", "0") + cell("B1", "s", "1") + cell("C1", "s", "2") +
                    cell("D1", "s", "3") + cell("E1", "s", "4") + cell("F1", "s", "5") +
                    "</row><row>" + cell("A2", "s", "6") + cell("B2", "n", "1234567890123") +
                    "<c r=\"C2\" s=\"1\"><v>123</v></c>" + cell("D2", "s", "7") +
                    cell("E2", "n", "4") + cell("F2", "n", "2") + "</row><row>" +
                    cell("A3", "s", "6") + cell("B3", "n", "1234567890123") +
                    "<c r=\"C3\" s=\"1\"><v>123</v></c>" + cell("D3", "s", "7") +
                    cell("E3", "n", "8") + cell("F3", "n", "2") + "</row></sheetData></worksheet>",
            )
        }
        val result = SpreadsheetParser.parseXlsx(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(1, result.rows.size)
        assertEquals("[000123, 1234567890123, Producto uno, 6.000 (2), 12]", result.rows[0].toString())
    }
}
