package com.example.pdftablas

import java.text.Normalizer
import java.util.ArrayDeque
import java.util.Locale

/** Modelo de datos de las tablas y utilidades de normalización. */
internal val HEADERS = listOf(
    "Codigo", "Codigo Alternativo", "Estilo", "Descripcion",
    "Nro Cajas", "Nro Paquetes", "Nro Unids",
)
internal val DIACRITIC_MARKS = Regex("\\p{Mn}+")

internal enum class CartonBoxBand(val label: String) {
    GREEN("Verde"),
    RED("Rojo"),
    YELLOW("Amarillo"),
}

internal val BAND_ORDER = listOf(CartonBoxBand.GREEN, CartonBoxBand.YELLOW, CartonBoxBand.RED)

internal data class CellRef(val row: Int, val column: Int)

internal data class PdfTable(
    val name: String,
    var headers: List<String> = HEADERS,
    val rows: MutableList<List<String>> = mutableListOf(),
    val painted: MutableSet<CellRef> = mutableSetOf(),
    val history: ArrayDeque<Set<CellRef>> = ArrayDeque(),
    var cartonNumber: String? = null,
    var cartonBoxes: String? = null,
    var columnsFixed: Boolean = true,
    var fullView: Boolean = false,
    var verticalScrollY: Int = 0,
    var sortedColumn: Int = -1,
    var sortDescending: Boolean = false,
    var shortagesMode: Boolean = false,
    var parseWarning: String? = null,
    /** Total del valorizado que se muestra en el encabezado de la columna «Precios». */
    var pricesTotal: String? = null,
) {
    var dataVersion: Long = 0
        private set

    private var normalizedRowsCache: List<List<String>>? = null
    val normalizedRows: List<List<String>>
        get() = normalizedRowsCache ?: rows.map { row -> row.map(::normalizeSearchText) }
            .also { normalizedRowsCache = it }

    // ¿Hay algún dato en esa columna? Se guarda el resultado para no recorrer todas las filas
    // en cada dibujo; se recalcula si cambian las filas (setCell o distinto número de filas).
    private var columnValueCache: Triple<Int, Int, Boolean>? = null

    fun hasValueInColumn(column: Int): Boolean {
        columnValueCache?.let { (cachedColumn, cachedRows, result) ->
            if (cachedColumn == column && cachedRows == rows.size) return result
        }
        val result = rows.any { it.getOrElse(column) { "" }.isNotBlank() }
        columnValueCache = Triple(column, rows.size, result)
        return result
    }

    /** Crea (al final) o reemplaza la columna [header] con un valor por fila. */
    fun setColumn(header: String, values: List<String>) {
        require(values.size == rows.size) { "Se esperaban ${rows.size} valores." }
        var column = headers.indexOf(header)
        if (column < 0) {
            headers = headers + header
            column = headers.lastIndex
        }
        for (index in rows.indices) {
            rows[index] = rows[index].toMutableList().apply {
                while (size <= column) add("")
                set(column, values[index])
            }
        }
        normalizedRowsCache = null
        columnValueCache = null
        dataVersion++
    }

    fun setCell(row: Int, column: Int, value: String) {
        rows[row] = rows[row].toMutableList().apply { set(column, value) }
        normalizedRowsCache = null
        columnValueCache = null
        dataVersion++
    }
}

internal fun normalizeSearchText(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(DIACRITIC_MARKS, "")
        .lowercase(Locale.ROOT)
