package ir.sarmayehyar.features.moneyflow

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InvestorFlowCalculatorTest {
    @Test fun computesNetFlowAndAverageOrderSize() {
        val result = InvestorFlowCalculator.calculate(
            InvestorFlowSnapshot("ABC", BigDecimal("120"), BigDecimal("70"), 2, 1,
                BigDecimal("30"), BigDecimal("20"), 100L)
        )
        assertEquals(BigDecimal("50"), result.individualNetVolume)
        assertEquals(BigDecimal("10"), result.legalNetVolume)
        assertEquals(BigDecimal("60"), result.individualAverageBuySize)
        assertEquals(BigDecimal("70"), result.individualAverageSellSize)
        assertEquals(BigDecimal("5"), result.individualToLegalNetRatio)
    }

    @Test fun missingInputsAreNotConvertedToZero() {
        val result = InvestorFlowCalculator.calculate(
            InvestorFlowSnapshot("ABC", null, BigDecimal("10"), null, 1,
                BigDecimal.ZERO, BigDecimal.ZERO, 100L)
        )
        assertNull(result.individualNetVolume)
        assertNull(result.individualAverageBuySize)
        assertNull(result.individualToLegalNetRatio)
        assertEquals(BigDecimal.ZERO, result.legalNetVolume)
    }
}
