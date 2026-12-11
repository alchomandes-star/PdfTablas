package com.example.pdftablas

/** Clasifica la cantidad de cajas del cartón en una banda de color. */
internal fun cartonBoxesBand(value: String): CartonBoxBand? {
    val count = value.trimStart().takeWhile { it.isDigit() }.toIntOrNull()
        ?: return null
    return when {
        count in 1..3 -> CartonBoxBand.GREEN
        count in 4..7 -> CartonBoxBand.YELLOW
        count >= 8 -> CartonBoxBand.RED
        else -> null
    }
}

/** Compara celdas numéricamente cuando es posible y por texto normalizado en otro caso. */
internal fun compareCells(first: String, second: String): Int {
    fun number(value: String): Double? =
        Regex("^[^\\d+-]{0,3}\\s*([-+]?\\d[\\d,]*\\.?\\d*)")
            .find(value)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
    val a = number(first)
    val b = number(second)
    return when {
        a != null && b != null -> a.compareTo(b)
        a != null -> -1
        b != null -> 1
        else -> normalizeSearchText(first).compareTo(normalizeSearchText(second))
    }
}
