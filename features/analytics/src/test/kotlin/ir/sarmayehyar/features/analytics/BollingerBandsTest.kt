package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BollingerBandsTest {
    @Test fun calculatesPopulationBandsAfterWarmup() {
        val values = listOf("1", "2", "3").map(::BigDecimal)
        val result = BollingerBands.calculate(values, 3, BigDecimal.ZERO)
        assertNull(result[1])
        assertTrue(result[2]!!.middle.compareTo(BigDecimal("2")) == 0)
        assertTrue(result[2]!!.upper.compareTo(BigDecimal("2")) == 0)
        assertTrue(result[2]!!.lower.compareTo(BigDecimal("2")) == 0)
    }
}
