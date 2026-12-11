package com.example.pdftablas

import android.app.Activity
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class PositionedGlyph(val x: Float, val y: Float, val width: Float, val text: String)
internal data class TextLine(val y: Float, val glyphs: MutableList<PositionedGlyph> = mutableListOf())

/**
 * Texto de una línea junto con el glifo de origen de cada carácter
 * (null = espacio insertado). Permite saber en qué X cae cada trozo de texto.
 */
internal class LineText(val line: TextLine, val text: String, private val sources: List<PositionedGlyph?>) {
    fun xRange(start: Int, endExclusive: Int): ClosedFloatingPointRange<Float>? {
        var lo = Float.POSITIVE_INFINITY
        var hi = Float.NEGATIVE_INFINITY
        for (i in start until endExclusive) {
            val glyph = sources[i] ?: continue
            lo = min(lo, glyph.x)
            hi = max(hi, glyph.x + glyph.width)
        }
        return if (lo <= hi) lo..hi else null
    }
}

/** Una palabra con su posición. */
internal data class Token(val text: String, val left: Float, val right: Float, val y: Float) {
    val center: Float get() = (left + right) / 2
}

/** Límites verticales entre columnas: x < boundaries[0] → columna 0, etc. */
internal class ColumnLayout(private val boundaries: List<Float>) {
    fun columnOf(x: Float): Int {
        var index = 0
        while (index < boundaries.size && x >= boundaries[index]) index++
        return index
    }

    companion object {
        fun of(boundaries: List<Float>): ColumnLayout? =
            if (boundaries.zipWithNext().all { (a, b) -> a < b }) ColumnLayout(boundaries) else null
    }
}

/** Aprende dónde empieza y termina cada columna a partir de las filas bien leídas. */
private class ColumnStats(private val size: Int) {
    private val left = FloatArray(size) { Float.POSITIVE_INFINITY }
    private val right = FloatArray(size) { Float.NEGATIVE_INFINITY }
    private var rows = 0

    fun add(ranges: List<ClosedFloatingPointRange<Float>>) {
        ranges.forEachIndexed { i, range ->
            left[i] = min(left[i], range.start)
            right[i] = max(right[i], range.endInclusive)
        }
        rows++
    }

    fun layout(): ColumnLayout? {
        if (rows == 0) return null
        return ColumnLayout.of((0 until size - 1).map { (right[it] + left[it + 1]) / 2 })
    }
}

/**
 * Collects positioned characters rather than flattening PDF text into one
 * string. Packing-list columns are separated by their horizontal coordinates.
 */
internal class PositionedTextStripper : PDFTextStripper() {
    val glyphs = mutableListOf<PositionedGlyph>()

    init {
        sortByPosition = true
    }

    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
        for (position in textPositions) {
            val value = position.unicode ?: continue
            if (value.isNotEmpty()) {
                glyphs += PositionedGlyph(
                    position.xDirAdj, position.yDirAdj,
                    position.widthDirAdj, value,
                )
            }
        }
    }
}

internal object PackingListParser {
    private const val COLUMNS = 7

    /** Cantidad: "7.000", "1,332.000", "7.000 (12)". */
    private const val QTY = "\\d[\\d,.]*(?:\\s*\\(\\s*[\\d.,]+\\s*\\))?"
    private val quantityPattern = Regex("^$QTY$")
    private val codePattern = Regex("^\\d{10,14}$")
    private val codeStart = Regex("^\\d{10,14}(?: |$)")

    /**
     * Fila completa en una sola línea: código, código alternativo, estilo,
     * descripción (texto libre) y 3 cantidades al final. Se lee por estructura,
     * no por huecos, así una descripción pegada a "Nro Cajas" no rompe la fila.
     * Si en tus PDFs el código alternativo o el estilo pueden tener letras,
     * cambia los dos (\\d{6,14}) por (\\S+).
     */
    private val rowPattern = Regex("^(\\d{10,14}) (\\d{6,14}) (\\d{6,14}) (.+?) ($QTY) ($QTY) ($QTY)$")

    private val cartonNumberPattern = Regex("\\b[A-Z]{1,4}\\d{8,}\\b", RegexOption.IGNORE_CASE)
    private val boxesLabel = Regex("\\bNro\\.?\\s*Cajas\\b", RegexOption.IGNORE_CASE)
    private val unitsLabel = Regex("\\bNro\\.?\\s*(?:Unds|Unidades)\\b", RegexOption.IGNORE_CASE)
    private val sameLineValue = Regex("^\\s*:?\\s*(\\d[\\d,]*(?:\\.\\d+)?)")
    private val amountToken = Regex("^\\d[\\d,]*(?:\\.\\d+)?$")
    private val leadingAmount = Regex("^\\d[\\d,]*(?:\\.\\d+)?")

    private const val LINE_TOLERANCE = 2.5f
    private const val SPACE_GAP = 1.8f
    private const val MAX_CELL_SPAN = 30f
    /** Distancia máxima entre dos líneas seguidas de una misma celda. */
    private const val MAX_LINE_STEP = 14f
    private const val HEADER_BAND = 12f
    private const val HEADER_GAP = 8f
    private const val LABEL_VALUE_MAX_GAP = 30f
    private const val LABEL_VALUE_MAX_DX = 40f

    private class HeaderInfo(val layout: ColumnLayout, val top: Float, val bottom: Float)

    fun parse(activity: Activity, uri: Uri, displayName: String): PdfTable {
        val result = PdfTable(displayName)
        var expectedUnits: String? = null
        val stats = ColumnStats(COLUMNS)
        var headerLayout: ColumnLayout? = null
        val unread = mutableListOf<String>()

        val input = activity.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("No se pudo abrir $displayName")
        input.use { stream ->
            PDDocument.load(stream).use { document ->
                val stripper = PositionedTextStripper()
                for (pageIndex in 0 until document.numberOfPages) {
                    stripper.startPage = pageIndex + 1
                    stripper.endPage = pageIndex + 1
                    stripper.glyphs.clear()
                    stripper.getText(document)
                    val lines = groupLines(stripper.glyphs.toList()).map(::buildLineText)

                    // La cabecera puede estar partida en 2 líneas ("Nro Paquet" / "es").
                    val header = findHeader(lines)
                    if (header != null) headerLayout = header.layout
                    val totalsAbove = header?.top ?: Float.POSITIVE_INFINITY

                    if (result.cartonNumber == null) {
                        result.cartonNumber = extractCartonNumber(lines)
                    }
                    if (result.cartonBoxes == null) {
                        result.cartonBoxes = extractLabeledNumber(lines, boxesLabel, totalsAbove)
                    }
                    if (expectedUnits == null) {
                        expectedUnits = extractLabeledNumber(lines, unitsLabel, totalsAbove)
                    }
                    // Las columnas aprendidas se conservan entre páginas: la página 2
                    // puede no repetir la cabecera.
                    result.rows += extractRows(lines, header?.bottom, stats, headerLayout, unread)
                }
            }
        }
        result.parseWarning = buildWarning(result, expectedUnits, unread)
        if (result.rows.isEmpty()) {
            throw IllegalArgumentException(
                "No encontré filas de productos con 7 columnas en $displayName. " +
                    "Comprueba que sea un packing list con texto seleccionable.",
            )
        }
        return result
    }

    // ---------------------------------------------------------------- filas

    private fun extractRows(
        lines: List<LineText>,
        headerBottom: Float?,
        stats: ColumnStats,
        headerLayout: ColumnLayout?,
        unread: MutableList<String>,
    ): List<List<String>> {
        val found = mutableListOf<Pair<Float, List<String>>>()
        val used = mutableSetOf<LineText>()
        val failed = mutableListOf<LineText>()

        // 1) Filas que caben en una sola línea.
        for (lineText in lines) {
            if (!codeStart.containsMatchIn(lineText.text)) continue
            val match = rowPattern.matchEntire(lineText.text)
            if (match == null) {
                failed += lineText
                continue
            }
            val ranges = (1..COLUMNS).map { group ->
                val range = match.groups[group]!!.range
                lineText.xRange(range.first, range.last + 1)
            }
            if (ranges.all { it != null }) stats.add(ranges.filterNotNull())
            found += lineText.line.y to (1..COLUMNS).map { match.groupValues[it] }
            used += lineText
        }

        // 2) Filas con celdas repartidas en varias líneas (ej. "111.000" arriba
        //    y "(12)" abajo). Se usan las columnas aprendidas de las filas buenas;
        //    si no hay ninguna, las de la cabecera.
        if (failed.isNotEmpty()) {
            val layout = stats.layout() ?: headerLayout
            if (layout == null) {
                failed.forEach { unread += firstWord(it) }
            } else {
                found += rescueSplitRows(lines, failed, used, layout, headerBottom, unread)
            }
        }
        return found.sortedBy { it.first }.map { it.second }
    }

    private fun rescueSplitRows(
        lines: List<LineText>,
        failed: List<LineText>,
        used: Set<LineText>,
        layout: ColumnLayout,
        headerBottom: Float?,
        unread: MutableList<String>,
    ): List<Pair<Float, List<String>>> {
        val codeLines = lines.filter { codeStart.containsMatchIn(it.text) }.sortedBy { it.line.y }
        val loose = lines.filter {
            it !in used && it !in codeLines && it.text.isNotEmpty() &&
                (headerBottom == null || it.line.y > headerBottom)
        }
        val result = mutableListOf<Pair<Float, List<String>>>()
        for (codeLine in failed) {
            val y = codeLine.line.y
            // El código va centrado verticalmente en su fila: las líneas sueltas
            // pertenecen a la fila cuyo código esté más cerca.
            val previous = codeLines.lastOrNull { it.line.y < y }
            val next = codeLines.firstOrNull { it.line.y > y }
            val top = previous?.let { (it.line.y + y) / 2 } ?: Float.NEGATIVE_INFINITY
            val bottom = next?.let { (it.line.y + y) / 2 } ?: Float.POSITIVE_INFINITY
            val band = contiguousBand(codeLine, loose.filter {
                it.line.y > top && it.line.y < bottom && abs(it.line.y - y) <= MAX_CELL_SPAN
            })

            // Se asignan palabras completas (no letras sueltas) por su centro:
            // un número más ancho de lo normal no se parte entre dos columnas.
            val columns = List(COLUMNS) { mutableListOf<Token>() }
            for (lineText in band) {
                for (token in tokens(lineText)) {
                    columns[layout.columnOf(token.center)] += token
                }
            }
            val fields = columns.map { cell ->
                cell.sortedWith(compareBy<Token> { it.y }.thenBy { it.left })
                    .joinToString(" ") { it.text }
            }
            if (codePattern.matches(fields[0]) &&
                fields[4].matches(quantityPattern) &&
                fields[5].matches(quantityPattern) &&
                fields[6].matches(quantityPattern)
            ) {
                result += y to fields
            } else {
                unread += firstWord(codeLine)
            }
        }
        return result
    }

    /**
     * Solo acepta líneas pegadas a la fila: de una en una hacia arriba y hacia
     * abajo, parando en el primer salto mayor que una línea normal. Así un pie
     * de página o un total que esté cerca de la última fila no se mezcla con ella.
     */
    private fun contiguousBand(codeLine: LineText, candidates: List<LineText>): List<LineText> {
        val band = mutableListOf(codeLine)
        var edge = codeLine.line.y
        for (line in candidates.filter { it.line.y > codeLine.line.y }.sortedBy { it.line.y }) {
            if (line.line.y - edge > MAX_LINE_STEP) break
            band += line
            edge = line.line.y
        }
        edge = codeLine.line.y
        for (line in candidates.filter { it.line.y < codeLine.line.y }.sortedByDescending { it.line.y }) {
            if (edge - line.line.y > MAX_LINE_STEP) break
            band += line
            edge = line.line.y
        }
        return band
    }

    // ------------------------------------------------------------- cabecera

    /**
     * Busca la cabecera de la tabla aunque esté partida en varias líneas:
     * junta las líneas sin dígitos alrededor de "Codigo ... Descripcion" y
     * agrupa por solapamiento horizontal, así "Nro Paquet" + "es" quedan juntas.
     */
    private fun findHeader(lines: List<LineText>): HeaderInfo? {
        val anchor = lines.firstOrNull {
            val normalized = normalizeSearchText(it.text)
            normalized.contains("codigo") && normalized.contains("descripcion")
        } ?: return null
        val band = lines.filter {
            abs(it.line.y - anchor.line.y) <= HEADER_BAND && it.text.none(Char::isDigit)
        }
        val glyphs = band.flatMap { it.line.glyphs }.filter { it.text.isNotBlank() }.sortedBy { it.x }
        val clusters = mutableListOf<MutableList<PositionedGlyph>>()
        var right = Float.NEGATIVE_INFINITY
        for (glyph in glyphs) {
            if (clusters.isEmpty() || glyph.x - right > HEADER_GAP) {
                clusters += mutableListOf(glyph)
                right = glyph.x + glyph.width
            } else {
                clusters.last() += glyph
                right = max(right, glyph.x + glyph.width)
            }
        }
        if (clusters.size != COLUMNS) return null
        if (!normalizeSearchText(cellText(clusters[0])).startsWith("codigo")) return null
        val boundaries = (0 until COLUMNS - 1).map { i ->
            (clusters[i].maxOf { it.x + it.width } + clusters[i + 1].minOf { it.x }) / 2
        }
        val layout = ColumnLayout.of(boundaries) ?: return null
        return HeaderInfo(
            layout,
            top = band.minOf { it.line.y } - LINE_TOLERANCE,
            bottom = band.maxOf { it.line.y } + LINE_TOLERANCE,
        )
    }

    // -------------------------------------------------------- datos sueltos

    private fun extractCartonNumber(lines: List<LineText>): String? {
        val cartonLine = lines.firstOrNull {
            normalizeSearchText(it.text).contains("carton")
        } ?: return null
        return lines
            .filter { abs(it.line.y - cartonLine.line.y) <= 32f }
            .sortedBy { abs(it.line.y - cartonLine.line.y) }
            .firstNotNullOfOrNull { cartonNumberPattern.find(it.text)?.value }
            ?.uppercase(Locale.ROOT)
    }

    /**
     * Lee un valor del encabezado: primero "Nro Cajas: 191" en la misma línea;
     * si no, el número que está justo debajo de la etiqueta (como en
     * "Nro Cajas  Nro Paquetes  Nro Unds" / "191.000  191.000  2268.000").
     * Solo mira por encima de la cabecera de la tabla, para no confundir el
     * total con la primera fila.
     */
    private fun extractLabeledNumber(lines: List<LineText>, label: Regex, aboveY: Float): String? {
        for ((index, lineText) in lines.withIndex()) {
            if (lineText.line.y >= aboveY) break
            val match = label.find(lineText.text) ?: continue
            val after = lineText.text.substring(match.range.last + 1)
            sameLineValue.find(after)?.let { return it.groupValues[1] }

            val labelRange = lineText.xRange(match.range.first, match.range.last + 1) ?: continue
            val center = (labelRange.start + labelRange.endInclusive) / 2
            val below = lines.drop(index + 1).takeWhile {
                it.line.y - lineText.line.y <= LABEL_VALUE_MAX_GAP && it.line.y < aboveY
            }
            for (candidate in below) {
                val token = tokens(candidate)
                    .filter { amountToken.matches(it.text) }
                    .minByOrNull { abs(it.center - center) } ?: continue
                if (abs(token.center - center) <= LABEL_VALUE_MAX_DX) return token.text
            }
        }
        return null
    }

    // ------------------------------------------------------------ validación

    private fun buildWarning(table: PdfTable, expectedUnits: String?, unread: List<String>): String? {
        val warnings = mutableListOf<String>()
        if (unread.isNotEmpty()) {
            warnings += "No pude leer las filas con código ${unread.joinToString(", ")}."
        }
        table.cartonBoxes?.let(::amount)?.let { expected ->
            val sum = table.rows.sumOf { BoxQuantity.parse(it[4]) ?: BigDecimal.ZERO }
            if (sum.compareTo(expected) != 0) {
                warnings += "La suma de Nro Cajas de las filas (${plain(sum)}) no coincide con " +
                    "el encabezado (${table.cartonBoxes})."
            }
        }
        expectedUnits?.let(::amount)?.let { expected ->
            val sum = table.rows.sumOf { amount(it[6]) ?: BigDecimal.ZERO }
            if (sum.compareTo(expected) != 0) {
                warnings += "La suma de Nro Unds de las filas (${plain(sum)}) no coincide con " +
                    "el encabezado ($expectedUnits)."
            }
        }
        if (warnings.isEmpty()) return null
        return "Aviso: " + warnings.joinToString(" ") + " Puede faltar alguna fila."
    }

    /** "1,332.000 (12)" → 1332.000 */
    private fun amount(text: String): BigDecimal? =
        leadingAmount.find(text.trim())?.value?.replace(",", "")?.toBigDecimalOrNull()

    private fun plain(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    // ---------------------------------------------------------- utilidades

    private fun groupLines(characters: List<PositionedGlyph>): List<TextLine> {
        val lines = mutableListOf<TextLine>()
        for (glyph in characters.sortedWith(compareBy<PositionedGlyph> { it.y }.thenBy { it.x })) {
            val line = lines.lastOrNull()?.takeIf { abs(it.y - glyph.y) <= LINE_TOLERANCE }
                ?: TextLine(glyph.y).also(lines::add)
            line.glyphs += glyph
        }
        return lines
    }

    private fun buildLineText(line: TextLine): LineText {
        val text = StringBuilder()
        val sources = mutableListOf<PositionedGlyph?>()
        fun space() {
            if (text.isNotEmpty() && text.last() != ' ') {
                text.append(' ')
                sources += null
            }
        }
        var previousEnd = Float.NEGATIVE_INFINITY
        for (glyph in line.glyphs.sortedBy { it.x }) {
            if (glyph.text.isBlank()) {
                space()
                continue
            }
            if (glyph.x - previousEnd > SPACE_GAP) space()
            for (char in glyph.text) {
                if (char.isWhitespace()) space() else {
                    text.append(char)
                    sources += glyph
                }
            }
            previousEnd = glyph.x + glyph.width
        }
        while (text.isNotEmpty() && text.last() == ' ') {
            text.setLength(text.length - 1)
            sources.removeAt(sources.lastIndex)
        }
        return LineText(line, text.toString(), sources)
    }

    private fun tokens(lineText: LineText): List<Token> {
        val result = mutableListOf<Token>()
        val text = lineText.text
        var start = 0
        while (start < text.length) {
            if (text[start] == ' ') {
                start++
                continue
            }
            var end = start
            while (end < text.length && text[end] != ' ') end++
            lineText.xRange(start, end)?.let {
                result += Token(text.substring(start, end), it.start, it.endInclusive, lineText.line.y)
            }
            start = end
        }
        return result
    }

    private fun cellText(glyphs: List<PositionedGlyph>): String =
        groupLines(glyphs).joinToString(" ") { buildLineText(it).text }.trim()

    private fun firstWord(lineText: LineText): String = lineText.text.substringBefore(' ')
}
