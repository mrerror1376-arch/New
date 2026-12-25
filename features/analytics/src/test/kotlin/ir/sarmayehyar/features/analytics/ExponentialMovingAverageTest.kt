package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExponentialMovingAverageTest {
    @Test fun seedsWithSimpleAverageAndThenSmooths() {
        val values = listOf("1", "2", "3", "4").map(::BigDecimal)
        val result = ExponentialMovingAverage.calculate(values, 3)
        assertNull(result[1])
        assertTrue(result[2]!!.compareTo(BigDecimal("2")) == 0)
        assertTrue(result[3]!!.compareTo(BigDecimal("3")) == 0)
    }
}
