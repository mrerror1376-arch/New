package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExponentialMovingAverageTest {
    @Test fun seedsWithSimpleAverageAndThenSmooths() {
        val values = listOf("1", "2", "3", "4").map(::BigDecimal)
        val result = ExponentialMovingAverage.calculate(values, 3)
        assertNull(result[1])
        assertEquals(BigDecimal("2"), result[2])
        assertEquals(BigDecimal("3"), result[3])
    }
}
