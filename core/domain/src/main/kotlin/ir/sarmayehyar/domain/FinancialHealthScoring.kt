package ir.sarmayehyar.domain

/**
 * Annual statement values used by Piotroski F-score and Altman Z''.
 * Amounts must use the same currency/unit within a report. Missing Codal rows
 * remain null and are never treated as zero.
 */
data class FinancialHealthInput(
    val currentAssets: Double?,
    val currentLiabilities: Double?,
    val retainedEarnings: Double?,
    val operatingIncome: Double?,
    val totalAssets: Double?,
    val totalEquity: Double?,
    val totalLiabilities: Double?,
    val netIncome: Double?,
    val operatingCashFlow: Double?,
    val grossProfit: Double?,
    val revenue: Double?,
    val priorTotalAssets: Double?,
    val priorTotalLiabilities: Double?,
    val priorNetIncome: Double?,
    val priorGrossProfit: Double?,
    val priorRevenue: Double?,
    val priorCurrentAssets: Double?,
    val priorCurrentLiabilities: Double?,
)

enum class AltmanZone { SAFE, GREY, DISTRESS, UNAVAILABLE }

data class FinancialHealthResult(
    val piotroskiScore: Int,
    val piotroskiKnown: Int,
    val piotroskiSignals: List<Boolean?>,
    val altmanZDoublePrime: Double?,
    val altmanZone: AltmanZone,
)

/** Eight computable signals from the Accuracy reference; equity issuance is not inferred. */
object FinancialHealthScoring {
    fun evaluate(input: FinancialHealthInput): FinancialHealthResult {
        val currentRoa = ratio(input.netIncome, input.totalAssets)
        val priorRoa = ratio(input.priorNetIncome, input.priorTotalAssets)
        val currentLeverage = ratio(input.totalLiabilities, input.totalAssets)
        val priorLeverage = ratio(input.priorTotalLiabilities, input.priorTotalAssets)
        val currentLiquidity = ratio(input.currentAssets, input.currentLiabilities)
        val priorLiquidity = ratio(input.priorCurrentAssets, input.priorCurrentLiabilities)
        val currentGrossMargin = ratio(input.grossProfit, input.revenue)
        val priorGrossMargin = ratio(input.priorGrossProfit, input.priorRevenue)
        val currentAssetTurnover = ratio(input.revenue, input.totalAssets)
        val priorAssetTurnover = ratio(input.priorRevenue, input.priorTotalAssets)
        val signals =
            listOf(
                input.netIncome?.let {
                    it.isFinite() && it > 0.0 && input.totalAssets?.let { a -> a > 0.0 } == true
                },
                input.operatingCashFlow?.let { it.isFinite() && it > 0.0 },
                compare(currentRoa, priorRoa),
                compare(input.operatingCashFlow, input.netIncome),
                compare(priorLeverage, currentLeverage),
                compare(currentLiquidity, priorLiquidity),
                compare(currentGrossMargin, priorGrossMargin),
                compare(currentAssetTurnover, priorAssetTurnover),
            )
        val z = altmanZDoublePrime(input)
        val zone =
            when {
                z == null -> AltmanZone.UNAVAILABLE
                z > 2.6 -> AltmanZone.SAFE
                z < 1.1 -> AltmanZone.DISTRESS
                else -> AltmanZone.GREY
            }
        return FinancialHealthResult(signals.count { it == true }, signals.count { it != null }, signals, z, zone)
    }

    private fun altmanZDoublePrime(input: FinancialHealthInput): Double? {
        val ca = input.currentAssets ?: return null
        val cl = input.currentLiabilities ?: return null
        val ta = input.totalAssets?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val re = input.retainedEarnings ?: return null
        val op = input.operatingIncome ?: return null
        val equity = input.totalEquity ?: return null
        val liabilities = input.totalLiabilities?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        return (6.56 * (ca - cl) / ta + 3.26 * re / ta + 6.72 * op / ta + 1.05 * equity / liabilities)
            .takeIf { it.isFinite() }
    }

    private fun ratio(
        numerator: Double?,
        denominator: Double?,
    ): Double? {
        val top = numerator?.takeIf { it.isFinite() } ?: return null
        val bottom = denominator?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        return (top / bottom).takeIf { it.isFinite() }
    }

    private fun compare(
        left: Double?,
        right: Double?,
    ): Boolean? {
        val a = left?.takeIf { it.isFinite() } ?: return null
        val b = right?.takeIf { it.isFinite() } ?: return null
        return a > b
    }
}
