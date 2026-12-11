package com.example.pdftablas

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BoxQuantityTest {
    private fun assertParses(text: String, expected: String) {
        val result = BoxQuantity.parse(text)
        assertNotNull("No se pudo leer $text", result)
        assertEquals(0, result!!.compareTo(BigDecimal(expected)))
    }

    @Test
    fun parsesValuesWithAndWithoutParentheses() {
        assertParses("2.000 (2)", "2")
        assertParses("1.500 (4)", "1.5")
        assertParses("0,667 (3)", "0.667")
        assertParses("0", "0")
    }

    @Test
    fun parsesThousandsSeparator() {
        assertParses("1,234.500 (2)", "1234.5")
    }

    @Test
    fun rejectsInvalidQuantities() {
        assertNull(BoxQuantity.parse("2 cajas"))
        assertNull(BoxQuantity.parse(""))
        assertNull(BoxQuantity.parse("1.2.3"))
    }

    @Test
    fun sumUsesMainValueNotParentheses() {
        val sum = BoxQuantity.parse("2.000 (2)")!!.add(BoxQuantity.parse("1.500 (4)")!!)
        assertEquals(0, sum.compareTo(BigDecimal("3.5")))
    }
}
