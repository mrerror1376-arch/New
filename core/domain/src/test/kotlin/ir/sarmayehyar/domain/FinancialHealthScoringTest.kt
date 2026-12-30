package ir.sarmayehyar.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FinancialHealthScoringTest {
    @Test
    fun calculatesEightPiotroskiSignalsAndAltmanZDoublePrime() {
        val result = FinancialHealthScoring.evaluate(healthyInput())
        assertEquals(8, result.piotroskiScore)
        assertEquals(8, result.piotroskiKnown)
        assertEquals(5.996, result.altmanZDoublePrime!!, 0.001)
        assertEquals(AltmanZone.SAFE, result.altmanZone)
    }

    @Test
    fun missingRowsRemainUnknownAndDoNotBecomeZero() {
        val result =
            FinancialHealthScoring.evaluate(
                healthyInput().copy(
                    operatingCashFlow = null,
                    currentLiabilities = null,
                    retainedEarnings = null,
                    priorRevenue = null,
                ),
            )
        assertEquals(3, result.piotroskiKnown)
        assertNull(result.piotroskiSignals[1])
        assertNull(result.piotroskiSignals[3])
        assertNull(result.piotroskiSignals[5])
        assertNull(result.piotroskiSignals[6])
        assertNull(result.piotroskiSignals[7])
        assertNull(result.altmanZDoublePrime)
        assertEquals(AltmanZone.UNAVAILABLE, result.altmanZone)
    }

    @Test
    fun altmanIsUnavailableWhenTotalAssetsAreNotPositive() {
        val result =
            FinancialHealthScoring.evaluate(healthyInput().copy(totalAssets = 0.0))
        assertNull(result.altmanZDoublePrime)
        assertEquals(AltmanZone.UNAVAILABLE, result.altmanZone)
    }

    private fun healthyInput() =
        FinancialHealthInput(
            currentAssets = 80.0, currentLiabilities = 40.0, retainedEarnings = 30.0,
            operatingIncome = 20.0, totalAssets = 100.0, totalEquity = 50.0,
            totalLiabilities = 50.0, netIncome = 15.0, operatingCashFlow = 18.0,
            grossProfit = 40.0, revenue = 100.0, priorTotalAssets = 90.0,
            priorTotalLiabilities = 60.0, priorNetIncome = 8.0, priorGrossProfit = 30.0,
            priorRevenue = 80.0, priorCurrentAssets = 60.0, priorCurrentLiabilities = 40.0,
        )
}
