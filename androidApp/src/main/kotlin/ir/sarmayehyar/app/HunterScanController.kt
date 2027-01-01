package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.MarketInstrumentKind
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterDataProvenance
import ir.sarmayehyar.domain.HunterFlow
import ir.sarmayehyar.domain.HunterFlowSource
import ir.sarmayehyar.domain.HunterFlowValueBasis
import ir.sarmayehyar.domain.HunterHorizon
import ir.sarmayehyar.domain.HunterInput
import ir.sarmayehyar.domain.HunterMode
import ir.sarmayehyar.domain.HunterRisk
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.InstrumentTradingCondition
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.StockHunterCandidate
import ir.sarmayehyar.domain.StockHunterScoring
import ir.sarmayehyar.domain.TechnicalIndicators
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Schedules a callback on the Android main thread and can cancel it. */
fun interface HunterScanCancellation {
    fun cancel()
}

fun interface HunterScanTimeoutScheduler {
    fun schedule(
        delayMillis: Long,
        task: () -> Unit,
    ): HunterScanCancellation
}

private fun neutralHunterFlow() = HunterFlow(0L, 0L, 0, 0)

private fun Long.toIntExact(): Int {
    if (this < 0L || this > Int.MAX_VALUE) throw ArithmeticException("Count outside Int range")
    return toInt()
}

private class MainThreadHunterScanTimeoutScheduler : HunterScanTimeoutScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun schedule(
        delayMillis: Long,
        task: () -> Unit,
    ): HunterScanCancellation {
        val runnable = Runnable(task)
        handler.postDelayed(runnable, delayMillis)
        return HunterScanCancellation { handler.removeCallbacks(runnable) }
    }
}

interface HunterScanGateway {
    fun fetchInstrumentDetails(
        instrumentId: InstrumentId,
        callback: (ProviderResult<InstrumentDetails>) -> Unit,
    ) {
        callback(
            ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.PROVIDER_UNAVAILABLE,
                    "Instrument details are not supported by this gateway",
                    Instant.now(),
                    false,
                ),
            ),
        )
    }

    fun fetchMarketWatch(
        query: MarketWatchQuery = MarketWatchQuery(),
        callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit,
    )

    fun fetchDailyCandles(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit,
    )

    fun fetchTradingAssessment(
        instrumentId: InstrumentId,
        callback: (ProviderResult<InstrumentTradingAssessment>) -> Unit,
    ) {
        callback(
            ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.PROVIDER_UNAVAILABLE,
                    "Trading-status validation is not supported by this gateway",
                    Instant.now(),
                    false,
                ),
            ),
        )
    }

    fun fetchClientTypeHistory(
        instrumentId: InstrumentId,
        fromDate: LocalDate,
        throughDate: LocalDate,
        callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit,
    )

    /**
     * Current-day client activity, matching Accuracy's GetClientType snapshot.
     * The default adapter is retained for lightweight fake gateways in tests;
     * Android overrides it with the live snapshot endpoint.
     */
    fun fetchCurrentClientFlow(
        quote: MarketWatchQuote,
        callback: (ProviderResult<HunterFlow>) -> Unit,
    ) {
        val throughDate =
            quote.receivedAt.atZone(ZoneId.of("Asia/Tehran")).toLocalDate()
        fetchClientTypeHistory(quote.instrumentId, throughDate.minusDays(14), throughDate) { result ->
            val receivedAt =
                when (result) {
                    is ProviderResult.Success -> result.receivedAt
                    is ProviderResult.Failure -> result.error.occurredAt
                }
            val latest =
                (result as? ProviderResult.Success)?.value?.asSequence()
                    ?.filter { !it.tradingDate.isAfter(throughDate) }
                    ?.filter { !it.tradingDate.isBefore(throughDate.minusDays(10)) }
                    ?.maxByOrNull { it.tradingDate }
            val flow =
                try {
                    if (latest == null) {
                        neutralHunterFlow()
                    } else {
                        HunterFlow(
                            individualBuyVolume = latest.naturalBuyVolume.longValueExact(),
                            individualSellVolume = latest.naturalSellVolume.longValueExact(),
                            individualBuyCount = latest.naturalBuyCount.toIntExact(),
                            individualSellCount = latest.naturalSellCount.toIntExact(),
                            individualBuyValueRial = latest.naturalBuyValue,
                            individualSellValueRial = latest.naturalSellValue,
                            tradingDate = latest.tradingDate,
                            source = HunterFlowSource.DAILY_CLIENT_TYPE_HISTORY,
                            valueBasis = HunterFlowValueBasis.PROVIDER_REPORTED,
                        )
                    }
                } catch (_: ArithmeticException) {
                    neutralHunterFlow()
                }
            callback(ProviderResult.Success(flow, receivedAt))
        }
    }

    fun fetchIntradayIntervals(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        intervals: Set<CandleInterval>,
        callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit,
    ) {
        callback(
            ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.PROVIDER_UNAVAILABLE,
                    "Intraday history is not supported by this gateway",
                    Instant.now(),
                    false,
                ),
            ),
        )
    }
}

data class HunterIntradayIntervalSummary(
    val interval: CandleInterval,
    val candleCount: Int,
    val tradingSessionCount: Int,
    val requiredTradingSessions: Int,
    val sufficientHistory: Boolean,
    val latestClose: BigDecimal?,
    val rsi14: Double?,
    val ema20: Double?,
    val vwap20: Double?,
    val receivedAt: Instant?,
    val message: String?,
)

data class HunterScanUiState(
    val loading: Boolean = false,
    val candidates: List<StockHunterCandidate> = emptyList(),
    val intradayByInstrument: Map<String, Map<CandleInterval, HunterIntradayIntervalSummary>> = emptyMap(),
    val universeCount: Int = 0,
    val evaluatedCount: Int = 0,
    val skippedCount: Int = 0,
    val technicalCandidateCount: Int = 0,
    val candleRequestFailureCount: Int = 0,
    val candleRequestFailureDetail: String? = null,
    val insufficientCandleHistoryCount: Int = 0,
    val invalidCandleSeriesCount: Int = 0,
    val invalidMarketDataCount: Int = 0,
    val technicalRejectedCount: Int = 0,
    /** Number of candidates with a usable, internally consistent TSETMC flow observation. */
    val flowEvaluatedCount: Int = 0,
    val tradingStatusUnknownCount: Int = 0,
    val error: String? = null,
    val receivedAt: Instant? = null,
    val closedMarket: Boolean = false,
    val fundamentalSymbols: List<String> = emptyList(),
    val availableInstrumentCounts: Map<MarketInstrumentKind, Int> = emptyMap(),
)

/**
 * Full-market hunter scan based on the Accuracy reference logic.
 * Eligible instruments are deduplicated and ordered by traded value; each
 * instrument is validated independently before scoring. Request timeouts are
 * tracked independently so invalidation/disposal cancels every outstanding timer.
 */
class HunterScanController(
    private val gateway: HunterScanGateway,
    private val onState: (HunterScanUiState) -> Unit,
    private val timeoutScheduler: HunterScanTimeoutScheduler = MainThreadHunterScanTimeoutScheduler(),
    private val onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
) {
    private data class RawCandidate(
        val quote: MarketWatchQuote,
        val candles: List<MarketCandle>,
        val flow: HunterFlow,
        val candlesReceivedAt: Instant,
        val flowReceivedAt: Instant,
        val tradingAssessment: InstrumentTradingAssessment?,
    )

    /** Match Accuracy's selectable horizon, risk and scan mode. */
    var horizon: HunterHorizon = HunterHorizon.SWING
    var risk: HunterRisk = HunterRisk.MEDIUM
    var mode: HunterMode = HunterMode.ALL
    var selectedInstrumentKind: MarketInstrumentKind = MarketInstrumentKind.COMMON_STOCK

    /** تعداد نماد هم‌زمان؛ رابط کاربری آن را بالا می‌برد. */
    var parallelism: Int = 1

    /** اگر امروز معامله‌ای نبود، با آخرین روز معاملاتی اسکن شود. */
    var allowClosedMarket: Boolean = false

    /** Null means all industries. Details are fetched only after scoring and only for candidates. */
    var selectedIndustryName: String? = null

    /**
     * Optional prevalidated fundamental-first universe. Null preserves the normal
     * technical-first full-market scan; a set restricts only the technical/flow
     * work while fundamentalSymbols continues to report the complete market.
     */
    var fundamentalFirstAllowedSymbols: Set<String>? = null

    private var generation = 0
    private var state = HunterScanUiState()
    private var disposed = false
    private val activeTimeouts = ConcurrentHashMap.newKeySet<HunterScanCancellation>()

    fun scan() {
        if (disposed || state.loading) return
        val token = ++generation
        publish(HunterScanUiState(loading = true, availableInstrumentCounts = state.availableInstrumentCounts))
        val finishMarketWatch =
            armRequestTimeout(token) {
                publish(HunterScanUiState(error = "مهلت دریافت اطلاعات بازار به پایان رسید"))
            }
        try {
            gateway.fetchMarketWatch(MarketWatchQuery(showTraded = !allowClosedMarket)) { result ->
                if (!finishMarketWatch()) return@fetchMarketWatch
                if (token != generation) return@fetchMarketWatch
                when (result) {
                    is ProviderResult.Failure -> publish(HunterScanUiState(error = result.error.message))
                    is ProviderResult.Success -> {
                        // Keep digit-bearing symbols; only blank, duplicate, halted and no-trade
                        // instruments are excluded from the share hunter universe.
                        val allInstruments =
                            result.value.asSequence()
                                .filter { quote -> quote.symbol.isNotBlank() }
                                .distinctBy { it.instrumentId.value }
                                .toList()
                        val availableInstrumentCounts = allInstruments.groupingBy { it.instrumentKind }.eachCount()
                        val eligibleUniverse =
                            allInstruments.asSequence()
                                .filter { it.instrumentKind == selectedInstrumentKind }
                                // Most traded first, as in Accuracy; the intraday limit applies to these.
                                .sortedByDescending { it.tradedVolume ?: BigDecimal.ZERO }
                                .toList()
                        // Match Accuracy's market universe: traded volume determines eligibility.
                        // qTotCap is optional in some market-watch payload variants; resolve turnover
                        // from daily history later instead of discarding the instrument here.
                        val traded =
                            eligibleUniverse.asSequence()
                                .filter { (it.tradedVolume ?: BigDecimal.ZERO).signum() > 0 }
                                .toList()
                        val marketDate = result.receivedAt.atZone(TEHRAN_ZONE).toLocalDate()
                        val latestMarketEventDate =
                            eligibleUniverse.mapNotNull { quote ->
                                quote.eventDate?.takeIf { it in 13000101..99991231 }
                            }.maxOrNull()
                        // Zero traded volume alone is not proof that the exchange is closed:
                        // missing/partial MarketWatch fields during an open session must not
                        // silently switch Hunter to stale daily candles.
                        val closedMarket =
                            allowClosedMarket && traded.isEmpty() &&
                                latestMarketEventDate != null &&
                                latestMarketEventDate < marketDate.year * 10_000 + marketDate.monthValue * 100 + marketDate.dayOfMonth
                        val marketShortlist = if (closedMarket) eligibleUniverse else traded
                        val allowedSymbols = fundamentalFirstAllowedSymbols
                        val shortlist =
                            marketShortlist.filter { quote ->
                                allowedSymbols == null || quote.symbol.trim() in allowedSymbols
                            }
                        if (shortlist.isEmpty()) {
                            publish(
                                HunterScanUiState(
                                    universeCount = eligibleUniverse.size,
                                    availableInstrumentCounts = availableInstrumentCounts,
                                    error =
                                        if (allowClosedMarket && traded.isEmpty() && !closedMarket) {
                                            "وضعیت بسته‌بودن بازار از دادهٔ TSETMC تأیید نشد؛ اسکن با قیمت تاریخی انجام نشد"
                                        } else {
                                            "در گروه انتخاب‌شده نماد دارای معامله و ارزش معاملات معتبر پیدا نشد"
                                        },
                                ),
                            )
                        } else {
                            val raw = mutableListOf<RawCandidate>()
                            val intradayByInstrument =
                                linkedMapOf<
                                    String,
                                    Map<CandleInterval, HunterIntradayIntervalSummary>,
                                    >()
                            var skipped = 0
                            var technicalQualified = 0
                            var candleRequestFailures = 0
                            var candleRequestFailureDetail: String? = null
                            var insufficientCandleHistory = 0
                            var invalidCandleSeries = 0
                            var invalidMarketData = 0
                            var technicalRejected = 0
                            // Accuracy's 20-session relative-strength benchmark is the
                            // equal-weight average of valid same-date market returns.
                            val benchmarkReturns = mutableListOf<Double>()
                            val now = result.receivedAt
                            var nextIndex = 0
                            var completed = 0

                            // هر فراخوانی یک جایگاه موازی را جلو می‌برد
                            fun step(finishedOne: Boolean) {
                                if (token != generation) return
                                if (finishedOne) {
                                    completed++
                                } else if (nextIndex >= shortlist.size) {
                                    return
                                }
                                onProgress(completed, shortlist.size)
                                if (completed == shortlist.size) {
                                    val marketAverageOneMonthReturnPercent =
                                        benchmarkReturns.takeIf { it.isNotEmpty() }?.average()
                                    val scored =
                                        raw.mapNotNull { item ->
                                            val lastTradedBar =
                                                item.candles.lastOrNull { it.volume > 0 } ?: return@mapNotNull null
                                            val historicalTurnover =
                                                lastTradedBar.tradedValueRial?.toDouble()
                                                    ?.takeIf { it.isFinite() && it > 0.0 }
                                            val estimatedTurnover = lastTradedBar.close.toDouble() * lastTradedBar.volume
                                            val liveTurnover =
                                                item.quote.tradedValueRial?.toDouble()
                                                    ?.takeIf { it.isFinite() && it > 0.0 }
                                            val turnover =
                                                if (closedMarket) {
                                                    historicalTurnover ?: estimatedTurnover
                                                } else {
                                                    // Accuracy uses qTotCap from daily history. A missing live
                                                    // market-watch qTotCap must not erase a valid historical value.
                                                    liveTurnover ?: historicalTurnover ?: return@mapNotNull null
                                                }
                                            val quotePrice =
                                                if (closedMarket) {
                                                    null
                                                } else {
                                                    item.quote.lastTradePrice ?: item.quote.closingPrice
                                                }
                                            val currentMarketPrice =
                                                quotePrice?.let { price ->
                                                    val outsideSessionRange =
                                                        item.quote.minimumPrice?.let { price < it } == true ||
                                                            item.quote.maximumPrice?.let { price > it } == true
                                                    if (price.signum() <= 0 || outsideSessionRange) return@mapNotNull null
                                                    price.toDouble().takeIf { it.isFinite() && it > 0.0 }
                                                        ?: return@mapNotNull null
                                                }
                                            val candidate =
                                                StockHunterScoring.evaluate(
                                                    HunterInput(
                                                        instrumentId = item.quote.instrumentId,
                                                        symbol = item.quote.symbol,
                                                        candles = item.candles,
                                                        flow = item.flow,
                                                        turnoverRial = turnover,
                                                        currentMarketPrice = currentMarketPrice,
                                                        // Derive the baseline from qTotCap on the 20 latest completed sessions.
                                                        // The scorer keeps turnover neutral if any session value is missing.
                                                        averageDailyTurnoverRial20 = null,
                                                        marketAverageOneMonthReturnPercent = marketAverageOneMonthReturnPercent,
                                                        horizon = horizon,
                                                        risk = risk,
                                                        mode = mode,
                                                        enforceMinimumTurnover = false,
                                                    ),
                                                ) ?: return@mapNotNull null
                                            candidate.copy(
                                                provenance =
                                                    HunterDataProvenance(
                                                        marketWatchReceivedAt = item.quote.receivedAt,
                                                        marketWatchEventDate = item.quote.eventDate,
                                                        marketWatchEventTime = item.quote.eventTime,
                                                        candlesReceivedAt = item.candlesReceivedAt,
                                                        clientFlowReceivedAt = item.flowReceivedAt,
                                                        clientFlowTradingDate = item.flow.tradingDate,
                                                        clientFlowSource = item.flow.source,
                                                        clientFlowValueBasis = item.flow.valueBasis,
                                                    ),
                                                tradingAssessment = item.tradingAssessment,
                                            )
                                        }.sortedWith(
                                            compareByDescending<StockHunterCandidate> { it.score }
                                                .thenByDescending { it.turnoverRial },
                                        )
                                    val completedState =
                                        HunterScanUiState(
                                            candidates = scored,
                                            intradayByInstrument = intradayByInstrument.toMap(),
                                            universeCount = eligibleUniverse.size,
                                            evaluatedCount = raw.size,
                                            skippedCount = skipped + raw.size - scored.size,
                                            technicalCandidateCount = technicalQualified,
                                            candleRequestFailureCount = candleRequestFailures,
                                            candleRequestFailureDetail = candleRequestFailureDetail,
                                            insufficientCandleHistoryCount = insufficientCandleHistory,
                                            invalidCandleSeriesCount = invalidCandleSeries,
                                            invalidMarketDataCount = invalidMarketData,
                                            technicalRejectedCount = technicalRejected,
                                            flowEvaluatedCount = raw.count { it.flow.isUsableObservation() },
                                            tradingStatusUnknownCount =
                                                raw.count {
                                                    it.tradingAssessment == null ||
                                                        it.tradingAssessment.condition != InstrumentTradingCondition.TRADING
                                                },
                                            // Codal coverage follows the complete market-watch universe, not only
                                            // the technical/flow shortlist. Symbols without today's
                                            // turnover still receive a fundamental assessment.
                                            fundamentalSymbols =
                                                if (selectedInstrumentKind == MarketInstrumentKind.COMMON_STOCK) {
                                                    eligibleUniverse.asSequence()
                                                        .map { it.symbol.trim() }
                                                        .filter(String::isNotBlank)
                                                        .distinct()
                                                        .toList()
                                                } else {
                                                    emptyList()
                                                },
                                            availableInstrumentCounts = availableInstrumentCounts,
                                            error =
                                                when {
                                                    scored.isNotEmpty() -> null
                                                    technicalQualified == 0 && candleRequestFailures > 0 ->
                                                        "دریافت کندل TSETMC برای $candleRequestFailures نماد ناموفق بود؛ " +
                                                            "این نمادها رد تکنیکال محسوب نمی‌شوند"
                                                    technicalQualified == 0 && insufficientCandleHistory > 0 ->
                                                        "برای $insufficientCandleHistory نماد سابقهٔ کندل کافی دریافت نشد؛ " +
                                                            "رد تکنیکال واقعی هنوز قابل نتیجه‌گیری نیست"
                                                    technicalQualified == 0 && invalidCandleSeries > 0 ->
                                                        "دادهٔ کندل $invalidCandleSeries نماد از نظر توالی یا شناسه معتبر نبود"
                                                    technicalQualified == 0 ->
                                                        "هیچ نمادی از غربال تکنیکال عبور نکرد؛ " +
                                                            "قیمت، ارزش معاملات و شروط افق شکار را بررسی کنید"
                                                    raw.isEmpty() ->
                                                        "نامزد تکنیکال پیدا شد، اما دریافت جریان پول یا دادهٔ معتبر مرحلهٔ دوم کامل نشد"
                                                    else ->
                                                        "نامزدهای مرحلهٔ دوم با معیارهای امتیازدهی نهایی تطبیق نداشتند"
                                                },
                                            receivedAt = now,
                                            closedMarket = closedMarket,
                                        )

                                    // Intraday priority is independent of the final Hunter score.
                                    // BestLimits is currently an unsequenced raw update feed, not a
                                    // verified order-book snapshot; queue strength therefore remains unknown.

                                    val intradayCandidates =
                                        scored.sortedWith(
                                            compareByDescending<StockHunterCandidate> { intradayPriorityScore(it) }
                                                .thenByDescending { it.turnoverRial }
                                                .thenBy { it.instrumentId.value },
                                        ).take(INTRADAY_SYMBOL_LIMIT)
                                    if (intradayCandidates.isEmpty()) {
                                        publishCompletedState(token, completedState, scored)
                                    } else {
                                        var intradayRemaining = intradayCandidates.size
                                        val intradayLock = Any()

                                        fun finishIntraday() {
                                            val allFinished =
                                                synchronized(intradayLock) {
                                                    intradayRemaining--
                                                    intradayRemaining == 0
                                                }
                                            if (allFinished && token == generation) {
                                                val finalState =
                                                    completedState.copy(
                                                        intradayByInstrument = intradayByInstrument.toMap(),
                                                    )
                                                publishCompletedState(token, finalState, scored)
                                            }
                                        }
                                        val intradayFrom =
                                            now.atZone(TEHRAN_ZONE).toLocalDate()
                                                .minusDays(INTRADAY_CALENDAR_LOOKBACK_DAYS - 1)
                                                .atStartOfDay(TEHRAN_ZONE).toInstant()
                                        val intradayIntervals =
                                            setOf(
                                                CandleInterval.FIVE_MINUTES,
                                                CandleInterval.ONE_HOUR,
                                                CandleInterval.THREE_HOURS,
                                            )
                                        intradayCandidates.forEach { candidate ->
                                            val finishIntradayRequest =
                                                armRequestTimeout(
                                                    token,
                                                    timeoutMillis = INTRADAY_REQUEST_TIMEOUT_MILLIS,
                                                ) {
                                                    intradayByInstrument[candidate.instrumentId.value] =
                                                        unavailableIntraday(
                                                            intradayIntervals,
                                                            now,
                                                            "مهلت دریافت داده درون‌روزی پایان یافت",
                                                        )
                                                    finishIntraday()
                                                }
                                            try {
                                                gateway.fetchIntradayIntervals(
                                                    candidate.instrumentId,
                                                    intradayFrom,
                                                    now,
                                                    intradayIntervals,
                                                ) intradayResult@{ intradayResult ->
                                                    if (!finishIntradayRequest()) return@intradayResult
                                                    if (token != generation) return@intradayResult
                                                    intradayByInstrument[candidate.instrumentId.value] =
                                                        when (intradayResult) {
                                                            is ProviderResult.Success ->
                                                                summarizeIntraday(
                                                                    candidate.instrumentId,
                                                                    intradayResult.value,
                                                                    intradayResult.receivedAt,
                                                                    now,
                                                                )
                                                            is ProviderResult.Failure ->
                                                                unavailableIntraday(
                                                                    intradayIntervals,
                                                                    intradayResult.error.occurredAt,
                                                                    intradayResult.error.message,
                                                                )
                                                        }
                                                    finishIntraday()
                                                }
                                            } catch (_: Exception) {
                                                if (finishIntradayRequest()) {
                                                    intradayByInstrument[candidate.instrumentId.value] =
                                                        unavailableIntraday(
                                                            intradayIntervals,
                                                            now,
                                                            "دریافت تاریخچه درون‌روزی ناموفق بود",
                                                        )
                                                    finishIntraday()
                                                }
                                            }
                                        }
                                    }
                                    return
                                }
                                if (nextIndex >= shortlist.size) return
                                val quote = shortlist[nextIndex++]
                                // 220 calendar days cover roughly 150 trading sessions:
                                // enough for the six-month return while avoiding the oversized
                                // 500-day request previously sent for every market symbol.
                                val from = now.minus(DAILY_HISTORY_LOOKBACK_DAYS, ChronoUnit.DAYS)
                                val finishCandles =
                                    armRequestTimeout(token) {
                                        candleRequestFailures++
                                        if (candleRequestFailureDetail == null) {
                                            candleRequestFailureDetail = "مهلت دریافت کندل به پایان رسید"
                                        }
                                        skipped++
                                        step(true)
                                    }
                                try {
                                    gateway.fetchDailyCandles(quote.instrumentId, from, now) candleResult@{ candleResult ->
                                        if (!finishCandles()) return@candleResult
                                        if (token != generation) return@candleResult
                                        if (candleResult !is ProviderResult.Success) {
                                            candleRequestFailures++
                                            val failure = candleResult as ProviderResult.Failure
                                            if (candleRequestFailureDetail == null) {
                                                candleRequestFailureDetail =
                                                    "${failure.error.kind}: ${failure.error.message}"
                                            }
                                            skipped++
                                            step(true)
                                            return@candleResult
                                        }
                                        // A daily bar is complete only after its Tehran-local
                                        // session boundary; never count today's partial bar as history.
                                        val completedCandles =
                                            candleResult.value
                                                .filter { !it.closeTime.isAfter(now) }
                                                .sortedBy { it.closeTime }
                                        val containsInvalidSeries =
                                            completedCandles.any {
                                                it.instrumentId != quote.instrumentId ||
                                                    it.interval != CandleInterval.ONE_DAY
                                            }
                                        val containsDuplicateTimes =
                                            completedCandles.zipWithNext().any { (previous, current) ->
                                                !current.closeTime.isAfter(previous.closeTime)
                                            }
                                        val containsOverlappingPeriods =
                                            completedCandles.zipWithNext().any {
                                                    (previous, current) ->
                                                current.openTime.isBefore(previous.closeTime)
                                            }
                                        if (containsInvalidSeries || containsDuplicateTimes || containsOverlappingPeriods ||
                                            completedCandles.count { it.volume > 0 } < horizon.minimumHistory
                                        ) {
                                            if (containsInvalidSeries || containsDuplicateTimes || containsOverlappingPeriods) {
                                                invalidCandleSeries++
                                            } else {
                                                insufficientCandleHistory++
                                            }
                                            skipped++
                                            step(true)
                                            return@candleResult
                                        }
                                        // Validate live quote integrity before requesting individual flow.
                                        // Do not use the final scorer as a stage-1 gate: it can reject
                                        // technically incomplete/neutral-flow candidates before stage 2,
                                        // even though the final scorer must still evaluate them with the
                                        // returned flow (or a neutral fallback).
                                        val lastTradedBar =
                                            completedCandles.lastOrNull { it.volume > 0 } ?: run {
                                                skipped++
                                                step(true)
                                                return@candleResult
                                            }
                                        val historicalTurnover =
                                            lastTradedBar.tradedValueRial?.toDouble()
                                                ?.takeIf { it.isFinite() && it > 0.0 }
                                        val estimatedTurnover = lastTradedBar.close.toDouble() * lastTradedBar.volume
                                        val liveTurnover =
                                            quote.tradedValueRial?.toDouble()
                                                ?.takeIf { it.isFinite() && it > 0.0 }
                                        val preliminaryTurnover =
                                            if (closedMarket) {
                                                historicalTurnover ?: estimatedTurnover
                                            } else {
                                                liveTurnover ?: historicalTurnover ?: 0.0
                                            }
                                        val preliminaryPrice =
                                            if (closedMarket) {
                                                null
                                            } else {
                                                quote.lastTradePrice ?: quote.closingPrice
                                            }
                                        val invalidLivePrice =
                                            preliminaryPrice?.let { price ->
                                                price.signum() <= 0 ||
                                                    quote.minimumPrice?.let { price < it } == true ||
                                                    quote.maximumPrice?.let { price > it } == true
                                            } ?: false
                                        if (!preliminaryTurnover.isFinite() ||
                                            preliminaryTurnover <= 0.0 || invalidLivePrice
                                        ) {
                                            invalidMarketData++
                                            skipped++
                                            step(true)
                                            return@candleResult
                                        }
                                        StockHunterScoring.oneMonthReturnPercent(
                                            completedCandles,
                                            preliminaryPrice?.toDouble(),
                                        )?.let(benchmarkReturns::add)
                                        // Stage 1 (Accuracy): apply the technical setup before
                                        // requesting client-type data. Neutral flow is used only
                                        // to test eligibility; it never becomes the final score.
                                        val technicalCandidate =
                                            StockHunterScoring.evaluate(
                                                HunterInput(
                                                    instrumentId = quote.instrumentId,
                                                    symbol = quote.symbol,
                                                    candles = completedCandles,
                                                    flow = neutralHunterFlow(),
                                                    turnoverRial = preliminaryTurnover,
                                                    currentMarketPrice = preliminaryPrice?.toDouble(),
                                                    averageDailyTurnoverRial20 = null,
                                                    marketAverageOneMonthReturnPercent = null,
                                                    horizon = horizon,
                                                    risk = risk,
                                                    mode = mode,
                                                    enforceMinimumTurnover = false,
                                                ),
                                            )
                                        if (technicalCandidate == null) {
                                            technicalRejected++
                                            skipped++
                                            step(true)
                                            return@candleResult
                                        }
                                        technicalQualified++

                                        // Validate the official TSETMC trading condition before requesting flow.
                                        // HALTED and NO_TRADES are excluded; unknown/stale states remain visible as unverified.
                                        fun collectFlow(tradingAssessment: InstrumentTradingAssessment?) {
                                            val finishFlow =
                                                armRequestTimeout(token) {
                                                    raw +=
                                                        RawCandidate(
                                                            quote = quote,
                                                            candles = completedCandles,
                                                            flow = neutralHunterFlow(),
                                                            candlesReceivedAt = candleResult.receivedAt,
                                                            flowReceivedAt = now,
                                                            tradingAssessment = tradingAssessment,
                                                        )
                                                    step(true)
                                                }
                                            try {
                                                gateway.fetchCurrentClientFlow(quote) flowResult@{ flowResult ->
                                                    if (!finishFlow()) return@flowResult
                                                    if (token != generation) return@flowResult
                                                    val flowReceivedAt =
                                                        when (flowResult) {
                                                            is ProviderResult.Success -> flowResult.receivedAt
                                                            is ProviderResult.Failure -> flowResult.error.occurredAt
                                                        }
                                                    val flow =
                                                        when (flowResult) {
                                                            is ProviderResult.Success -> flowResult.value
                                                            is ProviderResult.Failure -> neutralHunterFlow()
                                                        }
                                                    raw +=
                                                        RawCandidate(
                                                            quote = quote,
                                                            candles = completedCandles,
                                                            flow = flow,
                                                            candlesReceivedAt = candleResult.receivedAt,
                                                            flowReceivedAt = flowReceivedAt,
                                                            tradingAssessment = tradingAssessment,
                                                        )
                                                    step(true)
                                                }
                                            } catch (_: Exception) {
                                                if (finishFlow()) {
                                                    raw +=
                                                        RawCandidate(
                                                            quote = quote,
                                                            candles = completedCandles,
                                                            flow = neutralHunterFlow(),
                                                            candlesReceivedAt = candleResult.receivedAt,
                                                            flowReceivedAt = now,
                                                            tradingAssessment = tradingAssessment,
                                                        )
                                                    step(true)
                                                }
                                            }
                                        }

                                        val finishTradingStatus =
                                            armRequestTimeout(token) {
                                                collectFlow(null)
                                            }
                                        try {
                                            gateway.fetchTradingAssessment(quote.instrumentId) statusResult@{ statusResult ->
                                                if (!finishTradingStatus()) return@statusResult
                                                if (token != generation) return@statusResult
                                                val assessment =
                                                    (statusResult as? ProviderResult.Success)?.value
                                                        ?.takeIf { it.instrumentId == quote.instrumentId }
                                                when (assessment?.condition) {
                                                    InstrumentTradingCondition.HALTED,
                                                    InstrumentTradingCondition.NO_TRADES,
                                                    -> {
                                                        skipped++
                                                        step(true)
                                                    }
                                                    else -> collectFlow(assessment)
                                                }
                                            }
                                        } catch (_: Exception) {
                                            if (finishTradingStatus()) {
                                                collectFlow(null)
                                            }
                                        }
                                    }
                                } catch (_: Exception) {
                                    if (finishCandles()) {
                                        skipped++
                                        step(true)
                                    }
                                }
                            }
                            repeat(minOf(parallelism, shortlist.size)) { step(false) }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            if (finishMarketWatch()) publish(HunterScanUiState(error = "دریافت اطلاعات بازار ناموفق بود"))
        }
    }

    /**
     * Independent priority for allocating the scarce intraday requests.
     * Queue/order-book strength is intentionally absent until TSETMC exposes
     * a verified, timestamped snapshot; unavailable queue data is not zero-filled.
     */
    private fun intradayPriorityScore(candidate: StockHunterCandidate): Double {
        val parts = candidate.breakdown
        return (
            parts.flow * 0.25 +
                parts.relativeStrength * 0.15 +
                parts.volume * 0.12 +
                parts.breakout * 0.18 +
                parts.rsiMacd * 0.10 +
                parts.ichimoku * 0.08 +
                parts.turnover * 0.07 +
                (if (candidate.validSignal) 100.0 else 0.0) * 0.05
        ).takeIf { it.isFinite() } ?: 0.0
    }

    private fun publishCompletedState(
        token: Int,
        completedState: HunterScanUiState,
        scored: List<StockHunterCandidate>,
    ) {
        if (disposed || token != generation) return
        val industry = selectedIndustryName?.trim()?.takeIf { it.isNotEmpty() }
        if (industry == null || scored.isEmpty()) {
            publish(completedState)
        } else {
            filterCandidatesByIndustry(token, industry, scored, completedState)
        }
    }

    /**
     * Industry metadata is deliberately lazy: the market-wide scan and the
     * default "all industries" mode never request instrument details.
     * Only already-scored candidates are resolved, with bounded concurrency.
     */
    private fun filterCandidatesByIndustry(
        token: Int,
        industryName: String,
        candidates: List<StockHunterCandidate>,
        baseState: HunterScanUiState,
    ) {
        val normalizedTarget = normalizeIndustryName(industryName)
        if (normalizedTarget.isEmpty()) {
            publish(baseState.copy(error = "نام صنعت معتبر نیست"))
            return
        }
        val matches = mutableListOf<StockHunterCandidate>()
        var nextIndex = 0
        var completed = 0
        val parallelism = 4
        var launchNext: () -> Unit = {}

        fun finish() {
            if (disposed || token != generation) return
            completed++
            if (completed == candidates.size) {
                val filtered =
                    matches.toList().sortedWith(
                        compareByDescending<StockHunterCandidate> { it.score }
                            .thenByDescending { it.turnoverRial },
                    )
                publish(
                    baseState.copy(
                        candidates = filtered,
                        skippedCount = baseState.skippedCount + candidates.size - filtered.size,
                        error = if (filtered.isEmpty()) "در صنعت انتخاب‌شده نامزد معتبر پیدا نشد" else null,
                    ),
                )
                return
            }
            launchNext()
        }

        fun request(candidate: StockHunterCandidate) {
            try {
                gateway.fetchInstrumentDetails(candidate.instrumentId) { result ->
                    if (disposed || token != generation) return@fetchInstrumentDetails
                    val details = (result as? ProviderResult.Success)?.value
                    if (details != null &&
                        details.instrumentId == candidate.instrumentId &&
                        normalizeIndustryName(details.sectorName.orEmpty()) == normalizedTarget
                    ) {
                        matches += candidate
                    }
                    finish()
                }
            } catch (_: Exception) {
                finish()
            }
        }

        launchNext = {
            if (!disposed && token == generation) {
                while (nextIndex < candidates.size && nextIndex - completed < parallelism) {
                    request(candidates[nextIndex++])
                }
            }
        }
        launchNext()
    }

    private fun normalizeIndustryName(value: String): String =
        value.trim()
            .replace("ي", "ی")
            .replace("ك", "ک")
            .replace("شاخص", "")
            .replace("گروه", "")
            .replace("صنعت", "")
            .replace(Regex("\\s+"), "")
            .replace("‌", "")

    fun invalidate() {
        if (!disposed) {
            generation++
            cancelActiveTimeouts()
            if (state.loading) publish(state.copy(loading = false))
        }
    }

    /**
     * Terminal lifecycle operation. Invalidates every in-flight callback and
     * prevents future scans without emitting state into a disposed Compose UI.
     */
    fun dispose() {
        if (disposed) return
        disposed = true
        generation++
        cancelActiveTimeouts()
    }

    /**
     * Gives every asynchronous gateway stage a bounded lifetime. The returned
     * completion function is single-use, so a late callback cannot advance the
     * scan twice after its timeout has already fired.
     */
    private fun armRequestTimeout(
        token: Int,
        timeoutMillis: Long = REQUEST_TIMEOUT_MILLIS,
        onTimeout: () -> Unit,
    ): () -> Boolean {
        val completed = AtomicBoolean(false)
        lateinit var cancellation: HunterScanCancellation
        cancellation =
            timeoutScheduler.schedule(timeoutMillis) {
                if (disposed || token != generation || !completed.compareAndSet(false, true)) {
                    return@schedule
                }
                activeTimeouts.remove(cancellation)
                onTimeout()
            }
        activeTimeouts.add(cancellation)
        return {
            if (!completed.compareAndSet(false, true)) {
                false
            } else {
                cancellation.cancel()
                activeTimeouts.remove(cancellation)
                true
            }
        }
    }

    private fun cancelActiveTimeouts() {
        activeTimeouts.toList().forEach { it.cancel() }
        activeTimeouts.clear()
    }

    private fun publish(next: HunterScanUiState) {
        if (disposed) return
        state = next
        onState(next)
    }

    private fun summarizeIntraday(
        instrumentId: InstrumentId,
        data: Map<CandleInterval, List<MarketCandle>>,
        receivedAt: Instant,
        now: Instant,
    ): Map<CandleInterval, HunterIntradayIntervalSummary> {
        val requirements =
            mapOf(
                CandleInterval.FIVE_MINUTES to 1,
                CandleInterval.ONE_HOUR to 2,
                CandleInterval.THREE_HOURS to 3,
            )
        return requirements.mapValues { (interval, requiredSessions) ->
            val allCandles = data[interval].orEmpty().sortedBy { it.closeTime }
            val invalidInstrument =
                allCandles.any { it.instrumentId != instrumentId || it.interval != interval }
            // Keep the scan point-in-time consistent: data arriving after the
            // market snapshot or after its own provider receipt cannot be used.
            val analysisCutoff = minOf(now, receivedAt)
            val series = allCandles.filter { !it.closeTime.isAfter(analysisCutoff) }
            val invalid =
                invalidInstrument ||
                    series.zipWithNext().any { (a, b) ->
                        !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
                    }
            val sessionDates = series.map { it.openTime.atZone(TEHRAN_ZONE).toLocalDate() }.distinct()
            val sufficient = sessionDates.size >= requiredSessions
            val selectedDates = sessionDates.takeLast(requiredSessions).toSet()
            val selected = series.filter { it.openTime.atZone(TEHRAN_ZONE).toLocalDate() in selectedDates }
            val closes = selected.map { it.close.toDouble() }
            HunterIntradayIntervalSummary(
                interval = interval,
                candleCount = selected.size,
                tradingSessionCount = minOf(sessionDates.size, requiredSessions),
                requiredTradingSessions = requiredSessions,
                sufficientHistory = sufficient,
                latestClose = selected.lastOrNull()?.close,
                rsi14 = TechnicalIndicators.rsi(closes),
                ema20 = TechnicalIndicators.ema(closes, 20),
                vwap20 = TechnicalIndicators.vwap(selected, 20),
                receivedAt = receivedAt,
                message =
                    when {
                        invalid -> "داده نامعتبر، هم‌پوشان یا متعلق به نماد/بازه دیگر"
                        !sufficient -> "تاریخچه کافی نیست"
                        else -> null
                    },
            )
        }
    }

    private fun unavailableIntraday(
        intervals: Set<CandleInterval>,
        receivedAt: Instant,
        message: String,
    ): Map<CandleInterval, HunterIntradayIntervalSummary> =
        intervals.associateWith { interval ->
            HunterIntradayIntervalSummary(
                interval, 0, 0,
                when (interval) {
                    CandleInterval.FIVE_MINUTES -> 1
                    CandleInterval.ONE_HOUR -> 2
                    CandleInterval.THREE_HOURS -> 3
                    else -> 0
                },
                false, null, null, null, null, receivedAt, message,
            )
        }

    private fun ClientTypeDailyActivity.toHunterFlow(): HunterFlow? =
        try {
            HunterFlow(
                individualBuyVolume = naturalBuyVolume.longValueExact(),
                individualSellVolume = naturalSellVolume.longValueExact(),
                individualBuyCount = naturalBuyCount.toIntExact(),
                individualSellCount = naturalSellCount.toIntExact(),
                individualBuyValueRial = naturalBuyValue,
                individualSellValueRial = naturalSellValue,
            ).takeIf { it.isUsableObservation() }
        } catch (_: ArithmeticException) {
            null
        }

    private companion object {
        // Fetch enough calendar days for 120 completed sessions plus holidays and data gaps.
        const val DAILY_HISTORY_LOOKBACK_DAYS = 260L
        const val REQUEST_TIMEOUT_MILLIS = 25_000L

        // The provider's multi-day intraday batch has a 90-second total budget.
        const val INTRADAY_REQUEST_TIMEOUT_MILLIS = 95_000L
        const val INTRADAY_CALENDAR_LOOKBACK_DAYS = 10L
        const val INTRADAY_SYMBOL_LIMIT = 20
        val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")
    }
}
