package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.CandleHistoryProvider
import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Builds intraday OHLCV from the detailed TSETMC trade tape, never from daily
 * chart points. A multi-interval request downloads each calendar day's tape
 * once and derives all requested resolutions from the same validated trades.
 * Calendar dates are probed individually; holidays are recognized only by an
 * empty valid tradeHistory response. Requests are sequential and bounded.
 */
class TsetmcIntradayCandleHistoryProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcTradeHistoryParser = TsetmcTradeHistoryParser(),
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran"),
    private val maxCalendarDays: Long = 10,
    private val maxTotalDuration: Duration = Duration.ofSeconds(90),
    private val clock: () -> Instant = Instant::now,
) : CandleHistoryProvider {
    init {
        require(maxCalendarDays in 1..31) { "Calendar-day request cap must be between 1 and 31" }
        require(!maxTotalDuration.isNegative && !maxTotalDuration.isZero) { "Total intraday request duration must be positive" }
    }

    override fun fetchCandles(query: CandleQuery): ProviderResult<List<MarketCandle>> {
        val batch =
            fetchIntervals(
                query.instrumentId,
                query.from,
                query.until,
                setOf(query.interval),
            )
        return when (batch) {
            is ProviderResult.Failure -> batch
            is ProviderResult.Success ->
                ProviderResult.Success(
                    batch.value[query.interval].orEmpty(),
                    batch.receivedAt,
                )
        }
    }

    fun fetchIntervals(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        intervals: Set<CandleInterval>,
    ): ProviderResult<Map<CandleInterval, List<MarketCandle>>> {
        val requestedAt = clock()
        if (!until.isAfter(from)) return failure("Intraday query end must follow start", requestedAt)
        if (intervals.isEmpty() || intervals.any { it !in SUPPORTED_INTERVALS }) {
            return failure("Unsupported or empty TSETMC intraday interval set", requestedAt)
        }
        val insCode =
            try {
                TsetmcInsCode(instrumentId.value)
            } catch (_: IllegalArgumentException) {
                return failure("Instrument ID is not a valid TSETMC InsCode", requestedAt)
            }

        val firstDate = from.atZone(marketZone).toLocalDate()
        val lastDate = until.minusNanos(1).atZone(marketZone).toLocalDate()
        val dayCount = ChronoUnit.DAYS.between(firstDate, lastDate) + 1
        if (dayCount !in 1..maxCalendarDays) {
            return failure("Intraday query exceeds the $maxCalendarDays calendar-day safety limit", requestedAt)
        }

        val deadline = requestedAt.plus(maxTotalDuration)
        val candlesByInterval = intervals.associateWith { mutableListOf<MarketCandle>() }
        var receivedAt: Instant? = null
        var date = firstDate
        while (!date.isAfter(lastDate)) {
            val beforeRequest = clock()
            if (!beforeRequest.isBefore(deadline)) return timeoutFailure("Intraday request exceeded its total time budget", beforeRequest)
            val response = client.get(TsetmcEndpoints.tradeHistory(insCode, date, summarize = false))
            val afterRequest = clock()
            if (!afterRequest.isBefore(deadline)) return timeoutFailure("Intraday request exceeded its total time budget", afterRequest)
            when (response) {
                is ProviderResult.Failure -> return response
                is ProviderResult.Success -> {
                    receivedAt = receivedAt?.let { maxOf(it, response.receivedAt) } ?: response.receivedAt
                    val trades =
                        when (val parsed = parser.parse(response.value, insCode, date, response.receivedAt)) {
                            is ProviderResult.Failure -> return parsed
                            is ProviderResult.Success -> parsed.value
                        }
                    try {
                        intervals.forEach { interval ->
                            candlesByInterval.getValue(interval) +=
                                parser.toCandles(
                                    trades, instrumentId, interval,
                                ).filter { candle ->
                                    candle.openTime.isBefore(until) &&
                                        candle.closeTime.isAfter(from) &&
                                        !candle.closeTime.isAfter(response.receivedAt)
                                }
                        }
                    } catch (_: ArithmeticException) {
                        return failure("Intraday candle volume exceeds the supported Long range", clock())
                    }
                }
            }
            date = date.plusDays(1)
        }
        return ProviderResult.Success(
            candlesByInterval.mapValues { (_, candles) ->
                candles.distinctBy { it.openTime }.sortedBy { it.openTime }
            },
            receivedAt ?: requestedAt,
        )
    }

    private fun timeoutFailure(
        message: String,
        at: Instant,
    ) = ProviderResult.Failure(
        ProviderFailure(ProviderFailureKind.TIMEOUT, message, at, retryable = true),
    )

    private fun failure(
        message: String,
        at: Instant,
    ) = ProviderResult.Failure(
        ProviderFailure(
            kind = ProviderFailureKind.INVALID_PAYLOAD,
            message = message,
            occurredAt = at,
            retryable = false,
        ),
    )

    private companion object {
        val SUPPORTED_INTERVALS =
            setOf(
                CandleInterval.FIVE_MINUTES,
                CandleInterval.ONE_HOUR,
                CandleInterval.THREE_HOURS,
            )
    }
}
