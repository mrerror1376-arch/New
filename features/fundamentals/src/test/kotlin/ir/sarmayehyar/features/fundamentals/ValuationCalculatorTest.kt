package ir.sarmayehyar.features.fundamentals

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ValuationCalculatorTest {
    @Test fun calculatesIndependentRatios() {
        val result = ValuationCalculator.calculate(
            FundamentalSnapshot("ABC", BigDecimal("100"), BigDecimal("10"),
                BigDecimal("50"), BigDecimal("20"), BigDecimal("100"))
        )
        assertEquals(BigDecimal("10"), result.priceToEarnings)
        assertEquals(BigDecimal("2"), result.priceToBook)
        assertEquals(BigDecimal("20"), result.returnOnEquityPercent)
    }

    @Test fun missingOrNonPositiveDenominatorsStayUnavailable() {
        val result = ValuationCalculator.calculate(
            FundamentalSnapshot("ABC", BigDecimal("100"), BigDecimal.ZERO,
                null, BigDecimal("20"), BigDecimal.ZERO)
        )
        assertNull(result.priceToEarnings)
        assertNull(result.priceToBook)
        assertNull(result.returnOnEquityPercent)
    }
}
