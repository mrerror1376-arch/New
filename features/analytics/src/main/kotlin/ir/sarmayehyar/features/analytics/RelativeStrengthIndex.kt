package ir.sarmayehyar.features.analytics

import java.math.BigDecimal
import java.math.MathContext

/** Wilder RSI. The first value is available after [period] price changes. */
object RelativeStrengthIndex {
    fun calculate(values: List<BigDecimal>, period: Int): List<BigDecimal?> {
        require(period > 0) { "period must be positive" }
        if (values.isEmpty()) return emptyList()

        val result = MutableList<BigDecimal?>(values.size) { null }
        if (values.size <= period) return result

        var gainSum = BigDecimal.ZERO
        var lossSum = BigDecimal.ZERO
        for (i in 1..period) {
            val change = values[i].subtract(values[i - 1])
            if (change.signum() > 0) gainSum = gainSum.add(change)
            else lossSum = lossSum.add(change.abs())
        }

        var averageGain = gainSum.divide(BigDecimal(period), MathContext.DECIMAL128)
        var averageLoss = lossSum.divide(BigDecimal(period), MathContext.DECIMAL128)
        result[period] = value(averageGain, averageLoss)

        for (i in period + 1 until values.size) {
            val change = values[i].subtract(values[i - 1])
            val gain = if (change.signum() > 0) change else BigDecimal.ZERO
            val loss = if (change.signum() < 0) change.abs() else BigDecimal.ZERO
            val divisor = BigDecimal(period)
            averageGain = averageGain.multiply(BigDecimal(period - 1))
                .add(gain).divide(divisor, MathContext.DECIMAL128)
            averageLoss = averageLoss.multiply(BigDecimal(period - 1))
                .add(loss).divide(divisor, MathContext.DECIMAL128)
            result[i] = value(averageGain, averageLoss)
        }
        return result
    }

    private fun value(gain: BigDecimal, loss: BigDecimal): BigDecimal = when {
        gain.signum() == 0 && loss.signum() == 0 -> BigDecimal("50")
        loss.signum() == 0 -> BigDecimal("100")
        gain.signum() == 0 -> BigDecimal.ZERO
        else -> BigDecimal("100").subtract(
            BigDecimal("100").divide(
                BigDecimal.ONE.add(gain.divide(loss, MathContext.DECIMAL128)),
                MathContext.DECIMAL128
            )
        )
    }
}
