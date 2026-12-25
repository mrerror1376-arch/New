package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import java.math.MathContext

data class BollingerBand(
    val lower: BigDecimal,
    val middle: BigDecimal,
    val upper: BigDecimal
)

/** Population-standard-deviation Bollinger bands over a trailing window. */
object BollingerBands {
    fun calculate(
        values: List<BigDecimal>,
        period: Int,
        standardDeviations: BigDecimal = BigDecimal("2")
    ): List<BollingerBand?> {
        require(period > 0) { "period must be positive" }
        require(standardDeviations.signum() >= 0) { "standardDeviations must not be negative" }

        return values.indices.map { index ->
            if (index + 1 < period) null
            else {
                val window = values.subList(index + 1 - period, index + 1)
                val count = BigDecimal(period)
                val mean = window.fold(BigDecimal.ZERO, BigDecimal::add)
                    .divide(count, MathContext.DECIMAL128)
                val variance = window.fold(BigDecimal.ZERO) { sum, value ->
                    val delta = value.subtract(mean)
                    sum.add(delta.multiply(delta))
                }.divide(count, MathContext.DECIMAL128)
                val deviation = variance.sqrt(MathContext.DECIMAL128)
                val offset = deviation.multiply(standardDeviations)
                BollingerBand(
                    lower = mean.subtract(offset),
                    middle = mean,
                    upper = mean.add(offset)
                )
            }
        }
    }
}
