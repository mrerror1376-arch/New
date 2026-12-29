package ir.sarmayehyar.domain

import kotlin.math.roundToInt

data class SuggestionPart(val title: String, val weight: Int, val passed: Int, val known: Int)

data class Suggestion(val symbol: String, val score: Int, val coverage: Int, val parts: List<SuggestionPart>)

/** Weighted score of the Bourse tab. Unknown criteria lower coverage instead of counting as failures. */
object SuggestionScoring {
    fun evaluate(
        symbol: String,
        candles: List<MarketCandle>,
        flow: HunterFlow?,
        epsGrowth: Double?,
        netProfitGrowth: Double?,
    ): Suggestion? {
        val history = candles.filter { it.volume > 0L }.sortedBy { it.closeTime }
        if (history.size < 121) return null
        val highs = DoubleArray(history.size)
        val lows = DoubleArray(history.size)
        val closes = DoubleArray(history.size)
        var factor = 1.0
        for (i in history.indices.reversed()) {
            highs[i] = history[i].high.toDouble() * factor
            lows[i] = history[i].low.toDouble() * factor
            closes[i] = history[i].close.toDouble() * factor
            val previous = history[i].previousClose?.toDouble()
            if (i > 0 && previous != null && previous > 0.0) {
                val raw = history[i - 1].close.toDouble()
                if (raw > 0.0) factor *= previous / raw
            }
        }
        val last = closes.last()
        val ma20 = closes.takeLast(20).average()
        val ma50 = closes.takeLast(50).average()

        fun mid(
            size: Int,
            end: Int,
        ): Double {
            val range = end - size until end
            val high = range.maxOf { highs[it] }
            val low = range.minOf { lows[it] }
            return (high + low) / 2.0
        }

        val cloudEnd = history.size - 26
        val cloud = maxOf((mid(9, cloudEnd) + mid(26, cloudEnd)) / 2, mid(52, cloudEnd))
        val rsi = TechnicalIndicators.rsi(closes.toList())
        val volumes = history.map { it.volume.toDouble() }

        val inflow = flow?.takeIf { it.individualBuyVolume > 0L && it.individualSellVolume > 0L }
        val money = inflow?.let { it.individualBuyVolume > it.individualSellVolume }
        val power =
            inflow?.takeIf { it.individualBuyCount > 0 && it.individualSellCount > 0 }?.let {
                it.individualBuyVolume.toDouble() / it.individualBuyCount >
                    it.individualSellVolume.toDouble() / it.individualSellCount
            }

        fun part(
            title: String,
            weight: Int,
            vararg checks: Boolean?,
        ) = SuggestionPart(
            title,
            weight,
            checks.count { it == true },
            checks.count { it != null },
        )

        val parts =
            listOf(
                part(
                    "روند سوددهی",
                    15,
                    netProfitGrowth?.let { it > 0 },
                    netProfitGrowth?.let { it >= 10 },
                ),
                part(
                    "روند قیمت",
                    20,
                    last > ma20,
                    ma20 > ma50,
                    last > cloud,
                    rsi?.let { it in 40.0..70.0 },
                ),
                part(
                    "CAN SLIM",
                    20,
                    epsGrowth?.let { it >= 25 },
                    last >= 0.9 * highs.takeLast(250).max(),
                    volumes.takeLast(5).average() >= 1.4 * volumes.takeLast(50).average(),
                    inflow?.let { it.individualSellVolume > it.individualBuyVolume },
                ),
                part("پول حقیقی", 15, money, power),
            )
        val available = parts.filter { it.known > 0 }
        val weight = available.sumOf { it.weight }
        if (weight == 0) return null
        val points = available.sumOf { it.weight.toDouble() * it.passed / it.known }
        // Coverage is out of 100; the 30-point balance-sheet block is not implemented yet.
        return Suggestion(symbol, (points / weight * 100).roundToInt(), weight, parts)
    }
}
