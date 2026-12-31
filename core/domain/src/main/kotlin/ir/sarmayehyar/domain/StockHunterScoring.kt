package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure scoring rules for the Accuracy Flow Focus hunter. Historical OHLC prices
 * are adjusted backward using each session's previous-close ratio before indicators
 * and returns are calculated. Deliberately excludes exit-quality and individual-shareholder percentage
 * metrics: those are separate analytics and must never affect hunter ranking.
 */
enum class HunterHorizon(val resistanceLookback: Int, val minimumHistory: Int) {
    SHORT(10, 15),
    SWING(20, 30),
    POSITIONAL(60, 61),
}

enum class HunterMode { ALL, NEAR_SUPPORT, NEAR_RESISTANCE }

enum class HunterRisk(val minimumTurnoverRial: Double, val stopLossPercent: Double) {
    LOW(500_000_000_000.0, 3.0),
    MEDIUM(200_000_000_000.0, 5.0),
    HIGH(50_000_000_000.0, 8.0),
}

enum class HunterFlowSource { CURRENT_CLIENT_TYPE_SNAPSHOT, DAILY_CLIENT_TYPE_HISTORY, UNAVAILABLE }

enum class HunterFlowValueBasis { PROVIDER_REPORTED, ESTIMATED_FROM_VOLUME_AND_PRICE, UNAVAILABLE }

data class HunterFlow(
    val individualBuyVolume: Long,
    val individualSellVolume: Long,
    val individualBuyCount: Int,
    val individualSellCount: Int,
    val individualBuyValueRial: BigDecimal = BigDecimal.ZERO,
    val individualSellValueRial: BigDecimal = BigDecimal.ZERO,
    val tradingDate: LocalDate? = null,
    val source: HunterFlowSource = HunterFlowSource.UNAVAILABLE,
    val valueBasis: HunterFlowValueBasis = HunterFlowValueBasis.UNAVAILABLE,
) {
    init {
        require(individualBuyVolume >= 0 && individualSellVolume >= 0)
        require(individualBuyCount >= 0 && individualSellCount >= 0)
        require(individualBuyValueRial.signum() >= 0 && individualSellValueRial.signum() >= 0)
    }

    /**
     * The current TSETMC snapshot has receipt time but no source event time.
     * A zero-volume response is therefore not evidence of a valid observation.
     * Counts and volumes must also agree for each side; one-sided trading is
     * allowed, but a non-zero volume without participants is not.
     */
    fun isUsableObservation(): Boolean {
        val hasAnyVolume = individualBuyVolume > 0 || individualSellVolume > 0
        val buyConsistent = (individualBuyVolume > 0) == (individualBuyCount > 0)
        val sellConsistent = (individualSellVolume > 0) == (individualSellCount > 0)
        val buyValueConsistent = (individualBuyVolume > 0) == (individualBuyValueRial.signum() > 0)
        val sellValueConsistent = (individualSellVolume > 0) == (individualSellValueRial.signum() > 0)
        return hasAnyVolume && buyConsistent && sellConsistent &&
            buyValueConsistent && sellValueConsistent
    }
}

enum class HunterBreakoutDirection { RESISTANCE_UP, SUPPORT_DOWN, NONE }

enum class HunterBreakoutStatus { CONFIRMED, FAILED_REJECTION, UNCONFIRMED, UNAVAILABLE }

data class HunterBreakoutAssessment(
    val direction: HunterBreakoutDirection,
    val status: HunterBreakoutStatus,
    val level: Double?,
    val explanation: String,
)

enum class AccumulationDistributionDirection { ACCUMULATION, DISTRIBUTION, NEUTRAL, UNAVAILABLE }

data class AccumulationDistributionSignal(
    val direction: AccumulationDistributionDirection,
    val confidence: Int,
    val fiveSessionVolumeRatio: Double?,
    val fiveSessionReturnPercent: Double?,
    val latestCloseLocation: Double?,
    val netIndividualMoneyRial: Double?,
    val explanation: String,
)

data class HunterScoreBreakdown(
    val flow: Double,
    val volume: Double,
    val relativeStrength: Double,
    val breakout: Double,
    val rsiMacd: Double,
    val ichimoku: Double,
    val turnover: Double,
    val fundamentalNeutral: Double = 50.0,
) {
    fun weightedTotal(): Int {
        // Codal fundamentals account for 25%; technical component proportions are preserved within 75%.
        return (
            flow * 0.2016 +
                volume * 0.0968 +
                relativeStrength * 0.0968 +
                breakout * 0.0968 +
                rsiMacd * 0.0968 +
                ichimoku * 0.0806 +
                turnover * 0.0806 +
                fundamentalNeutral * 0.25
        ).roundToInt().coerceIn(0, 100)
    }
}

data class HunterDecisionExplanation(
    val positiveFactors: List<String>,
    val riskFactors: List<String>,
    val invalidationConditions: List<String>,
)

data class HunterDataProvenance(
    val marketWatchReceivedAt: Instant,
    val marketWatchEventDate: Int?,
    val marketWatchEventTime: Int?,
    val candlesReceivedAt: Instant,
    val clientFlowReceivedAt: Instant,
    val clientFlowTradingDate: LocalDate?,
    val clientFlowSource: HunterFlowSource = HunterFlowSource.UNAVAILABLE,
    val clientFlowValueBasis: HunterFlowValueBasis = HunterFlowValueBasis.UNAVAILABLE,
)

data class StockHunterCandidate(
    val instrumentId: InstrumentId,
    val symbol: String,
    val asOf: Instant,
    val lastPrice: Double,
    val turnoverRial: Double,
    val returnOneWeekPercent: Double?,
    val returnOneMonthPercent: Double?,
    val returnThreeMonthsPercent: Double?,
    val returnSixMonthsPercent: Double?,
    val peak50Sessions: Double,
    val gapToPeakPercent: Double,
    val buyerPower: Double?,
    val netIndividualMoneyRial: Double,
    val volumeRatio: Double,
    val rsi14: Double,
    val support: Double?,
    val resistance: Double?,
    val nearSupport: Boolean,
    val nearResistance: Boolean,
    val compressedBelowResistance: Boolean,
    val breakoutConfirmed: Boolean,
    val score: Int,
    val breakdown: HunterScoreBreakdown,
    val suggestedStopPrice: Double,
    val validSignal: Boolean,
    val provenance: HunterDataProvenance? = null,
    val tradingAssessment: InstrumentTradingAssessment? = null,
    val breakoutAssessment: HunterBreakoutAssessment =
        HunterBreakoutAssessment(
            HunterBreakoutDirection.NONE,
            HunterBreakoutStatus.UNAVAILABLE,
            null,
            "Breakout not assessed",
        ),
    val accumulationDistribution: AccumulationDistributionSignal =
        AccumulationDistributionSignal(
            AccumulationDistributionDirection.UNAVAILABLE,
            0,
            null,
            null,
            null,
            null,
            "Insufficient or unverified data",
        ),
    val decisionExplanation: HunterDecisionExplanation =
        HunterDecisionExplanation(emptyList(), emptyList(), emptyList()),
)

data class HunterInput(
    val instrumentId: InstrumentId,
    val symbol: String,
    val candles: List<MarketCandle>,
    val flow: HunterFlow,
    val turnoverRial: Double,
    /** Live market-watch price; when absent, use the latest completed candle's price. */
    val currentMarketPrice: Double? = null,
    val averageDailyTurnoverRial20: Double?,
    val marketAverageOneMonthReturnPercent: Double?,
    val horizon: HunterHorizon,
    val risk: HunterRisk,
    val mode: HunterMode = HunterMode.ALL,
    val enforceMinimumTurnover: Boolean = true,
)

object StockHunterScoring {
    private const val EPSILON = 1e-9

    /**
     * Independent five-session accumulation/distribution diagnostic.
     * Requires 20 prior completed sessions and same-session dated individual flow.
     * It deliberately does not contribute to HunterScoreBreakdown or ranking.
     */
    private fun accumulationDistribution(
        candles: List<MarketCandle>,
        adjustedClose: List<Double>,
        adjustedHigh: List<Double>,
        adjustedLow: List<Double>,
        flow: HunterFlow,
    ): AccumulationDistributionSignal {
        val unavailable =
            AccumulationDistributionSignal(
                AccumulationDistributionDirection.UNAVAILABLE,
                0,
                null,
                null,
                null,
                null,
                "Insufficient history or dated individual-flow data",
            )
        if (candles.size < 25 || !flow.isUsableObservation() || flow.tradingDate == null) {
            return unavailable
        }
        val latestDate = candles.last().closeTime.atZone(ZoneId.of("Asia/Tehran")).toLocalDate()
        if (flow.tradingDate != latestDate) return unavailable

        val recentStart = candles.lastIndex - 4
        val baselineStart = recentStart - 20
        val baselineVolumes = candles.subList(baselineStart, recentStart).map { it.volume.toDouble() }
        val recentVolumes = candles.subList(recentStart, candles.size).map { it.volume.toDouble() }
        if (baselineVolumes.any { !it.isFinite() || it <= 0.0 } ||
            recentVolumes.any { !it.isFinite() || it <= 0.0 }
        ) {
            return unavailable
        }

        val baselineAverage = baselineVolumes.average()
        val recentAverage = recentVolumes.average()
        val volumeRatio = recentAverage / baselineAverage
        val priceReturn = (adjustedClose.last() / adjustedClose[recentStart] - 1.0) * 100.0
        val range = adjustedHigh.last() - adjustedLow.last()
        if (!volumeRatio.isFinite() || !priceReturn.isFinite() || range <= 0.0) return unavailable
        val closeLocation = (adjustedClose.last() - adjustedLow.last()) / range
        val netMoney = flow.individualBuyValueRial.subtract(flow.individualSellValueRial).toDouble()
        if (!closeLocation.isFinite() || !netMoney.isFinite()) return unavailable

        val highParticipation = volumeRatio >= 1.2
        val accumulation =
            highParticipation && priceReturn >= -1.0 &&
                closeLocation >= 0.60 && netMoney > 0.0
        val distribution =
            highParticipation && priceReturn <= 0.5 &&
                closeLocation <= 0.40 && netMoney < 0.0
        val direction =
            when {
                accumulation -> AccumulationDistributionDirection.ACCUMULATION
                distribution -> AccumulationDistributionDirection.DISTRIBUTION
                else -> AccumulationDistributionDirection.NEUTRAL
            }
        val volumeEvidence = ((volumeRatio - 1.0) / 1.0).coerceIn(0.0, 1.0)
        val priceEvidence = (kotlin.math.abs(priceReturn) / 3.0).coerceIn(0.0, 1.0)
        val closeEvidence =
            when (direction) {
                AccumulationDistributionDirection.ACCUMULATION ->
                    ((closeLocation - 0.5) * 2.0).coerceIn(0.0, 1.0)
                AccumulationDistributionDirection.DISTRIBUTION ->
                    ((0.5 - closeLocation) * 2.0).coerceIn(0.0, 1.0)
                else -> 0.0
            }
        val totalIndividualMoney = flow.individualBuyValueRial.add(flow.individualSellValueRial)
        val flowEvidence =
            (kotlin.math.abs(netMoney) / totalIndividualMoney.toDouble().coerceAtLeast(1.0))
                .coerceIn(0.0, 1.0)
        val confidence =
            if (direction == AccumulationDistributionDirection.NEUTRAL) {
                0
            } else {
                (volumeEvidence * 30.0 + priceEvidence * 20.0 + closeEvidence * 25.0 + flowEvidence * 25.0)
                    .roundToInt().coerceIn(0, 100)
            }
        val explanation =
            when (direction) {
                AccumulationDistributionDirection.ACCUMULATION ->
                    "High participation, resilient price, strong close and positive individual net flow"
                AccumulationDistributionDirection.DISTRIBUTION ->
                    "High participation, weak price/close and negative individual net flow"
                else -> "Volume, price action, close location and individual flow do not align"
            }
        return AccumulationDistributionSignal(
            direction,
            confidence,
            volumeRatio,
            priceReturn,
            closeLocation,
            netMoney,
            explanation,
        )
    }

    /**
     * Classifies a pivot break using the latest candle only. A close beyond the
     * level with at least 1.2x prior-20-session volume confirms the break;
     * an intraday pierce that closes back across the level is a failed rejection.
     * This diagnostic is independent of the ranking score.
     */
    private fun assessBreakout(
        candles: List<MarketCandle>,
        close: List<Double>,
        high: List<Double>,
        low: List<Double>,
        volume: List<Double>,
        supportLevels: List<Double>,
        resistanceLevels: List<Double>,
    ): HunterBreakoutAssessment {
        if (candles.size < 22) {
            return HunterBreakoutAssessment(
                HunterBreakoutDirection.NONE,
                HunterBreakoutStatus.UNAVAILABLE,
                null,
                "Insufficient history for breakout confirmation",
            )
        }
        val previousClose = close[close.lastIndex - 1]
        val latestClose = close.last()
        val latestHigh = high.last()
        val latestLow = low.last()
        val resistance = resistanceLevels.filter { it > previousClose }.minOrNull()
        val support = supportLevels.filter { it < previousClose }.maxOrNull()
        val resistancePierced = resistance != null && latestHigh > resistance
        val supportPierced = support != null && latestLow < support
        if (resistancePierced && supportPierced) {
            return HunterBreakoutAssessment(
                HunterBreakoutDirection.NONE,
                HunterBreakoutStatus.UNAVAILABLE,
                null,
                "Both sides of the recent range were pierced; direction is ambiguous",
            )
        }
        if (!resistancePierced && !supportPierced) {
            return HunterBreakoutAssessment(
                HunterBreakoutDirection.NONE,
                HunterBreakoutStatus.UNCONFIRMED,
                null,
                "No confirmed pivot level was crossed by the latest candle",
            )
        }
        val priorVolumeAverage = volume.dropLast(1).takeLast(20).average()
        val volumeConfirmed =
            priorVolumeAverage > 0.0 && volume.last() / priorVolumeAverage >= 1.2
        if (resistancePierced && resistance != null) {
            val closedAbove = latestClose > resistance
            val status =
                when {
                    !closedAbove -> HunterBreakoutStatus.FAILED_REJECTION
                    volumeConfirmed -> HunterBreakoutStatus.CONFIRMED
                    else -> HunterBreakoutStatus.UNCONFIRMED
                }
            val explanation =
                when (status) {
                    HunterBreakoutStatus.CONFIRMED ->
                        "Close moved above resistance with at least 1.2x prior volume"
                    HunterBreakoutStatus.FAILED_REJECTION ->
                        "Price pierced resistance intraday but closed back below it"
                    else -> "Close is above resistance but volume confirmation is insufficient"
                }
            return HunterBreakoutAssessment(
                HunterBreakoutDirection.RESISTANCE_UP,
                status,
                resistance,
                explanation,
            )
        }
        if (supportPierced && support != null) {
            val closedBelow = latestClose < support
            val status =
                when {
                    !closedBelow -> HunterBreakoutStatus.FAILED_REJECTION
                    volumeConfirmed -> HunterBreakoutStatus.CONFIRMED
                    else -> HunterBreakoutStatus.UNCONFIRMED
                }
            val explanation =
                when (status) {
                    HunterBreakoutStatus.CONFIRMED ->
                        "Close moved below support with at least 1.2x prior volume"
                    HunterBreakoutStatus.FAILED_REJECTION ->
                        "Price pierced support intraday but closed back above it"
                    else -> "Close is below support but volume confirmation is insufficient"
                }
            return HunterBreakoutAssessment(
                HunterBreakoutDirection.SUPPORT_DOWN,
                status,
                support,
                explanation,
            )
        }
        return HunterBreakoutAssessment(
            HunterBreakoutDirection.NONE,
            HunterBreakoutStatus.UNAVAILABLE,
            null,
            "Breakout evidence is incomplete",
        )
    }

    private fun buildDecisionExplanation(
        breakdown: HunterScoreBreakdown,
        usableFlow: Boolean,
        netMoney: Double,
        buyerPower: Double?,
        volumeRatio: Double,
        rsi: Double,
        validSignal: Boolean,
        breakoutAssessment: HunterBreakoutAssessment,
        support: Double?,
        resistance: Double?,
        nearSupport: Boolean,
        nearResistance: Boolean,
        suggestedStopPrice: Double,
    ): HunterDecisionExplanation {
        val positive = mutableListOf<String>()
        val risks = mutableListOf<String>()
        val invalidations = mutableListOf<String>()
        val components =
            listOf(
                "جریان پول حقیقی" to breakdown.flow,
                "حجم" to breakdown.volume,
                "قدرت نسبی" to breakdown.relativeStrength,
                "موقعیت شکست" to breakdown.breakout,
                "مومنتوم" to breakdown.rsiMacd,
                "ابر ایچیموکو" to breakdown.ichimoku,
                "ارزش معاملات" to breakdown.turnover,
                "بنیادی کدال" to breakdown.fundamentalNeutral,
            )
        components.forEach { (label, value) ->
            when {
                value >= 60.0 -> positive += label + ": مؤلفهٔ تقویت‌کننده (" + value.toInt() + "/100)"
                value <= 40.0 -> risks += label + ": مؤلفهٔ تضعیف‌کننده (" + value.toInt() + "/100)"
            }
        }
        if (breakdown.relativeStrength == 50.0) {
            risks += "قدرت نسبی خنثی است؛ benchmark رسمی هم‌تاریخ هنوز تأیید نشده"
        }
        if (!usableFlow) {
            risks += "دادهٔ معتبر جریان پول حقیقی در امتیاز این نماد موجود نیست"
        } else if (netMoney < 0.0) {
            risks += "خالص پول حقیقی منفی است"
        } else if (buyerPower != null && buyerPower <= 1.0) {
            risks += "قدرت خریدار حقیقی از فروشنده بیشتر نیست"
        }
        if (volumeRatio < 1.0) risks += "حجم آخرین جلسه پایین‌تر از میانگین ۲۰ جلسه است"
        if (rsi >= 70.0) risks += "RSI در محدودهٔ داغ است؛ ریسک کشیدگی قیمت وجود دارد"
        if (validSignal) {
            positive += "شرایط فعلی سیگنال ترکیبی Hunter برقرار است"
        } else {
            risks += "شرایط سیگنال ترکیبی Hunter کامل نیست؛ امتیاز به‌تنهایی تأیید خرید نیست"
        }
        when (breakoutAssessment.status) {
            HunterBreakoutStatus.CONFIRMED ->
                if (breakoutAssessment.direction == HunterBreakoutDirection.RESISTANCE_UP) {
                    positive += "شکست مقاومت با تأیید بسته‌شدن و حجم ثبت شده"
                } else if (breakoutAssessment.direction == HunterBreakoutDirection.SUPPORT_DOWN) {
                    risks += "شکست حمایت به سمت پایین تأیید شده"
                }
            HunterBreakoutStatus.FAILED_REJECTION ->
                risks += "عبور درون‌روزی از سطح با بسته‌شدن ناموفق همراه بوده"
            HunterBreakoutStatus.UNCONFIRMED ->
                risks += "شکست سطح هنوز تأیید نشده است"
            HunterBreakoutStatus.UNAVAILABLE -> Unit
        }
        if (nearSupport && support != null) {
            val supportToman =
                BigDecimal.valueOf(support)
                    .movePointLeft(1)
                    .stripTrailingZeros()
                    .toPlainString()
            invalidations += "بسته‌شدن روزانه زیر حمایت معتبر " + supportToman + " تومان"
        }
        if (nearResistance && resistance != null) {
            val resistanceToman =
                BigDecimal.valueOf(resistance)
                    .movePointLeft(1)
                    .stripTrailingZeros()
                    .toPlainString()
            invalidations += "ناتوانی در تثبیت بالای مقاومت معتبر " + resistanceToman + " تومان"
        }
        if (breakoutAssessment.status == HunterBreakoutStatus.CONFIRMED &&
            breakoutAssessment.direction == HunterBreakoutDirection.RESISTANCE_UP &&
            breakoutAssessment.level != null
        ) {
            invalidations += "بسته‌شدن مجدد زیر مقاومت شکسته‌شده " +
                BigDecimal.valueOf(breakoutAssessment.level)
                    .movePointLeft(1)
                    .stripTrailingZeros()
                    .toPlainString() + " تومان"
        }
        invalidations += "رسیدن قیمت به حد زیان محاسباتی " +
            BigDecimal.valueOf(suggestedStopPrice)
                .movePointLeft(1)
                .stripTrailingZeros()
                .toPlainString() + " تومان؛ بازبینی سناریو لازم است"
        return HunterDecisionExplanation(
            positiveFactors = positive.distinct(),
            riskFactors = risks.distinct(),
            invalidationConditions = invalidations.distinct(),
        )
    }

    /**
     * CAN SLIM's 25% quarterly EPS growth threshold maps to 75/100.
     * Missing or unverified Codal growth stays neutral at 50; it is never
     * interpreted as zero growth or as a failed fundamental result.
     */
    fun fundamentalScoreFromEpsGrowth(growthPercent: Double?): Double =
        growthPercent
            ?.takeIf { it.isFinite() }
            ?.let { (50.0 + it).coerceIn(0.0, 100.0) }
            ?: 50.0

    /** Applies a verified Codal EPS growth result and recalculates the total score. */
    fun applyFundamentalScore(
        candidate: StockHunterCandidate,
        epsGrowthPercent: Double?,
    ): StockHunterCandidate {
        val updatedBreakdown =
            candidate.breakdown.copy(
                fundamentalNeutral = fundamentalScoreFromEpsGrowth(epsGrowthPercent),
            )
        return candidate.copy(
            breakdown = updatedBreakdown,
            score = updatedBreakdown.weightedTotal(),
        )
    }

    /**
     * Calculates one symbol's one-month return on the same adjusted-price basis
     * used by evaluate(). The controller averages these values to build a
     * market-wide, equal-weight benchmark for relative-strength scoring.
     */
    fun oneMonthReturnPercent(
        sourceCandles: List<MarketCandle>,
        currentMarketPrice: Double? = null,
    ): Double? {
        if (currentMarketPrice?.let { !it.isFinite() || it <= 0.0 } == true) return null
        val candles = sourceCandles.filter { it.volume > 0 }.sortedBy { it.closeTime }
        if (candles.size <= 20) return null
        val instrumentId = candles.first().instrumentId
        if (candles.any { it.instrumentId != instrumentId || it.interval != CandleInterval.ONE_DAY }) return null
        if (candles.zipWithNext().any { (previous, current) ->
                !current.closeTime.isAfter(previous.closeTime) || current.openTime.isBefore(previous.closeTime)
            }
        ) {
            return null
        }
        val rawClose = candles.map { it.close.toDouble() }
        if (rawClose.any { !it.isFinite() || it <= 0.0 }) return null
        val adjustedClose = MutableList(candles.size) { 0.0 }
        var adjustmentFactor = 1.0
        for (index in candles.indices.reversed()) {
            adjustedClose[index] = rawClose[index] * adjustmentFactor
            if (index > 0) {
                val previousClose = candles[index].previousClose?.toDouble()
                val priorRawClose = rawClose[index - 1]
                if (previousClose != null && previousClose.isFinite() && previousClose > 0.0) {
                    adjustmentFactor *= previousClose / priorRawClose
                }
            }
        }
        if (!adjustmentFactor.isFinite() || adjustedClose.any { !it.isFinite() || it <= 0.0 }) return null
        val lastCandle = candles.last()
        val reportedTradePrice = lastCandle.lastTradePrice?.toDouble()
        if (reportedTradePrice != null && !reportedTradePrice.isFinite()) return null
        val historicalTradePrice = reportedTradePrice?.takeIf { it > 0.0 }
        if (historicalTradePrice != null &&
            (historicalTradePrice < lastCandle.low.toDouble() || historicalTradePrice > lastCandle.high.toDouble())
        ) {
            return null
        }
        val current = currentMarketPrice ?: historicalTradePrice ?: adjustedClose.last()
        val baseline = adjustedClose[adjustedClose.lastIndex - 20]
        if (!current.isFinite() || current <= 0.0 || baseline <= 0.0) return null
        return ((current / baseline) - 1.0).times(100.0).takeIf { it.isFinite() }
    }

    fun evaluate(input: HunterInput): StockHunterCandidate? {
        // Never score malformed numeric inputs. BigDecimal.toDouble() can
        // overflow to Infinity, while NaN can silently bypass ordinary comparisons.
        if (!input.turnoverRial.isFinite() || input.turnoverRial <= 0.0) return null
        if (input.currentMarketPrice?.let { !it.isFinite() || it <= 0.0 } == true) return null
        if (input.marketAverageOneMonthReturnPercent?.isFinite() == false) return null
        if (input.averageDailyTurnoverRial20?.isFinite() == false) return null

        // Match Accuracy: missing or unusable live client-flow data neutralizes
        // this component; it must not discard an otherwise valid instrument.
        val usableFlow = input.flow.isUsableObservation()

        // Accuracy's history adapter excludes zero-volume placeholder/halt rows.
        val candles = input.candles.filter { it.volume > 0 }.sortedBy { it.closeTime }
        if (input.symbol.isBlank() || candles.size < input.horizon.minimumHistory) return null
        if (candles.any { it.instrumentId != input.instrumentId || it.interval != CandleInterval.ONE_DAY }) return null
        if (candles.zipWithNext().any { (a, b) ->
                !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
            }
        ) {
            return null
        }
        if (candles.any { candle ->
                val open = candle.open.toDouble()
                val high = candle.high.toDouble()
                val low = candle.low.toDouble()
                val close = candle.close.toDouble()
                val volume = candle.volume.toDouble()
                !open.isFinite() || !high.isFinite() || !low.isFinite() ||
                    !close.isFinite() || !volume.isFinite() ||
                    open <= 0.0 || high <= 0.0 || low <= 0.0 || close <= 0.0 ||
                    high < low || high < max(open, close) || low > min(open, close)
            }
        ) {
            return null
        }

        val rawClose = candles.map { it.close.toDouble() }
        val rawHigh = candles.map { it.high.toDouble() }
        val rawLow = candles.map { it.low.toDouble() }
        // Match Accuracy.adjusted(): walk backward and apply each session's
        // previous-close ratio to all earlier OHLC prices.
        val close = MutableList(candles.size) { 0.0 }
        val high = MutableList(candles.size) { 0.0 }
        val low = MutableList(candles.size) { 0.0 }
        var adjustmentFactor = 1.0
        for (index in candles.indices.reversed()) {
            close[index] = rawClose[index] * adjustmentFactor
            high[index] = rawHigh[index] * adjustmentFactor
            low[index] = rawLow[index] * adjustmentFactor
            if (index > 0) {
                val previousClose = candles[index].previousClose?.toDouble()
                val priorRawClose = rawClose[index - 1]
                if (previousClose != null && previousClose > 0.0 && priorRawClose > 0.0) {
                    adjustmentFactor *= previousClose / priorRawClose
                }
            }
        }
        if (!adjustmentFactor.isFinite() ||
            close.any { !it.isFinite() || it <= 0.0 } ||
            high.any { !it.isFinite() || it <= 0.0 } ||
            low.any { !it.isFinite() || it <= 0.0 }
        ) {
            return null
        }

        val volume = candles.map { it.volume.toDouble() }
        if (volume.any { !it.isFinite() || it <= 0.0 }) return null
        val lastIndex = candles.lastIndex
        // Match Accuracy's current-price selection: pDrCotVal first, then pClosing.
        // The latest bar's adjustment factor is 1, so its reported trade price is
        // already on the current price basis.
        val rawLastTradePrice = candles[lastIndex].lastTradePrice?.toDouble()
        if (rawLastTradePrice != null && !rawLastTradePrice.isFinite()) return null
        val historicalLastTradePrice = rawLastTradePrice?.takeIf { it > 0.0 }
        if (historicalLastTradePrice != null) {
            val latestLow = candles[lastIndex].low.toDouble()
            val latestHigh = candles[lastIndex].high.toDouble()
            if (historicalLastTradePrice < latestLow || historicalLastTradePrice > latestHigh) return null
        }
        // A live market-watch quote belongs to the current session, not the last completed candle.
        val last = input.currentMarketPrice ?: historicalLastTradePrice ?: close[lastIndex]
        val resistanceEnd = lastIndex - 3
        val resistanceStart = max(0, resistanceEnd - input.horizon.resistanceLookback)
        if (resistanceEnd - resistanceStart < 5) return null
        // A pivot is confirmed only when it is an extremum against two candles
        // on both sides. Require a strict move on each side so flat ranges do not
        // manufacture dozens of false support/resistance levels.
        val historicalSupportPivotLevels =
            (resistanceStart + 2 until resistanceEnd - 2)
                .filter { index ->
                    (index - 2..index + 2).all { neighbor -> low[index] <= low[neighbor] } &&
                        (index - 2 until index).any { neighbor -> low[index] < low[neighbor] } &&
                        (index + 1..index + 2).any { neighbor -> low[index] < low[neighbor] }
                }
                .map { low[it] }
        val historicalResistancePivotLevels =
            (resistanceStart + 2 until resistanceEnd - 2)
                .filter { index ->
                    (index - 2..index + 2).all { neighbor -> high[index] >= high[neighbor] } &&
                        (index - 2 until index).any { neighbor -> high[index] > high[neighbor] } &&
                        (index + 1..index + 2).any { neighbor -> high[index] > high[neighbor] }
                }
                .map { high[it] }
        val supportPivotLevels = historicalSupportPivotLevels.filter { it < last }
        val resistancePivotLevels = historicalResistancePivotLevels.filter { it > last }
        // Missing pivots stay missing. Do not relabel the range's absolute low/high
        // as structural levels; ALL mode remains eligible without either level.
        val support = supportPivotLevels.maxOrNull()
        val resistance = resistancePivotLevels.minOrNull()
        val technicalResistance =
            resistance ?: high.subList(resistanceStart, resistanceEnd).maxOrNull() ?: return null
        val peak50 = high.subList(max(0, lastIndex - 50), lastIndex).maxOrNull() ?: return null
        if (technicalResistance <= 0.0 || peak50 <= 0.0) return null

        val gap = (1.0 - last / peak50) * 100.0
        // Volatility-adaptive proximity: use 1.25x ATR(14), with a 1.5% price floor.
        // The closer valid pivot wins if both levels fall inside the tolerance.
        val atr14 =
            average(
                (lastIndex - 13..lastIndex).map { index ->
                    val previousClose = if (index > 0) close[index - 1] else close[index]
                    max(
                        high[index] - low[index],
                        max(abs(high[index] - previousClose), abs(low[index] - previousClose)),
                    )
                },
            )
        if (!atr14.isFinite() || atr14 <= 0.0) return null
        val proximity = max(atr14 * 1.25, last * 0.015)
        val supportDistance = support?.let { last - it }
        val resistanceDistance = resistance?.let { it - last }
        val nearSupport =
            supportDistance != null && supportDistance >= 0.0 &&
                supportDistance <= proximity &&
                (resistanceDistance == null || supportDistance <= resistanceDistance)
        val nearResistance =
            resistanceDistance != null && resistanceDistance >= 0.0 &&
                resistanceDistance <= proximity &&
                (supportDistance == null || resistanceDistance < supportDistance)
        val rsi = rsi(close, 14)
        if (input.enforceMinimumTurnover && input.turnoverRial < input.risk.minimumTurnoverRial) return null
        if (input.risk == HunterRisk.LOW && rsi > 70.0) return null
        val selected =
            when (input.mode) {
                HunterMode.NEAR_SUPPORT -> nearSupport
                HunterMode.NEAR_RESISTANCE -> nearResistance
                HunterMode.ALL -> true
            }
        if (!selected) return null

        val buy = if (usableFlow) input.flow.individualBuyVolume.toDouble() else 0.0
        val sell = if (usableFlow) input.flow.individualSellVolume.toDouble() else 0.0
        val buyValue = if (usableFlow) input.flow.individualBuyValueRial.toDouble() else 0.0
        val sellValue = if (usableFlow) input.flow.individualSellValueRial.toDouble() else 0.0
        val totalValue = buyValue + sellValue
        val buyerPower =
            averagePerBuyer(buy, input.flow.individualBuyCount)
                ?.let { buyAverage ->
                    averagePerBuyer(sell, input.flow.individualSellCount)?.let { sellAverage ->
                        if (sellAverage > 0) buyAverage / sellAverage else null
                    }
                }
        // Score real natural-person traded value; participant power remains volume per buyer.
        var flowScore =
            if (usableFlow && totalValue > 0.0) {
                clamp(50.0 + (buyValue - sellValue) / totalValue * 50.0)
            } else {
                50.0
            }
        if (buyerPower != null) flowScore = clamp(flowScore + clamp((buyerPower - 1.0) * 12.0, -20.0, 20.0))

        val volumeAverage = average(volume.subList(max(0, lastIndex - 20), lastIndex))
        val volumeRatio = if (volumeAverage > 0) volume[lastIndex] / volumeAverage else 0.0
        val returns1w = returnPercent(close, 5, last)
        val returns1m = returnPercent(close, 20, last)
        val returns3m = returnPercent(close, 60, last)
        val returns6m = returnPercent(close, 120, last)
        // Accuracy's Flow Focus uses simple averages of the last 12 and 26 closes here.
        val ema12 = average(close.takeLast(12))
        val ema26 = average(close.takeLast(26))
        val macdScore = if (ema26 > 0) clamp(50.0 + (ema12 / ema26 - 1.0) * 900.0) else 50.0
        val momentumScore = clamp((rsi - 30.0) * 2.5) * 0.5 + macdScore * 0.5
        val tenkan = (high.takeLast(9).maxOrNull()!! + low.takeLast(9).minOrNull()!!) / 2.0
        val kijun = (high.takeLast(26).maxOrNull()!! + low.takeLast(26).minOrNull()!!) / 2.0
        val spanA = (tenkan + kijun) / 2.0
        val spanB = (high.takeLast(52).maxOrNull()!! + low.takeLast(52).minOrNull()!!) / 2.0
        val cloudTop = max(spanA, spanB)
        // Accuracy uses current traded value divided by the previous 20-session
        // average traded value. If that history is unavailable, use neutral 50.
        val historicalTurnoverAverage =
            input.averageDailyTurnoverRial20?.takeIf { it > 0.0 }
                ?: averagePreviousTurnoverRial20(candles)
        val turnoverRatio = historicalTurnoverAverage?.let { input.turnoverRial / it }
        val turnoverScore = turnoverRatio?.let { clamp(50.0 + (it - 1.0) * 25.0) } ?: 50.0
        val breakoutRatio = last / technicalResistance
        val cloudRatio = if (cloudTop > 0.0) last / cloudTop else 1.0
        val breakout = last >= technicalResistance * 1.02
        val compression = (lastIndex - 3 until lastIndex).all { high[it] <= technicalResistance * 1.005 }
        val netMoney = buyValue - sellValue
        val suggestedStopPrice = last * (1.0 - input.risk.stopLossPercent / 100.0)

        // Finite source values do not guarantee finite derived values: division,
        // averaging, and subtraction can still overflow Double. Reject
        // such candidates rather than ranking or formatting fabricated infinities.
        val derivedMetrics =
            listOfNotNull(
                last, support, resistance, peak50, gap, atr14, proximity, rsi, volumeRatio,
                returns1w, returns1m, returns3m, returns6m,
                buyValue, sellValue, totalValue, buyerPower, flowScore, ema12, ema26, macdScore, momentumScore,
                tenkan, kijun, spanA, spanB, cloudTop, turnoverRatio,
                breakoutRatio, cloudRatio, netMoney, suggestedStopPrice,
            )
        if (derivedMetrics.any { !it.isFinite() }) return null

        // Validate raw score expressions before clamping. coerceIn() can turn
        // positive/negative infinity into an apparently valid 100/0 score.
        // A mean return of scanned symbols is not a verified index or industry benchmark.
        // Keep relative strength neutral until comparable official benchmark history is supplied.
        val relativeStrengthRaw = 50.0
        val volumeRaw = 50.0 + ln(max(volumeRatio, 0.05)) * 28.0
        val breakoutRaw = 50.0 + (breakoutRatio - 1.0) * 500.0
        val ichimokuRaw = if (cloudTop > 0) 50.0 + (cloudRatio - 1.0) * 350.0 else 50.0
        val rawScores =
            listOf(
                flowScore,
                volumeRaw,
                relativeStrengthRaw,
                breakoutRaw,
                momentumScore,
                ichimokuRaw,
                turnoverScore,
            )
        if (rawScores.any { !it.isFinite() }) return null

        val breakdown =
            HunterScoreBreakdown(
                flow = flowScore,
                volume = clamp(volumeRaw),
                // Without a verified market-index series, keep relative strength neutral.
                relativeStrength = clamp(relativeStrengthRaw),
                breakout = clamp(breakoutRaw),
                rsiMacd = momentumScore,
                ichimoku = clamp(ichimokuRaw),
                turnover = turnoverScore,
            )
        val score = breakdown.weightedTotal()
        val validSignal =
            breakout && compression && volumeRatio >= 1.5 &&
                netMoney > 0.0 && (buyerPower ?: 0.0) > 1.0

        val breakoutAssessment =
            assessBreakout(
                candles,
                close,
                high,
                low,
                volume,
                historicalSupportPivotLevels,
                historicalResistancePivotLevels,
            )

        val accumulationDistribution =
            accumulationDistribution(
                candles,
                close,
                high,
                low,
                input.flow,
            )
        val decisionExplanation =
            buildDecisionExplanation(
                breakdown,
                usableFlow,
                netMoney,
                buyerPower,
                volumeRatio,
                rsi,
                validSignal,
                breakoutAssessment,
                support,
                resistance,
                nearSupport,
                nearResistance,
                suggestedStopPrice,
            )

        return StockHunterCandidate(
            instrumentId = input.instrumentId,
            symbol = input.symbol,
            asOf = candles.last().closeTime,
            lastPrice = last,
            turnoverRial = input.turnoverRial,
            returnOneWeekPercent = returns1w,
            returnOneMonthPercent = returns1m,
            returnThreeMonthsPercent = returns3m,
            returnSixMonthsPercent = returns6m,
            peak50Sessions = peak50,
            gapToPeakPercent = gap,
            buyerPower = buyerPower,
            netIndividualMoneyRial = netMoney,
            volumeRatio = volumeRatio,
            rsi14 = rsi,
            support = support,
            resistance = resistance,
            nearSupport = nearSupport,
            nearResistance = nearResistance,
            compressedBelowResistance = compression,
            breakoutConfirmed = breakout,
            score = score,
            breakdown = breakdown,
            suggestedStopPrice = suggestedStopPrice,
            validSignal = validSignal,
            breakoutAssessment = breakoutAssessment,
            accumulationDistribution = accumulationDistribution,
            decisionExplanation = decisionExplanation,
        )
    }

    private fun reversal(
        currentPrice: Double,
        close: List<Double>,
        high: List<Double>,
        currentRsi: Double,
    ): Boolean {
        val peak = high.takeLast(60).maxOrNull() ?: return false
        val pastRsi =
            (0..9).mapNotNull { offset ->
                if (close.size - offset >= 15) rsi(close.dropLast(offset), 14) else null
            }.minOrNull() ?: return false
        return currentPrice <= peak * 0.9 && pastRsi < 40.0 &&
            currentRsi > pastRsi && close.last() > average(close.takeLast(5))
    }

    private fun averagePerBuyer(
        volume: Double,
        count: Int,
    ): Double? = if (count > 0 && volume > 0) volume / count else null

    private fun returnPercent(
        values: List<Double>,
        periods: Int,
        currentPrice: Double,
    ): Double? {
        if (values.size <= periods || values[values.lastIndex - periods] <= 0) return null
        return (currentPrice / values[values.lastIndex - periods] - 1.0) * 100.0
    }

    private fun average(values: List<Double>): Double = if (values.isEmpty()) 0.0 else values.average()

    /** Uses exactly the previous 20 completed daily candles; partial baselines stay unavailable. */
    private fun averagePreviousTurnoverRial20(candles: List<MarketCandle>): Double? {
        if (candles.size < 20) return null
        val previousTwenty = candles.takeLast(20)
        val values = previousTwenty.map { it.tradedValueRial ?: return null }
        if (values.any { it.signum() <= 0 }) return null
        val total = values.fold(BigDecimal.ZERO) { sum, value -> sum.add(value) }
        val average = total.divide(BigDecimal.valueOf(20L), java.math.MathContext.DECIMAL128).toDouble()
        return average.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun rsi(
        values: List<Double>,
        period: Int,
    ): Double {
        var gains = 0.0
        var losses = 0.0
        for (index in 1 until values.size) {
            val delta = values[index] - values[index - 1]
            val divisor = min(index, period).toDouble()
            gains += (max(delta, 0.0) - gains) / divisor
            losses += (max(-delta, 0.0) - losses) / divisor
        }
        return if (gains + losses <= EPSILON) 50.0 else 100.0 * gains / (gains + losses)
    }

    private fun clamp(
        value: Double,
        lower: Double = 0.0,
        upper: Double = 100.0,
    ): Double = value.coerceIn(lower, upper)
}
