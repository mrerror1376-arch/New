package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BollingerBandsTest {
    @Test fun calculatesPopulationBandsAfterWarmup() {
        val values = listOf("1", "2", "3").map(::BigDecimal)
        val result = BollingerBands.calculate(values, 3, BigDecimal.ZERO)
        assertNull(result[1])
        assertEquals(BigDecimal("2"), result[2]?.middle)
        assertEquals(BigDecimal("2"), result[2]?.upper)
        assertEquals(BigDecimal("2"), result[2]?.lower)
    }
}
