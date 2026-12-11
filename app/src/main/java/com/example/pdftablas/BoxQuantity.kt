package com.example.pdftablas

import java.math.BigDecimal

internal object BoxQuantity {
    private val VALUE = Regex(
        "^\\s*(\\d+(?:[.,]\\d+)?|\\d{1,3}(?:,\\d{3})+\\.\\d+)\\s*(?:\\([^()]*\\))?\\s*$"
    )

    @JvmStatic
    fun parse(text: String): BigDecimal? {
        val match = VALUE.matchEntire(text) ?: return null
        var number = match.groupValues[1]
        number = if ('.' in number) number.replace(",", "") else number.replace(',', '.')
        return BigDecimal(number)
    }
}
