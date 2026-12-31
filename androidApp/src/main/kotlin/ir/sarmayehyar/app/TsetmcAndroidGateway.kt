package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import ir.sarmayehyar.data.provider.CandleHistoryProvider
import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.ClientTypeHistoryProvider
import ir.sarmayehyar.data.provider.ClientTypeHistoryQuery
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.InstrumentSearchQuery
import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.MarketIndustryIndex
import ir.sarmayehyar.data.provider.MarketIndustryIndexPoint
import ir.sarmayehyar.data.provider.MarketSnapshotProvider
import ir.sarmayehyar.data.provider.MarketWatchProvider
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsHistoryFeed
import ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsProvider
import ir.sarmayehyar.data.tsetmc.TsetmcCandleHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcClientTypeHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcIndustryIndexProvider
import ir.sarmayehyar.data.tsetmc.TsetmcInstrumentDetailsProvider
import ir.sarmayehyar.data.tsetmc.TsetmcInstrumentSearchProvider
import ir.sarmayehyar.data.tsetmc.TsetmcIntradayCandleHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcMarketSnapshotProvider
import ir.sarmayehyar.data.tsetmc.TsetmcMarketWatchProvider
import ir.sarmayehyar.data.tsetmc.TsetmcRawClient
import ir.sarmayehyar.data.tsetmc.TsetmcTradingStatusProvider
import ir.sarmayehyar.data.tsetmc.TsetmcUrlConnectionTransport
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterFlow
import ir.sarmayehyar.domain.HunterFlowSource
import ir.sarmayehyar.domain.HunterFlowValueBasis
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.MarketSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Android composition root for typed TSETMC providers.
 * All network/provider work runs off the UI thread; callbacks return on main.
 */
class TsetmcAndroidGateway(
    private val worker: ExecutorService = ProviderGatewayExecutors.tsetmc(),
    private val client: TsetmcRawClient = TsetmcRawClient(TsetmcUrlConnectionTransport()),
    private val callbackDispatcher: (Runnable) -> Unit = { command ->
        Handler(Looper.getMainLooper()).post(command)
    },
) : AutoCloseable, HunterScanGateway {
    private val bestLimitsProvider = TsetmcBestLimitsProvider(client)
    private val bestLimitsHistoryProvider = TsetmcBestLimitsHistoryProvider(client)
    private val searchProvider = TsetmcInstrumentSearchProvider(client)
    private val instrumentDetailsProvider = TsetmcInstrumentDetailsProvider(client)
    private val candleHistoryProvider: CandleHistoryProvider = TsetmcCandleHistoryProvider(client)
    private val intradayCandleHistoryProvider = TsetmcIntradayCandleHistoryProvider(client)
    private val clientTypeHistoryProvider: ClientTypeHistoryProvider = TsetmcClientTypeHistoryProvider(client)
    private val snapshotProvider: MarketSnapshotProvider = TsetmcMarketSnapshotProvider(client)
    private val marketWatchProvider: MarketWatchProvider = TsetmcMarketWatchProvider(client)
    private val tradingStatusProvider = TsetmcTradingStatusProvider(client)
    private val industryIndexProvider = TsetmcIndustryIndexProvider(client)

    private data class CachedInstrumentDetails(
        val value: InstrumentDetails,
        val receivedAt: Instant,
        val expiresAt: Instant,
    )

    private val instrumentDetailsCache = ConcurrentHashMap<String, CachedInstrumentDetails>()
    private val closed = AtomicBoolean(false)
    private val requestSequence = AtomicLong(0L)
    private val pendingCancellations = ConcurrentHashMap<Long, () -> Unit>()

    fun search(
        text: String,
        callback: (ProviderResult<List<InstrumentSearchResult>>) -> Unit,
    ) = submit(callback) { searchProvider.search(InstrumentSearchQuery(text)) }

    override fun fetchInstrumentDetails(
        instrumentId: InstrumentId,
        callback: (ProviderResult<InstrumentDetails>) -> Unit,
    ) {
        val key = instrumentId.value
        val cached = instrumentDetailsCache[key]
        if (cached != null && Instant.now().isBefore(cached.expiresAt)) {
            callbackDispatcher(
                Runnable {
                    callback(ProviderResult.Success(cached.value, cached.receivedAt))
                },
            )
            return
        }
        instrumentDetailsCache.remove(key)
        submit({ result ->
            if (result is ProviderResult.Success) {
                instrumentDetailsCache[key] =
                    CachedInstrumentDetails(
                        value = result.value,
                        receivedAt = result.receivedAt,
                        expiresAt = Instant.now().plusSeconds(INSTRUMENT_DETAILS_CACHE_TTL_SECONDS),
                    )
            }
            callback(result)
        }) { instrumentDetailsProvider.fetchDetails(instrumentId) }
    }

    override fun fetchDailyCandles(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit,
    ) = submit(callback) {
        candleHistoryProvider.fetchCandles(CandleQuery(instrumentId, CandleInterval.ONE_DAY, from, until))
    }

    /** Fetches independently aggregated 5m, 1h or 3h bars from TSETMC trade history. */
    fun fetchIntradayCandles(
        instrumentId: InstrumentId,
        interval: CandleInterval,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit,
    ) = submit(callback) {
        intradayCandleHistoryProvider.fetchCandles(CandleQuery(instrumentId, interval, from, until))
    }

    /** Fetches all requested intraday resolutions from one daily trade-history download. */
    override fun fetchIntradayIntervals(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        intervals: Set<CandleInterval>,
        callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit,
    ) = submit(callback, maxAttempts = 1) {
        // This provider already performs a bounded multi-day batch (up to 90s).
        // Replaying the whole batch would multiply its network and time budget.
        intradayCandleHistoryProvider.fetchIntervals(instrumentId, from, until, intervals)
    }

    override fun fetchMarketWatch(
        query: MarketWatchQuery,
        callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit,
    ) = submit(callback) { marketWatchProvider.fetchMarketWatch(query) }

    fun fetchIndustryIndices(callback: (ProviderResult<List<MarketIndustryIndex>>) -> Unit) =
        submit(callback, maxAttempts = 1) { industryIndexProvider.fetchAllIndustryIndices() }

    fun fetchIndustryIndexHistory(
        instrumentCode: String,
        callback: (ProviderResult<List<MarketIndustryIndexPoint>>) -> Unit,
    ) = submit(callback, maxAttempts = 1) { industryIndexProvider.fetchHistory(instrumentCode) }

    /** Raw best-limits updates from TSETMC; not represented as a reconstructed full order book. */
    fun fetchBestLimits(
        instrumentId: InstrumentId,
        callback: (ProviderResult<ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsFeed>) -> Unit,
    ) = submit(callback, maxAttempts = 1) { bestLimitsProvider.fetchBestLimits(instrumentId) }

    /** Fetches dated BestLimitsHistory observations for a single instrument detail view. */
    fun fetchBestLimitsHistory(
        instrumentId: InstrumentId,
        tradingDate: LocalDate,
        callback: (ProviderResult<TsetmcBestLimitsHistoryFeed>) -> Unit,
    ) = submit(callback, maxAttempts = 1) {
        bestLimitsHistoryProvider.fetchHistory(instrumentId, tradingDate)
    }

    fun fetchSnapshot(
        instrumentId: InstrumentId,
        callback: (ProviderResult<MarketSnapshot>) -> Unit,
    ) = submit(callback) { snapshotProvider.fetchSnapshot(instrumentId) }

    /** Fetches the validated trading-state assessment from ClosingPriceInfo. */
    override fun fetchTradingAssessment(
        instrumentId: InstrumentId,
        callback: (ProviderResult<InstrumentTradingAssessment>) -> Unit,
    ) = submit(callback) { tradingStatusProvider.fetchTradingAssessment(instrumentId) }

    override fun fetchClientTypeHistory(
        instrumentId: InstrumentId,
        fromDate: LocalDate,
        throughDate: LocalDate,
        callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit,
    ) = submit(callback) {
        clientTypeHistoryProvider.fetchClientTypeHistory(
            ClientTypeHistoryQuery(instrumentId, fromDate, throughDate),
        )
    }

    override fun fetchCurrentClientFlow(
        quote: MarketWatchQuote,
        callback: (ProviderResult<HunterFlow>) -> Unit,
    ) = submit(callback) {
        // The current snapshot has no trading date and may contain all-zero values
        // outside market hours. Hunter scoring must use the latest dated daily row.
        val throughDate = quote.receivedAt.atZone(ZoneId.of("Asia/Tehran")).toLocalDate()
        when (
            val result =
                clientTypeHistoryProvider.fetchClientTypeHistory(
                    ClientTypeHistoryQuery(quote.instrumentId, throughDate.minusDays(14), throughDate),
                )
        ) {
            is ProviderResult.Failure -> result
            is ProviderResult.Success -> {
                val latest =
                    result.value.asSequence()
                        .filter { !it.tradingDate.isAfter(throughDate) }
                        .filter { !it.tradingDate.isBefore(throughDate.minusDays(14)) }
                        .maxByOrNull { it.tradingDate }
                if (latest == null) {
                    ProviderResult.Failure(
                        ProviderFailure(
                            ProviderFailureKind.NOT_FOUND,
                            "TSETMC has no dated client-type activity in the recent trading window",
                            result.receivedAt,
                            false,
                        ),
                    )
                } else {
                    try {
                        ProviderResult.Success(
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
                            ),
                            result.receivedAt,
                        )
                    } catch (_: ArithmeticException) {
                        ProviderResult.Failure(
                            ProviderFailure(
                                ProviderFailureKind.INVALID_PAYLOAD,
                                "TSETMC client-type history exceeds supported numeric range",
                                result.receivedAt,
                                false,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun Long.toIntExact(): Int {
        if (this < 0L || this > Int.MAX_VALUE) throw ArithmeticException("Count outside Int range")
        return toInt()
    }

    /**
     * Retries only explicitly retryable provider failures. Invalid payloads,
     * rejected requests and other permanent failures are never retried.
     * The HTTP transport already performs bounded CDN retries; avoid multiplying its timeout here.
     */
    private fun <T> submit(
        callback: (ProviderResult<T>) -> Unit,
        maxAttempts: Int = 1,
        request: () -> ProviderResult<T>,
    ) {
        require(maxAttempts in 1..3)
        val requestId = requestSequence.incrementAndGet()
        val completed = AtomicBoolean(false)
        val complete: (ProviderResult<T>) -> Unit = { result ->
            if (completed.compareAndSet(false, true)) {
                pendingCancellations.remove(requestId)
                callbackDispatcher(Runnable { callback(result) })
            }
        }
        val cancel = {
            complete(
                failed(
                    ProviderFailureKind.UNKNOWN,
                    "TSETMC request was cancelled",
                    retryable = false,
                ),
            )
        }
        pendingCancellations[requestId] = cancel

        if (closed.get()) {
            cancel()
            return
        }

        try {
            worker.execute {
                if (closed.get()) {
                    cancel()
                } else {
                    complete(executeWithRetry(maxAttempts, request))
                }
            }
        } catch (_: RejectedExecutionException) {
            if (closed.get()) {
                cancel()
            } else {
                complete(
                    failed(
                        ProviderFailureKind.UNKNOWN,
                        "TSETMC request could not be scheduled",
                        retryable = false,
                    ),
                )
            }
        }
    }

    private fun <T> executeWithRetry(
        maxAttempts: Int,
        request: () -> ProviderResult<T>,
    ): ProviderResult<T> {
        for (attempt in 0 until maxAttempts) {
            if (closed.get() || Thread.currentThread().isInterrupted) {
                return failed(ProviderFailureKind.UNKNOWN, "TSETMC request was cancelled", false)
            }
            val result =
                try {
                    request()
                } catch (_: Exception) {
                    failed<T>(ProviderFailureKind.UNKNOWN, "TSETMC provider request failed", retryable = false)
                }
            val failure = result as? ProviderResult.Failure ?: return result
            if (!failure.error.retryable || attempt == maxAttempts - 1) return result
            try {
                Thread.sleep(if (attempt == 0) 800L else 2_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return failed(ProviderFailureKind.UNKNOWN, "TSETMC request was interrupted", false)
            }
        }
        return failed(ProviderFailureKind.UNKNOWN, "TSETMC request failed", false)
    }

    private fun <T> failed(
        kind: ProviderFailureKind,
        message: String,
        retryable: Boolean,
    ): ProviderResult<T> =
        ProviderResult.Failure(
            ProviderFailure(kind, message, Instant.now(), retryable),
        )

    private companion object {
        const val INSTRUMENT_DETAILS_CACHE_TTL_SECONDS = 86_400L
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            worker.shutdownNow()
            pendingCancellations.values.toList().forEach { cancel -> cancel() }
        }
    }
}

/**
 * Provider work must have a finite backlog. Saturation is surfaced through the
 * gateway's existing RejectedExecutionException handling instead of retaining
 * an unbounded number of requests in memory.
 */
internal object ProviderGatewayExecutors {
    fun tsetmc(): ExecutorService =
        ThreadPoolExecutor(
            TSETMC_THREADS,
            TSETMC_THREADS,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(TSETMC_QUEUE_CAPACITY),
            ThreadPoolExecutor.AbortPolicy(),
        )

    fun codal(): ExecutorService =
        ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(CODAL_QUEUE_CAPACITY),
            ThreadPoolExecutor.AbortPolicy(),
        )

    const val TSETMC_THREADS = 8
    const val TSETMC_QUEUE_CAPACITY = 128
    const val CODAL_QUEUE_CAPACITY = 32
}
