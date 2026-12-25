package ir.sarmayehyar.features.marketcontext

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MarketBreadthCalculatorTest {
    @Test fun calculatesBreadthOnlyFromCompleteCounts() {
        val result = MarketBreadthCalculator.calculate(MarketBreadthSnapshot(60, 30, 10, 1L))
        assertEquals(100L, result.totalInstruments)
        assertEquals(BigDecimal("2"), result.advanceDeclineRatio)
        assertEquals(BigDecimal("60"), result.advancingSharePercent)
    }

    @Test fun missingCountsDoNotBecomeZero() {
        val result = MarketBreadthCalculator.calculate(MarketBreadthSnapshot(60, null, 10, 1L))
        assertNull(result.totalInstruments)
        assertNull(result.advanceDeclineRatio)
        assertNull(result.advancingSharePercent)
    }

    @Test fun totalUsesLongToAvoidIntegerOverflow() {
        val result = MarketBreadthCalculator.calculate(
            MarketBreadthSnapshot(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 1L)
        )
        assertEquals(Int.MAX_VALUE.toLong() * 3L, result.totalInstruments)
    }

    @Test fun industryCountsCannotExceedKnownConstituentCount() {
        assertFailsWith<IllegalArgumentException> {
            IndustrySnapshot("BANKS", 8, null, 7, null, 1L)
        }
        assertFailsWith<IllegalArgumentException> {
            IndustrySnapshot("BANKS", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, null, 1L)
        }
    }
}
