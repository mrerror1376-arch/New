package ir.sarmayehyar.app

import ir.sarmayehyar.domain.QuarterlyProfitabilityAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

class FundamentalScreeningTest {
    @Test
    fun incompleteHistoryRemainsBorderline() {
        assertEquals(
            FundamentalScreenResult.BORDERLINE,
            classifyFundamentalGrowth(
                historyComplete = false,
                epsGrowthPercent = BigDecimal("-40"),
                revenueGrowthPercent = BigDecimal("-20"),
                netProfitGrowthPercent = BigDecimal("-30"),
            ),
        )
    }

    @Test
    fun missingGrowthMetricRemainsBorderline() {
        assertEquals(
            FundamentalScreenResult.BORDERLINE,
            classifyFundamentalGrowth(
                historyComplete = true,
                epsGrowthPercent = BigDecimal("-40"),
                revenueGrowthPercent = BigDecimal("-20"),
                netProfitGrowthPercent = null,
            ),
        )
    }

    @Test
    fun rejectsOnlyWhenAllThreeVerifiedGrowthSignalsShowSevereWeakness() {
        assertEquals(
            FundamentalScreenResult.REJECTED,
            classifyFundamentalGrowth(
                historyComplete = true,
                epsGrowthPercent = BigDecimal("-0.01"),
                revenueGrowthPercent = BigDecimal.ZERO,
                netProfitGrowthPercent = BigDecimal("-0.01"),
            ),
        )
    }

    @Test
    fun canSlimThresholdWithPositiveRevenueIsAccepted() {
        assertEquals(
            FundamentalScreenResult.ACCEPTED,
            classifyFundamentalGrowth(
                historyComplete = true,
                epsGrowthPercent = QuarterlyProfitabilityAnalyzer.CAN_SLIM_MINIMUM_EPS_GROWTH_PERCENT,
                revenueGrowthPercent = BigDecimal("0.01"),
                netProfitGrowthPercent = BigDecimal("-10"),
            ),
        )
    }

    @Test
    fun consistentlyPositiveGrowthIsAcceptedBelowCanSlimThreshold() {
        assertEquals(
            FundamentalScreenResult.ACCEPTED,
            classifyFundamentalGrowth(
                historyComplete = true,
                epsGrowthPercent = BigDecimal("5"),
                revenueGrowthPercent = BigDecimal("3"),
                netProfitGrowthPercent = BigDecimal("2"),
            ),
        )
    }

    @Test
    fun mixedOrUnconfirmedWeaknessRemainsBorderline() {
        assertEquals(
            FundamentalScreenResult.BORDERLINE,
            classifyFundamentalGrowth(
                historyComplete = true,
                epsGrowthPercent = BigDecimal("-5"),
                revenueGrowthPercent = BigDecimal("2"),
                netProfitGrowthPercent = BigDecimal("-1"),
            ),
        )
    }
}
