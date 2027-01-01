package ir.sarmayehyar.app

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class FundamentalScreenClassificationTest {
    @Test
    fun incompleteOrMissingCodalMetricsAreUnavailableNotRejected() {
        assertEquals(
            FundamentalScreenResult.UNAVAILABLE,
            classifyFundamentalGrowth(false, BigDecimal("-30"), BigDecimal("-20"), BigDecimal("-10")),
        )
        assertEquals(
            FundamentalScreenResult.UNAVAILABLE,
            classifyFundamentalGrowth(true, null, BigDecimal("10"), BigDecimal("5")),
        )
    }

    @Test
    fun completeGrowthMetricsKeepAcceptedBorderlineAndRejectedDistinct() {
        assertEquals(
            FundamentalScreenResult.ACCEPTED,
            classifyFundamentalGrowth(true, BigDecimal("30"), BigDecimal("10"), BigDecimal("-5")),
        )
        assertEquals(
            FundamentalScreenResult.BORDERLINE,
            classifyFundamentalGrowth(true, BigDecimal("5"), BigDecimal("10"), BigDecimal("-5")),
        )
        assertEquals(
            FundamentalScreenResult.REJECTED,
            classifyFundamentalGrowth(true, BigDecimal("-5"), BigDecimal("0"), BigDecimal("-1")),
        )
    }
}
