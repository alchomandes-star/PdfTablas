package com.example.pdftablas

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LpnValuationTest {
    private fun table(vararg rows: Pair<String, String>) = PdfTable(
        name = "LPN",
        rows = rows.map { (code, units) ->
            listOf(code, "", "", "Artículo", "1", "", units)
        }.toMutableList(),
    )

    @Test
    fun calculatesEachRowSubtotalAndGrandTotalIncludingRepeatedCodes() {
        val result = LpnValuator.compute(
            table("00074947" to "10", "9818" to "3", "00074947" to "5"),
            mapOf("00074947" to "2,50", "9818" to "10.00"),
        )

        assertEquals(listOf("25.00", "30.00", "12.50"), result.rowSubtotals.map { it?.toPlainString() })
        assertEquals(0, result.total.compareTo(BigDecimal("67.50")))
        assertEquals(2, result.uniqueCodes)
        assertEquals(3, result.valuedRows)
        assertFalse(result.isPartial)
    }

    @Test
    fun reportsMissingCostZeroCostAndUnreadableUnitsAsPartial() {
        val result = LpnValuator.compute(
            table("1" to "2", "2" to "2", "3" to "2", "4" to "xx", "" to "1"),
            mapOf("1" to "5", "3" to "0", "4" to "5"),
        )

        assertEquals(0, result.total.compareTo(BigDecimal("10.00")))
        assertEquals(listOf("2"), result.missingCodes)
        assertEquals(listOf("3"), result.zeroCostCodes)
        assertEquals(listOf(4), result.unreadableUnitRows)
        assertEquals(listOf(5), result.blankCodeRows)
        assertTrue(result.isPartial)
        assertEquals(5, result.rowSubtotals.size)
    }


    @Test
    fun zeroCostIsValuedAsZeroAndDoesNotMakeTheTotalPartial() {
        val result = LpnValuator.compute(
            table("1" to "2", "free" to "7"),
            mapOf("1" to "5", "free" to "0"),
        )

        assertEquals(0, result.total.compareTo(BigDecimal("10.00")))
        assertEquals(listOf("free"), result.zeroCostCodes)
        assertEquals(2, result.valuedRows)
        assertEquals(0, result.rowSubtotals[1]!!.compareTo(BigDecimal.ZERO))
        assertFalse(result.isPartial)
    }

    @Test
    fun distinguishesZeroCostFromInvalidCost() {
        val result = LpnValuator.compute(
            table("zero" to "1", "invalid" to "1"),
            mapOf("zero" to "0.00", "invalid" to "not-a-price"),
        )

        assertEquals(listOf("zero"), result.zeroCostCodes)
        assertEquals(listOf("invalid"), result.invalidCostCodes)
        assertTrue(result.isPartial)
    }

    @Test
    fun parsesBothCommonPriceFormatsAndFormatsSoles() {
        assertEquals(0, LpnValuator.parseCost("1,234.50")!!.compareTo(BigDecimal("1234.50")))
        assertEquals(0, LpnValuator.parseCost("1.234,50")!!.compareTo(BigDecimal("1234.50")))
        assertEquals("S/ 1,234.50", LpnValuator.formatSoles(BigDecimal("1234.5")))
    }
}