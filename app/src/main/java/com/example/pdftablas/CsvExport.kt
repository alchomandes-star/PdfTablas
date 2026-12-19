package com.example.pdftablas

import java.math.BigDecimal
import java.math.RoundingMode

/** Exporta la tabla completa a CSV compatible con Excel en español. */
internal object CsvExport {
    private const val BOM = "\uFEFF"
    private const val NEW_LINE = "\r\n"
    private const val DELIMITER = ";"
    private val TEXT_CODE_HEADERS = setOf("Codigo", "Codigo Alternativo", "Estilo")

    /** Exporta todas las columnas y las filas indicadas; por defecto exporta la tabla completa. */
    fun build(table: PdfTable, rowIndices: List<Int> = table.rows.indices.toList()): String {
        val pricesColumn = table.headers.indexOf("Precios")
        val selectedRows = rowIndices.filter { it in table.rows.indices }
        val out = StringBuilder(BOM)
        out.append(table.headers.joinToString(DELIMITER) { escape(it) }).append(NEW_LINE)

        for (rowIndex in selectedRows) {
            val row = table.rows[rowIndex]
            out.append(
                table.headers.indices.joinToString(DELIMITER) { column ->
                    val header = table.headers[column]
                    val raw = row.getOrElse(column) { "" }
                    val value = when {
                        header in TEXT_CODE_HEADERS -> asExcelText(raw)
                        column == pricesColumn -> plainPrice(raw)
                        else -> raw
                    }
                    escape(value)
                }
            ).append(NEW_LINE)
        }

        if (pricesColumn >= 0) {
            val reportedTotal = table.pricesTotal?.takeIf { it.isNotBlank() }
            val isPartial = reportedTotal?.trim()?.endsWith("*") == true
            val isWholeTable = selectedRows.size == table.rows.size &&
                selectedRows.toSet() == table.rows.indices.toSet()
            val total = (if (isWholeTable) reportedTotal else null)
                ?: calculateTotal(selectedRows.mapNotNull { table.rows[it].getOrNull(pricesColumn) })
            if (!total.isNullOrBlank()) {
                val totalRow = MutableList(table.headers.size) { "" }
                if (totalRow.isNotEmpty()) totalRow[0] = if (isPartial) "TOTAL PARCIAL:" else "TOTAL:"
                totalRow[pricesColumn] = plainPrice(total)
                out.append(totalRow.joinToString(DELIMITER) { escape(it) }).append(NEW_LINE)
            }
        }
        return out.toString()
    }

    /** Excel interpreta el apóstrofo inicial como prefijo de texto y conserva ceros y dígitos. */
    private fun asExcelText(value: String): String =
        if (value.isNotEmpty() && !value.startsWith("'")) "'$value" else value

    /** Convierte importes con formato peruano o internacional a decimal con coma. */
    fun plainPrice(value: String): String {
        val clean = value.trim().removePrefix("S/").trim().replace(" ", "")
            .removeSuffix("*")
        if (clean.isEmpty()) return ""
        val normalized = when {
            clean.contains(',') && clean.contains('.') -> {
                if (clean.lastIndexOf('.') > clean.lastIndexOf(',')) clean.replace(",", "")
                else clean.replace(".", "").replace(',', '.')
            }
            clean.contains(',') -> clean.replace(',', '.')
            else -> clean
        }
        return normalized.toBigDecimalOrNull()
            ?.setScale(2, RoundingMode.HALF_UP)
            ?.toPlainString()
            ?.replace('.', ',')
            ?: value.trim()
    }

    private fun calculateTotal(values: List<String>): String? {
        val parsed = values.mapNotNull { parsePrice(it) }
        if (parsed.isEmpty()) return null
        return parsed.fold(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP)
            .toPlainString()
            .replace('.', ',')
    }

    private fun parsePrice(value: String): BigDecimal? {
        val clean = value.trim().removePrefix("S/").trim().replace(" ", "")
            .removeSuffix("*")
        if (clean.isEmpty()) return null
        val normalized = when {
            clean.contains(',') && clean.contains('.') -> {
                if (clean.lastIndexOf('.') > clean.lastIndexOf(',')) clean.replace(",", "")
                else clean.replace(".", "").replace(',', '.')
            }
            clean.contains(',') -> clean.replace(',', '.')
            else -> clean
        }
        return normalized.toBigDecimalOrNull()
    }

    fun escape(value: String): String =
        if (value.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    fun fileName(table: PdfTable): String {
        val base = (table.cartonNumber ?: table.name)
            .replace(Regex("\\.(pdf|csv|xlsx?)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifEmpty { "tabla" }
        return "$base.csv"
    }
}
