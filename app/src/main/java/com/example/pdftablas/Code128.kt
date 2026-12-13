package com.example.pdftablas

import android.graphics.Bitmap
import android.graphics.Color

/** Genera códigos de barras Code 128 sin librerías externas. */
internal object Code128 {
    // Anchos de barra y espacio de cada símbolo (valores 0 a 105) y el símbolo de parada (106).
    private val PATTERNS = (
        "212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 " +
        "221312 231212 112232 122132 122231 113222 123122 123221 223211 221132 " +
        "221231 213212 223112 312131 311222 321122 321221 312212 322112 322211 " +
        "212123 212321 232121 111323 131123 131321 112313 132113 132311 211313 " +
        "231113 231311 112133 112331 132131 113123 113321 133121 313121 211331 " +
        "231131 213113 213311 213131 311123 311321 331121 312113 312311 332111 " +
        "314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 " +
        "112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 " +
        "111242 121142 121241 114212 124112 124211 411212 421112 421211 212141 " +
        "214121 412121 111143 111341 131141 114113 114311 411113 411311 113141 " +
        "114131 311141 411131 211412 211214 211232 2331112"
        ).split(" ")

    private const val CODE_C = 99
    private const val CODE_B = 100
    private const val START_B = 104
    private const val START_C = 105
    private const val STOP = 106
    private const val QUIET_ZONE = 10

    fun canEncode(text: String): Boolean = text.isNotEmpty() && text.all { it.code in 32..126 }

    /** Los grupos de 4 o más dígitos se compactan (juego C) para que las barras salgan más anchas. */
    private fun symbols(text: String): List<Int> {
        val values = mutableListOf<Int>()
        var setC = false
        var index = 0
        fun digitsFrom(start: Int): Int {
            var end = start
            while (end < text.length && text[end] in '0'..'9') end++
            return end - start
        }
        while (index < text.length) {
            val digits = digitsFrom(index)
            if (setC && digits >= 2) {
                values.add(text.substring(index, index + 2).toInt())
                index += 2
            } else if (!setC && digits >= 4 && digits % 2 == 0) {
                values.add(if (values.isEmpty()) START_C else CODE_C)
                setC = true
            } else {
                if (values.isEmpty()) values.add(START_B)
                else if (setC) values.add(CODE_B)
                setC = false
                values.add(text[index].code - 32)
                index++
            }
        }
        val checksum = values.foldIndexed(0) { position, sum, value ->
            sum + value * maxOf(position, 1)
        } % 103
        values.add(checksum)
        values.add(STOP)
        return values
    }

    /** Dibuja el código en negro sobre blanco, con un ancho máximo de [maxWidth] píxeles. */
    fun bitmap(text: String, maxWidth: Int, height: Int): Bitmap {
        val widths = symbols(text).flatMap { value -> PATTERNS[value].map { it - '0' } }
        val modules = widths.sum() + QUIET_ZONE * 2
        // Cada módulo mide un número entero de píxeles para que las barras no se deformen.
        val module = maxOf(1, maxWidth / modules)
        val bitmapWidth = modules * module
        val pixels = IntArray(bitmapWidth) { Color.WHITE }
        var x = QUIET_ZONE * module
        widths.forEachIndexed { index, width ->
            if (index % 2 == 0) pixels.fill(Color.BLACK, x, x + width * module)
            x += width * module
        }
        val bitmap = Bitmap.createBitmap(bitmapWidth, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) bitmap.setPixels(pixels, 0, bitmapWidth, 0, y, bitmapWidth, 1)
        return bitmap
    }
}
