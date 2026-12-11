package com.example.pdftablas

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

internal object SpreadsheetParser {
    val HEADERS: List<String> = listOf(
        "Codigo Alternativo", "Codigo", "Descripcion", "Nro Cajas", "Nro Unids",
    )
    private val HEADERS_WITH_STYLE: List<String> = listOf(
        "Codigo Alternativo", "Codigo", "Estilo", "Descripcion", "Nro Cajas", "Nro Unids",
    )
    private const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private val DIACRITICS = Regex("\\p{M}+")
    private val WHITESPACE = Regex("\\s+")
    private val LINE_BREAK = Regex("\\r?\\n")
    private val ZERO_FORMAT = Regex("0+")
    private val WORKSHEET_ENTRY = Regex("xl/worksheets/[^/]+\\.xml")

    class Result(
        val lpn: String?,
        totalBoxes: BigDecimal,
        val headers: List<String>,
        val rows: List<List<String>>,
    ) {
        val totalBoxes: String = number(totalBoxes)
    }

    private class Product(
        val code: String,
        val alt: String,
        val description: String,
        var style: String,
        val boxSize: BigDecimal,
    ) {
        var boxes: BigDecimal = BigDecimal.ZERO
        var units: BigDecimal = BigDecimal.ZERO
    }

    @JvmStatic
    @Throws(Exception::class)
    fun parseCsv(input: InputStream, expectedLpn: String? = null): Result {
        val rows = readCsv(
            InputStreamReader(
                input,
                StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT),
            ),
        )
        return convert(listOf(rows), expectedLpn)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun parseXlsx(input: InputStream): Result {
        val entries = HashMap<String, ByteArray>()
        var total = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name != "xl/sharedStrings.xml" &&
                    name != "xl/styles.xml" &&
                    name != "xl/workbook.xml" &&
                    name != "xl/_rels/workbook.xml.rels" &&
                    !WORKSHEET_ENTRY.matches(name)
                ) continue
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count == -1) break
                    total += count
                    if (bytes.size() + count > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        throw IOException("El Excel es demasiado grande.")
                    }
                    bytes.write(buffer, 0, count)
                }
                if (entries.put(name, bytes.toByteArray()) != null) {
                    throw IOException("El Excel contiene archivos duplicados.")
                }
            }
        }
        val shared = readSharedStrings(entries["xl/sharedStrings.xml"])
        val zeroFormats = readZeroFormats(entries["xl/styles.xml"])
        val sheetNames = sheetNames(entries)
        if (sheetNames.isEmpty()) throw IOException("El archivo no contiene hojas Excel.")
        val sheets = sheetNames.map { readSheet(entries[it]!!, shared, zeroFormats) }
        return convert(sheets, null)
    }

    private fun sheetNames(entries: Map<String, ByteArray>): List<String> {
        val workbook = entries["xl/workbook.xml"]
        val relations = entries["xl/_rels/workbook.xml.rels"]
        if (workbook == null || relations == null) throw IOException("El Excel no es válido.")
        val targets = HashMap<String, String>()
        xml(relations, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String?, name: String?, attrs: Attributes) {
                if (name != "Relationship") return
                val type = attrs.getValue("Type")
                var target = attrs.getValue("Target")
                if (type != null && type.endsWith("/worksheet") && target != null &&
                    "External" != attrs.getValue("TargetMode")
                ) {
                    target = if (target.startsWith("/")) target.substring(1) else "xl/$target"
                    targets[attrs.getValue("Id")] = target
                }
            }
        })
        val result = ArrayList<String>()
        xml(workbook, object : DefaultHandler() {
            override fun startElement(uri: String?, local: String?, name: String?, attrs: Attributes) {
                if (name != "sheet") return
                val target = targets[attrs.getValue("r:id")] ?: return
                if (!entries.containsKey(target)) throw SAXException("No se encontró una hoja del Excel.")
                result.add(target)
            }
        })
        return result
    }

    private fun convert(sheets: List<List<List<String>>>, expectedLpn: String?): Result {
        val products = LinkedHashMap<String, Product>()
        var lpn: String? = null
        var total = BigDecimal.ZERO
        var foundHeader = false
        var hasStyle = false
        for (sheet in sheets) {
            var columns: IntArray? = null
            for (row in sheet) {
                val candidate = headerColumns(row)
                if (candidate != null) {
                    columns = candidate
                    foundHeader = true
                    if (columns[6] >= 0) hasStyle = true
                    continue
                }
                if (columns == null || row.isEmpty()) continue
                val rowLpn = value(row, columns[0])
                val code = value(row, columns[1])
                val alt = value(row, columns[2])
                val description = value(row, columns[3])
                val units = value(row, columns[4])
                val perBox = value(row, columns[5])
                val style = value(row, columns[6])
                if (rowLpn.isEmpty() && code.isEmpty() && alt.isEmpty() &&
                    description.isEmpty() && units.isEmpty() && perBox.isEmpty() && style.isEmpty()
                ) continue
                if (rowLpn.isEmpty() || code.isEmpty() || units.isEmpty() || perBox.isEmpty()) {
                    throw IllegalArgumentException("Hay una fila incompleta en la tabla importada.")
                }
                if (expectedLpn != null && !expectedLpn.equals(rowLpn, ignoreCase = true)) {
                    throw IllegalArgumentException("El CSV recibido no corresponde al LPN solicitado.")
                }
                val unitsNumber = decimal(units)
                val boxSize = decimal(perBox)
                if (unitsNumber.signum() < 0 || boxSize.signum() <= 0) {
                    throw IllegalArgumentException("Las unidades o la cantidad por caja no son válidas.")
                }
                val boxes = unitsNumber.divide(boxSize, 6, RoundingMode.HALF_UP).stripTrailingZeros()
                total = total.add(boxes)
                if (lpn == null) lpn = rowLpn
                var product = products[code]
                if (product == null) {
                    product = Product(code, alt, description, style, boxSize)
                    products[code] = product
                } else if (product.alt != alt || product.description != description) {
                    throw IllegalArgumentException(
                        "El código $code tiene distintos códigos alternativos o descripciones.",
                    )
                } else if (product.boxSize.compareTo(boxSize) != 0) {
                    throw IllegalArgumentException(
                        "El código $code tiene distintos valores de Und x Caja.",
                    )
                } else if (product.style.isNotEmpty() && style.isNotEmpty() && product.style != style) {
                    throw IllegalArgumentException("El código $code tiene distintos estilos.")
                }
                if (product.style.isEmpty()) product.style = style
                product.boxes = product.boxes.add(boxes)
                product.units = product.units.add(unitsNumber)
            }
        }
        if (!foundHeader) throw IllegalArgumentException(
            "Faltan columnas requeridas: Nro LPN, Codigo, Codigo Alternativo, Descrip Artíc, Un Empac y Und x Caja.",
        )
        if (products.isEmpty()) throw IllegalArgumentException("No encontré filas de productos.")
        val output = ArrayList<List<String>>()
        for (product in products.values) {
            val units = number(product.units)
            val boxes = product.boxes.setScale(3, RoundingMode.HALF_UP).toPlainString() +
                " (" + number(product.boxSize) + ")"
            if (hasStyle) {
                output.add(listOf(product.alt, product.code, product.style, product.description, boxes, units))
            } else {
                output.add(listOf(product.alt, product.code, product.description, boxes, units))
            }
        }
        return Result(lpn, total, if (hasStyle) HEADERS_WITH_STYLE else HEADERS, output)
    }

    private fun decimal(value: String): BigDecimal {
        try {
            return BigDecimal(value.trim().replace(',', '.'))
        } catch (error: NumberFormatException) {
            throw IllegalArgumentException("Cantidad inválida: $value", error)
        }
    }

    private fun number(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    private fun value(row: List<String>, column: Int): String {
        if (column < 0 || column >= row.size) return ""
        return row[column].trim()
    }

    private fun headerColumns(row: List<String>): IntArray? {
        val columns = intArrayOf(-1, -1, -1, -1, -1, -1, -1)
        for (i in row.indices) {
            val header = Normalizer.normalize(row[i], Normalizer.Form.NFD)
                .replace(DIACRITICS, "").replace('\uFEFF', ' ')
                .trim().lowercase(Locale.ROOT).replace(WHITESPACE, " ")
            when (header) {
                "nro lpn" -> columns[0] = i
                "codigo" -> columns[1] = i
                "codigo alternativo" -> columns[2] = i
                "descrip artic", "descripcion" -> columns[3] = i
                "un empac" -> columns[4] = i
                "und x caja" -> columns[5] = i
                "estilo" -> columns[6] = i
            }
        }
        for (i in 0 until 6) if (columns[i] < 0) return null
        return columns
    }

    private fun readCsv(reader: Reader): List<List<String>> {
        val text = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val count = reader.read(buffer)
            if (count == -1) break
            if (text.length + count > MAX_ENTRY_BYTES) throw IOException("El CSV es demasiado grande.")
            text.append(buffer, 0, count)
        }
        val firstLine = text.toString().split(LINE_BREAK, 2)[0]
        var semicolons = 0
        var commas = 0
        for (ch in firstLine) {
            if (ch == ';') semicolons++
            if (ch == ',') commas++
        }
        val separator = if (semicolons >= commas) ';' else ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"' && quoted) {
                if (i + 1 < text.length && text[i + 1] == '"') {
                    cell.append('"')
                    i++
                } else quoted = false
            } else if (c == '"' && (cell.isEmpty() || cell.toString() == "=")) {
                if (cell.toString() == "=") cell.setLength(0)
                quoted = true
            } else if (!quoted && (c == separator || c == '\n' || c == '\r')) {
                row.add(cell.toString())
                cell.setLength(0)
                if (c != separator) {
                    rows.add(row)
                    row = ArrayList()
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                }
            } else cell.append(c)
            i++
        }
        if (quoted) throw IOException("El CSV contiene comillas sin cerrar.")
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows
    }

    private fun xml(bytes: ByteArray, handler: DefaultHandler) {
        if (String(bytes, StandardCharsets.UTF_8).contains("<!DOCTYPE") ||
            String(bytes, StandardCharsets.UTF_16LE).contains("<!DOCTYPE") ||
            String(bytes, StandardCharsets.UTF_16BE).contains("<!DOCTYPE")
        ) {
            throw IOException("El Excel contiene una declaración XML no admitida.")
        }
        val factory = SAXParserFactory.newInstance()
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
    }

    private fun readSharedStrings(bytes: ByteArray?): List<String> {
        val strings = ArrayList<String>()
        if (bytes == null) return strings
        xml(bytes, object : DefaultHandler() {
            var item: StringBuilder? = null
            var inText = false
            override fun startElement(uri: String?, local: String?, name: String?, attrs: Attributes) {
                if (name == "si") item = StringBuilder()
                if (name == "t" && item != null) inText = true
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) item!!.append(ch, start, length)
            }

            override fun endElement(uri: String?, local: String?, name: String?) {
                if (name == "t") inText = false
                if (name == "si") {
                    strings.add(item.toString())
                    item = null
                }
            }
        })
        return strings
    }

    private fun readZeroFormats(bytes: ByteArray?): List<Int> {
        val formats = ArrayList<Int>()
        if (bytes == null) return formats
        xml(bytes, object : DefaultHandler() {
            val custom = HashMap<String, Int>()
            var inCellXfs = false
            override fun startElement(uri: String?, local: String?, name: String?, attrs: Attributes) {
                if (name == "numFmt") {
                    val format = attrs.getValue("formatCode")
                    if (format != null && ZERO_FORMAT.matches(format)) {
                        custom[attrs.getValue("numFmtId")] = format.length
                    }
                }
                if (name == "cellXfs") inCellXfs = true
                if (inCellXfs && name == "xf") {
                    val zeros = custom[attrs.getValue("numFmtId")]
                    formats.add(zeros ?: 0)
                }
            }

            override fun endElement(uri: String?, local: String?, name: String?) {
                if (name == "cellXfs") inCellXfs = false
            }
        })
        return formats
    }

    private fun readSheet(bytes: ByteArray, shared: List<String>, formats: List<Int>): List<List<String>> {
        val rows = ArrayList<List<String>>()
        xml(bytes, object : DefaultHandler() {
            var row: ArrayList<String>? = null
            var type: String? = null
            var style: String? = null
            var column = 0
            var value: StringBuilder? = null
            var collecting = false
            var hasValue = false
            var hasFormula = false

            override fun startElement(uri: String?, local: String?, name: String?, attrs: Attributes) {
                if (name == "row") row = ArrayList()
                if (name == "c" && row != null) {
                    val ref = attrs.getValue("r")
                    column = 0
                    if (ref == null) column = row!!.size
                    else {
                        var i = 0
                        while (i < ref.length && Character.isLetter(ref[i])) {
                            column = column * 26 + (Character.toUpperCase(ref[i]) - 'A') + 1
                            i++
                        }
                        column--
                    }
                    if (column < 0 || column > 16383) throw SAXException("Columna Excel inválida.")
                    type = attrs.getValue("t")
                    style = attrs.getValue("s")
                    value = StringBuilder()
                    hasValue = false
                    hasFormula = false
                }
                if (value != null && name == "f") hasFormula = true
                if (value != null && (name == "v" || (name == "t" && "inlineStr" == type))) {
                    collecting = true
                    hasValue = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (collecting) value!!.append(ch, start, length)
            }

            override fun endElement(uri: String?, local: String?, name: String?) {
                if (name == "v" || name == "t") collecting = false
                val current = row
                if (name == "c" && current != null) {
                    var result = value.toString()
                    try {
                        if (hasFormula && !hasValue) throw IllegalArgumentException("Fórmula sin resultado guardado")
                        if ("s" == type && hasValue) result = shared[Integer.parseInt(result)]
                        else if ("e" == type) throw IllegalArgumentException("Celda con error de fórmula")
                        else if ((type == null || "n" == type) && result.isNotEmpty()) {
                            val numeric = BigDecimal(result)
                            result = number(numeric)
                            val styleIndex = style?.let { Integer.parseInt(it) } ?: -1
                            val zeros = if (styleIndex >= 0 && styleIndex < formats.size) formats[styleIndex] else 0
                            if (numeric.signum() >= 0 && numeric.stripTrailingZeros().scale() <= 0 &&
                                zeros > result.length
                            ) {
                                result = "0".repeat(zeros - result.length) + result
                            }
                        }
                    } catch (error: RuntimeException) {
                        throw SAXException("No se pudo leer una celda Excel.", error)
                    }
                    while (current.size <= column) current.add("")
                    current[column] = result
                    value = null
                }
                if (name == "row" && current != null) {
                    rows.add(current)
                    row = null
                }
            }
        })
        return rows
    }
}
