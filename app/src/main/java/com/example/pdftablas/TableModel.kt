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
    val headers: List<String> = HEADERS,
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
) {
    private var normalizedRowsCache: List<List<String>>? = null
    val normalizedRows: List<List<String>>
        get() = normalizedRowsCache ?: rows.map { row -> row.map(::normalizeSearchText) }
            .also { normalizedRowsCache = it }

    fun setCell(row: Int, column: Int, value: String) {
        rows[row] = rows[row].toMutableList().apply { set(column, value) }
        normalizedRowsCache = null
    }
}

internal fun normalizeSearchText(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(DIACRITIC_MARKS, "")
        .lowercase(Locale.ROOT)
