package com.example.pdftablas

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Resultado del valorizado: suma de costo unitario × unidades por fila. */
internal data class LpnValuation(
    val total: BigDecimal,
    val totalRows: Int,
    val valuedRows: Int,
    val uniqueCodes: Int,
    val rowSubtotals: List<BigDecimal?>,
    val missingCodes: List<String>,
    val zeroCostCodes: List<String>,
    val invalidCostCodes: List<String>,
    val unreadableUnitRows: List<Int>,
    val blankCodeRows: List<Int>,
) {
    /** Es parcial si al menos una fila no pudo valorizarse. */
    val isPartial: Boolean
        get() = valuedRows < totalRows
}

internal object LpnValuator {
    const val CODE_HEADER = "Codigo"
    const val UNITS_HEADER = "Nro Unids"
    const val PRICES_HEADER = "Precios"

    /** Códigos únicos, conservando el orden de aparición y los ceros iniciales. */
    fun uniqueCodes(table: PdfTable): List<String> {
        val column = table.headers.indexOf(CODE_HEADER)
        if (column < 0) return emptyList()
        return LinkedHashSet<String>().apply {
            table.rows.forEach { row ->
                val code = row.getOrNull(column)?.trim().orEmpty()
                if (code.isNotEmpty()) add(code)
            }
        }.toList()
    }

    /**
     * Calcula cada subtotal como costo unitario × Nro Unids.
     * Las filas incompletas quedan con subtotal nulo y no se presentan como cero.
     */
    fun compute(table: PdfTable, costs: Map<String, String>): LpnValuation {
        val codeColumn = table.headers.indexOf(CODE_HEADER)
        val unitsColumn = table.headers.indexOf(UNITS_HEADER)
        require(codeColumn >= 0 && unitsColumn >= 0) {
            "La tabla debe contener Codigo y Nro Unids."
        }

        var total = BigDecimal.ZERO
        var valued = 0
        val missing = LinkedHashSet<String>()
        val zero = LinkedHashSet<String>()
        val invalidCosts = LinkedHashSet<String>()
        val badUnits = mutableListOf<Int>()
        val blankCodes = mutableListOf<Int>()
        val subtotals = table.rows.mapIndexed { index, row ->
            val code = row.getOrNull(codeColumn)?.trim().orEmpty()
            if (code.isEmpty()) {
                blankCodes += index + 1
                return@mapIndexed null
            }
            val rawCost = costs[code]
            if (rawCost == null) {
                missing += code
                return@mapIndexed null
            }
            val cost = parseCost(rawCost)
            if (cost == null || cost.signum() < 0) {
                invalidCosts += code
                return@mapIndexed null
            }
            // Un costo 0 es un dato válido: la fila vale 0.00 y no vuelve parcial el total.
            // Se avisa aparte en zeroCostCodes para que se revise.
            if (cost.signum() == 0) zero += code
            val units = parseUnits(row.getOrNull(unitsColumn).orEmpty())
            if (units == null || units.signum() < 0) {
                badUnits += index + 1
                return@mapIndexed null
            }
            val subtotal = cost.multiply(units).setScale(2, RoundingMode.HALF_UP)
            total = total.add(subtotal)
            valued++
            subtotal
        }

        return LpnValuation(
            total = total.setScale(2, RoundingMode.HALF_UP),
            totalRows = table.rows.size,
            valuedRows = valued,
            uniqueCodes = uniqueCodes(table).size,
            rowSubtotals = subtotals,
            missingCodes = missing.toList(),
            zeroCostCodes = zero.toList(),
            invalidCostCodes = invalidCosts.toList(),
            unreadableUnitRows = badUnits,
            blankCodeRows = blankCodes,
        )
    }

    /** Interpreta formatos 1,234.50 y 1.234,50 sin confundir miles con decimales. */
    fun parseCost(text: String): BigDecimal? {
        var value = text.trim()
            .removePrefix("S/").removePrefix("s/").trim()
            .replace(" ", "")
        if (value.isEmpty()) return null
        value = when {
            ',' in value && '.' in value -> {
                if (value.lastIndexOf('.') > value.lastIndexOf(',')) value.replace(",", "")
                else value.replace(".", "").replace(',', '.')
            }
            ',' in value -> value.replace(',', '.')
            else -> value
        }
        return value.toBigDecimalOrNull()
    }

    fun parseUnits(text: String): BigDecimal? {
        val value = text.trim()
        if (Regex("^\\d{1,3}(,\\d{3})+$").matches(value)) {
            return value.replace(",", "").toBigDecimalOrNull()
        }
        return BoxQuantity.parse(value)
    }

    /** Formato numérico con separador de miles y dos decimales. */
    fun format(value: BigDecimal): String {
        val symbols = DecimalFormatSymbols(Locale.US)
        return DecimalFormat("#,##0.00", symbols).format(value.setScale(2, RoundingMode.HALF_UP))
    }

    fun formatSoles(value: BigDecimal): String = "S/ " + format(value)
}
