package ir.sarmayehyar.domain

import java.math.BigDecimal

/**
 * User-owned asset categories supported by the portfolio.
 *
 * All prices are expressed in Iranian rials. UI layers may format them as
 * toman, but conversion must happen only at the presentation boundary.
 */
enum class PortfolioAssetType {
    STOCK,
    FUND,
    GOLD,
    CURRENCY,
    CASH,
}

/**
 * A manually maintained holding. A missing current price is deliberately
 * represented as null and is never treated as a zero-valued asset.
 */
data class PortfolioAsset(
    val id: String,
    val title: String,
    val type: PortfolioAssetType,
    val quantity: BigDecimal,
    val averageBuyPriceRial: BigDecimal? = null,
    val currentUnitPriceRial: BigDecimal? = null,
) {
    init {
        require(id.isNotBlank()) { "Asset id must not be blank" }
        require(title.isNotBlank()) { "Asset title must not be blank" }
        require(quantity.signum() >= 0) { "Asset quantity must not be negative" }
        require(averageBuyPriceRial == null || averageBuyPriceRial.signum() >= 0) {
            "Average buy price must not be negative"
        }
        require(currentUnitPriceRial == null || currentUnitPriceRial.signum() >= 0) {
            "Current unit price must not be negative"
        }
    }
}

data class PortfolioAssetValuation(
    val assetId: String,
    val marketValueRial: BigDecimal?,
    val costBasisRial: BigDecimal?,
    val unrealizedProfitLossRial: BigDecimal?,
)

data class PortfolioValuation(
    val assets: List<PortfolioAssetValuation>,
    val totalMarketValueRial: BigDecimal,
    val valuedAssetCount: Int,
    val unpricedAssetCount: Int,
    val totalCostBasisRial: BigDecimal,
    val costedAssetCount: Int,
    val unrealizedProfitLossRial: BigDecimal,
    val profitLossAssetCount: Int,
)

/**
 * Deterministic portfolio arithmetic. No currency conversion, market-price
 * fetching, or persistence is performed here.
 */
object PortfolioValuator {
    fun evaluate(assets: List<PortfolioAsset>): PortfolioValuation {
        require(assets.map { it.id }.distinct().size == assets.size) {
            "Portfolio asset ids must be unique"
        }

        val rows =
            assets.map { asset ->
                val marketValue = asset.currentUnitPriceRial?.multiply(asset.quantity)
                val costBasis = asset.averageBuyPriceRial?.multiply(asset.quantity)
                val profitLoss =
                    if (marketValue != null && costBasis != null) {
                        marketValue.subtract(costBasis)
                    } else {
                        null
                    }
                PortfolioAssetValuation(
                    assetId = asset.id,
                    marketValueRial = marketValue,
                    costBasisRial = costBasis,
                    unrealizedProfitLossRial = profitLoss,
                )
            }

        return PortfolioValuation(
            assets = rows,
            totalMarketValueRial =
                rows.mapNotNull { it.marketValueRial }
                    .fold(BigDecimal.ZERO, BigDecimal::add),
            valuedAssetCount = rows.count { it.marketValueRial != null },
            unpricedAssetCount = rows.count { it.marketValueRial == null },
            totalCostBasisRial =
                rows.mapNotNull { it.costBasisRial }
                    .fold(BigDecimal.ZERO, BigDecimal::add),
            costedAssetCount = rows.count { it.costBasisRial != null },
            unrealizedProfitLossRial =
                rows.mapNotNull { it.unrealizedProfitLossRial }
                    .fold(BigDecimal.ZERO, BigDecimal::add),
            profitLossAssetCount = rows.count { it.unrealizedProfitLossRial != null },
        )
    }
}
