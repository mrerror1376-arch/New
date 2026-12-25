package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import java.math.MathContext

/** EMA seeded with an SMA; values before the complete seed window are null. */
object ExponentialMovingAverage {
    fun calculate(values: List<BigDecimal>, period: Int): List<BigDecimal?> {
        require(period > 0) { "period must be positive" }
        val result = MutableList<BigDecimal?>(values.size) { null }
        if (values.size < period) return result

        val divisor = BigDecimal(period)
        var ema = values.take(period).fold(BigDecimal.ZERO, BigDecimal::add)
            .divide(divisor, MathContext.DECIMAL128)
        result[period - 1] = ema
        val multiplier = BigDecimal(2).divide(BigDecimal(period + 1), MathContext.DECIMAL128)

        for (i in period until values.size) {
            ema = values[i].subtract(ema).multiply(multiplier).add(ema)
            result[i] = ema
        }
        return result
    }
}
