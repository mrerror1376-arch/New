package ir.sarmayehyar.features.moneyflow

import java.math.BigDecimal
import java.math.MathContext

/** Raw investor-type activity. Null means unavailable; zero remains a real zero. */
data class InvestorFlowSnapshot(
    val instrumentId: String,
    val individualBuyVolume: BigDecimal?,
    val individualSellVolume: BigDecimal?,
    val individualBuyCount: Int?,
    val individualSellCount: Int?,
    val legalBuyVolume: BigDecimal?,
    val legalSellVolume: BigDecimal?,
    val observedAtEpochMillis: Long
) {
    init {
        require(instrumentId.isNotBlank())
        listOf(individualBuyVolume, individualSellVolume, legalBuyVolume, legalSellVolume)
            .filterNotNull().forEach { require(it.signum() >= 0) }
        listOf(individualBuyCount, individualSellCount).filterNotNull()
            .forEach { require(it >= 0) }
        require(observedAtEpochMillis >= 0)
    }
}

data class InvestorFlowMetrics(
    val individualNetVolume: BigDecimal?,
    val legalNetVolume: BigDecimal?,
    val individualAverageBuySize: BigDecimal?,
    val individualAverageSellSize: BigDecimal?,
    val individualToLegalNetRatio: BigDecimal?
)

object InvestorFlowCalculator {
    fun calculate(snapshot: InvestorFlowSnapshot): InvestorFlowMetrics {
        val individualNet = difference(snapshot.individualBuyVolume, snapshot.individualSellVolume)
        val legalNet = difference(snapshot.legalBuyVolume, snapshot.legalSellVolume)
        val averageBuy = average(snapshot.individualBuyVolume, snapshot.individualBuyCount)
        val averageSell = average(snapshot.individualSellVolume, snapshot.individualSellCount)
        val relativeNet = if (individualNet != null && legalNet != null && legalNet.signum() != 0) {
            individualNet.divide(legalNet, MathContext.DECIMAL128)
        } else null
        return InvestorFlowMetrics(individualNet, legalNet, averageBuy, averageSell, relativeNet)
    }

    private fun difference(buy: BigDecimal?, sell: BigDecimal?): BigDecimal? =
        if (buy != null && sell != null) buy.subtract(sell) else null

    private fun average(volume: BigDecimal?, count: Int?): BigDecimal? =
        if (volume != null && count != null && count > 0)
            volume.divide(BigDecimal(count), MathContext.DECIMAL128)
        else null
}
