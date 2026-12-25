package ir.sarmayehyar.features.fundamentals

import java.math.BigDecimal
import java.math.MathContext

/** Financial inputs in their source units. Missing values are deliberately nullable. */
data class FundamentalSnapshot(
    val instrumentId: String,
    val marketPrice: BigDecimal?,
    val earningsPerShare: BigDecimal?,
    val bookValuePerShare: BigDecimal?,
    val netIncome: BigDecimal?,
    val shareholdersEquity: BigDecimal?
) {
    init {
        require(instrumentId.isNotBlank())
        listOf(marketPrice, bookValuePerShare, shareholdersEquity)
            .filterNotNull().forEach { require(it.signum() >= 0) }
    }
}

data class ValuationMetrics(
    val priceToEarnings: BigDecimal?,
    val priceToBook: BigDecimal?,
    val returnOnEquityPercent: BigDecimal?
)

object ValuationCalculator {
    fun calculate(snapshot: FundamentalSnapshot): ValuationMetrics {
        val pe = ratio(snapshot.marketPrice, snapshot.earningsPerShare)
        val pb = ratio(snapshot.marketPrice, snapshot.bookValuePerShare)
        val roe = if (snapshot.netIncome != null && snapshot.shareholdersEquity != null &&
            snapshot.shareholdersEquity.signum() > 0) {
            snapshot.netIncome.multiply(BigDecimal("100"))
                .divide(snapshot.shareholdersEquity, MathContext.DECIMAL128)
        } else null
        return ValuationMetrics(pe, pb, roe)
    }

    private fun ratio(numerator: BigDecimal?, denominator: BigDecimal?): BigDecimal? =
        if (numerator != null && denominator != null && numerator.signum() >= 0 &&
            denominator.signum() > 0) numerator.divide(denominator, MathContext.DECIMAL128)
        else null
}
