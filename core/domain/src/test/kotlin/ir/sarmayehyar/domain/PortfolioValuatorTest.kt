package ir.sarmayehyar.domain

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PortfolioValuatorTest {
    private fun assertDecimalEquals(
        expected: String,
        actual: BigDecimal,
    ) {
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }

    @Test
    fun `values mixed asset categories using rial prices`() {
        val result =
            PortfolioValuator.evaluate(
                listOf(
                    PortfolioAsset(
                        "stock",
                        "فولاد",
                        PortfolioAssetType.STOCK,
                        BigDecimal("10"),
                        BigDecimal("9000"),
                        BigDecimal("10000"),
                    ),
                    PortfolioAsset(
                        "gold",
                        "طلای ۱۸ عیار",
                        PortfolioAssetType.GOLD,
                        BigDecimal("2.5"),
                        BigDecimal("30000000"),
                        BigDecimal("32000000"),
                    ),
                    PortfolioAsset(
                        "cash",
                        "وجه نقد",
                        PortfolioAssetType.CASH,
                        BigDecimal.ONE,
                        currentUnitPriceRial = BigDecimal("50000000"),
                    ),
                ),
            )

        assertDecimalEquals("130100000", result.totalMarketValueRial)
        assertDecimalEquals("75090000", result.totalCostBasisRial)
        assertDecimalEquals("5010000", result.unrealizedProfitLossRial)
        assertEquals(3, result.valuedAssetCount)
        assertEquals(2, result.profitLossAssetCount)
    }

    @Test
    fun `missing prices remain unpriced instead of becoming zero`() {
        val result =
            PortfolioValuator.evaluate(
                listOf(
                    PortfolioAsset(
                        "fund",
                        "تضمین",
                        PortfolioAssetType.FUND,
                        BigDecimal("100"),
                        averageBuyPriceRial = BigDecimal("12000"),
                    ),
                ),
            )

        assertEquals(BigDecimal.ZERO, result.totalMarketValueRial)
        assertEquals(0, result.valuedAssetCount)
        assertEquals(1, result.unpricedAssetCount)
        assertEquals(BigDecimal("1200000"), result.totalCostBasisRial)
        assertEquals(0, result.profitLossAssetCount)
    }

    @Test
    fun `quantity zero is valid and produces zero value`() {
        val result =
            PortfolioValuator.evaluate(
                listOf(
                    PortfolioAsset(
                        "currency",
                        "دلار",
                        PortfolioAssetType.CURRENCY,
                        BigDecimal.ZERO,
                        currentUnitPriceRial = BigDecimal("700000"),
                    ),
                ),
            )

        assertEquals(BigDecimal.ZERO, result.totalMarketValueRial)
        assertEquals(1, result.valuedAssetCount)
    }

    @Test
    fun `rejects negative quantity and prices`() {
        assertFailsWith<IllegalArgumentException> {
            PortfolioAsset("bad", "نامعتبر", PortfolioAssetType.STOCK, BigDecimal("-1"))
        }
        assertFailsWith<IllegalArgumentException> {
            PortfolioAsset(
                "bad",
                "نامعتبر",
                PortfolioAssetType.STOCK,
                BigDecimal.ONE,
                currentUnitPriceRial = BigDecimal("-1"),
            )
        }
    }

    @Test
    fun `rejects duplicate asset identifiers`() {
        val asset = PortfolioAsset("same", "وجه نقد", PortfolioAssetType.CASH, BigDecimal.ONE)
        assertFailsWith<IllegalArgumentException> {
            PortfolioValuator.evaluate(listOf(asset, asset))
        }
    }
}
