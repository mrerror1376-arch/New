package ir.sarmayehyar.domain

data class PeakLevel(val sessions: Int, val peakPrice: Double, val changeFromPeakPercent: Double)

data class PeakRadarReport(
    val price: Double,
    val levels: List<PeakLevel>,
    val support20: Double,
    val volumeRatio: Double?,
)

/** Bourse-tab peak radar: resistance levels taken from sessions before the latest one. */
object PeakRadar {
    private val WINDOWS = listOf(5, 10, 20, 30, 50, 60, 250)
    private const val MINIMUM_HISTORY = 61

    fun evaluate(candles: List<MarketCandle>): PeakRadarReport? {
        val history = candles.filter { it.volume > 0L }.sortedBy { it.closeTime }
        if (history.size < MINIMUM_HISTORY) return null

        // Back-adjust for corporate actions; the latest session keeps its raw price.
        val highs = DoubleArray(history.size)
        val lows = DoubleArray(history.size)
        var factor = 1.0
        for (index in history.indices.reversed()) {
            val candle = history[index]
            highs[index] = candle.high.toDouble() * factor
            lows[index] = candle.low.toDouble() * factor
            val previousClose = candle.previousClose?.toDouble()
            if (index > 0 && previousClose != null && previousClose > 0.0) {
                val rawPrior = history[index - 1].close.toDouble()
                if (rawPrior > 0.0) factor *= previousClose / rawPrior
            }
        }

        val latest = history.last()
        val price = (latest.lastTradePrice ?: latest.close).toDouble()
        if (price <= 0.0) return null
        val end = history.lastIndex

        // A window is reported only when the history fully covers it.
        val levels =
            WINDOWS.filter { end >= it }.map { window ->
                val peak = (end - window until end).maxOf { highs[it] }
                PeakLevel(window, peak, (price / peak - 1.0) * 100.0)
            }
        val averageVolume = (end - 20 until end).map { history[it].volume.toDouble() }.average()
        return PeakRadarReport(
            price = price,
            levels = levels,
            support20 = (history.size - 20..end).minOf { lows[it] },
            volumeRatio = if (averageVolume > 0.0) latest.volume / averageVolume else null,
        )
    }
}

enum class AlertDirection { ABOVE, BELOW }

fun priceAlertReached(
    price: Double,
    target: Double,
    direction: AlertDirection,
): Boolean {
    return price > 0.0 && target > 0.0 &&
        (if (direction == AlertDirection.ABOVE) price >= target else price <= target)
}

/** Normalizes Arabic/Persian letter variants so typed symbols match TSETMC symbols. */
fun normalizeSymbol(value: String): String {
    return value.replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "").trim()
}
