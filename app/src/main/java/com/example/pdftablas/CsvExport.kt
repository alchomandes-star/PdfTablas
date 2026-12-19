package com.example.pdftablas

/** Exporta la tabla completa a CSV compatible con Excel en español. */
internal object CsvExport {
    private const val BOM = "\uFEFF"
    private const val NEW_LINE = "\r\n"
    private const val DELIMITER = ";"
    private val TEXT_CODE_HEADERS = setOf("Codigo", "Codigo Alternativo", "Estilo")

    /** Exporta todas las filas y columnas, sin aplicar filtros visuales. */
    fun build(table: PdfTable): String {
        val pricesColumn = table.headers.indexOf("Precios")
        val out = StringBuilder(BOM)
        out.append(table.headers.joinToString(DELIMITER) { escape(it) }).append(NEW_LINE)

        for (row in table.rows) {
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

        // El total se guarda como una fila independiente, no solo en el encabezado visual.
        val total = table.pricesTotal
        if (pricesColumn >= 0 && !total.isNullOrBlank()) {
            val totalRow = MutableList(table.headers.size) { "" }
            if (totalRow.isNotEmpty()) totalRow[0] = "TOTAL:"
            totalRow[pricesColumn] = plainPrice(total)
            out.append(totalRow.joinToString(DELIMITER) { escape(it) }).append(NEW_LINE)
        }
        return out.toString()
    }

    /**
     * El apóstrofo inicial hace que Excel trate códigos numéricos como texto:
     * conserva ceros iniciales y evita notación científica/pérdida de precisión.
     */
    private fun asExcelText(value: String): String =
        if (value.isNotEmpty() && value.first() != '\'' ) "'$value" else value

    /** «S/ 1,234.50» -> «1234,50», usando coma decimal para Excel en español. */
    fun plainPrice(value: String): String =
        value.trim()
            .removePrefix("S/")
            .trim()
            .replace(",", "")
            .replace('.', ',')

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
