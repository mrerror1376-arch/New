package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RelativeStrengthIndexTest {
    private fun prices(vararg values: String) = values.map(::BigDecimal)

    @Test fun waitsForFullChangeWindow() {
        val result = RelativeStrengthIndex.calculate(prices("1", "2", "3", "4"), 3)
        assertNull(result[2])
        assertEquals(BigDecimal("100"), result[3])
    }

    @Test fun flatSeriesReturnsNeutralValue() {
        val result = RelativeStrengthIndex.calculate(prices("5", "5", "5"), 2)
        assertEquals(BigDecimal("50"), result[2])
    }
}
