package ir.sarmayehyar.features.marketcontext

import java.math.BigDecimal
import java.math.MathContext

data class MarketBreadthSnapshot(
    val advancing: Int?,
    val declining: Int?,
    val unchanged: Int?,
    val observedAtEpochMillis: Long
) {
    init {
        listOf(advancing, declining, unchanged).filterNotNull().forEach { require(it >= 0) }
        require(observedAtEpochMillis >= 0)
    }
}

data class MarketBreadthMetrics(
    val totalInstruments: Long?,
    val advanceDeclineRatio: BigDecimal?,
    val advancingSharePercent: BigDecimal?
)

object MarketBreadthCalculator {
    fun calculate(snapshot: MarketBreadthSnapshot): MarketBreadthMetrics {
        val up = snapshot.advancing
        val down = snapshot.declining
        val flat = snapshot.unchanged
        // Promote before addition: three valid Int counts can overflow an Int.
        val total = if (up != null && down != null && flat != null) {
            up.toLong() + down.toLong() + flat.toLong()
        } else null
        val ratio = if (up != null && down != null && down > 0)
            BigDecimal(up).divide(BigDecimal(down), MathContext.DECIMAL128) else null
        val share = if (up != null && total != null && total > 0L)
            BigDecimal(up).multiply(BigDecimal("100"))
                .divide(BigDecimal(total), MathContext.DECIMAL128) else null
        return MarketBreadthMetrics(total, ratio, share)
    }
}

data class IndustrySnapshot(
    val industryId: String,
    val advancing: Int?,
    val declining: Int?,
    val constituentCount: Int?,
    val averageChangePercent: BigDecimal?,
    val observedAtEpochMillis: Long
) {
    init {
        require(industryId.isNotBlank())
        listOf(advancing, declining, constituentCount).filterNotNull().forEach { require(it >= 0) }
        if (constituentCount != null) {
            require(advancing == null || advancing <= constituentCount)
            require(declining == null || declining <= constituentCount)
            if (advancing != null && declining != null)
                require(advancing.toLong() + declining.toLong() <= constituentCount.toLong())
        }
        require(observedAtEpochMillis >= 0)
    }
}
