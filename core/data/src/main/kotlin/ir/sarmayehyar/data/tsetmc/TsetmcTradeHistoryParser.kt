package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Parses the detailed TSETMC trade-history response (summarize=false).
 * Cancelled rows are explicitly discarded; they must never contribute to OHLCV.
 * The raw trade list retains valid trades from all TSETMC phases. Candle
 * aggregation below deliberately keeps only the continuous equity session,
 * excluding pre-open and the separate Trading-at-Last (TAL) phase.
 */
class TsetmcTradeHistoryParser(
    private val json: Json =
        Json {
            isLenient = false
            ignoreUnknownKeys = true
        },
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran"),
) {
    data class Trade(
        val time: Instant,
        val price: BigDecimal,
        val volume: Long,
    )

    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        tradingDate: LocalDate,
        receivedAt: Instant,
    ): ProviderResult<List<Trade>> =
        try {
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "TSETMC trade-history root is not an object")
            val rows =
                root["tradeHistory"] as? JsonArray
                    ?: return invalid(receivedAt, "TSETMC response has no tradeHistory array")

            val trades =
                rows.mapIndexedNotNull { index, element ->
                    val row =
                        element as? JsonObject
                            ?: throw IllegalArgumentException("Trade row $index is not an object")
                    row.optionalPrimitive("insCode")?.let { rawCode ->
                        require(parseTsetmcInsCode(rawCode) == expectedInsCode) {
                            "Trade row belongs to another instrument"
                        }
                    }
                    val cancelled = row.nullableBoolean("canceled")
                    if (cancelled) return@mapIndexedNotNull null

                    val time = parseTradeTime(row.requiredLong("hEven"), tradingDate)
                    val price = row.requiredDecimal("pTran")
                    val volume = row.requiredLong("qTitTran")
                    require(price.signum() > 0) { "Trade price must be positive" }
                    require(volume > 0) { "Trade volume must be positive" }
                    Trade(time, price, volume)
                }.sortedBy { it.time }

            require(trades.all { !it.time.isAfter(receivedAt.plus(Duration.ofMinutes(5))) }) {
                "Trade history contains a future timestamp"
            }
            ProviderResult.Success(trades, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC detailed trade-history payload: ${error.message ?: "invalid row"}")
        }

    /**
     * Aggregate executed trades into session-anchored OHLCV buckets.
     *
     * The final bucket is shortened to the actual continuous-session close:
     * 12:30 before 2026-12-29 and 13:00 from 2026-12-29 for the equity
     * markets covered by the revised schedule. Without this clipping, the
     * final 1h/3h bars were incorrectly treated as still open and discarded.
     * Trades in pre-open or TAL are not mixed into continuous-session candles.
     */
    fun toCandles(
        trades: List<Trade>,
        instrumentId: InstrumentId,
        interval: CandleInterval,
    ): List<MarketCandle> {
        val minutes =
            when (interval) {
                CandleInterval.FIVE_MINUTES -> 5L
                CandleInterval.ONE_HOUR -> 60L
                CandleInterval.THREE_HOURS -> 180L
                else -> throw IllegalArgumentException("Unsupported intraday candle interval: $interval")
            }
        val bucketMillis = Duration.ofMinutes(minutes).toMillis()
        val sessionOpen = LocalTime.of(9, 0)
        val sessionOpenMillis = Duration.ofHours(9).toMillis()

        val buckets =
            trades.mapNotNull { trade ->
                val local = trade.time.atZone(marketZone)
                val date = local.toLocalDate()
                val sessionClose = sessionClose(date)
                val localTime = local.toLocalTime()
                if (localTime < sessionOpen || localTime > sessionClose) {
                    return@mapNotNull null
                }

                val dayStart = date.atStartOfDay(marketZone).toInstant()
                val sessionCloseInstant = date.atTime(sessionClose).atZone(marketZone).toInstant()
                // A trade stamped exactly at the close belongs to the final
                // bucket, not to a zero-length bucket starting at session end.
                val bucketReference = minOf(trade.time, sessionCloseInstant.minusNanos(1))
                val elapsed = Duration.between(dayStart.plusMillis(sessionOpenMillis), bucketReference).toMillis()
                val openTime =
                    dayStart.plusMillis(sessionOpenMillis)
                        .plusMillis((elapsed / bucketMillis) * bucketMillis)
                val closeTime = minOf(openTime.plusMillis(bucketMillis), sessionCloseInstant)
                openTime to (trade to closeTime)
            }.groupBy({ it.first }, { it.second })

        return buckets.toSortedMap().map { (openTime, bucketRows) ->
            val ordered = bucketRows.map { it.first }.sortedBy { it.time }
            val prices = ordered.map { it.price }
            val closeTime = bucketRows.first().second
            MarketCandle(
                instrumentId = instrumentId,
                interval = interval,
                openTime = openTime,
                closeTime = closeTime,
                open = prices.first(),
                high = prices.maxOrNull()!!,
                low = prices.minOrNull()!!,
                close = prices.last(),
                volume = ordered.fold(0L) { total, trade -> Math.addExact(total, trade.volume) },
                source = "TSETMC_TRADE_HISTORY",
            )
        }
    }

    private fun sessionClose(date: LocalDate): LocalTime =
        if (date >= EXTENDED_EQUITY_SESSION_START) {
            LocalTime.of(13, 0)
        } else {
            LocalTime.of(12, 30)
        }

    private fun parseTradeTime(
        raw: Long,
        date: LocalDate,
    ): Instant {
        require(raw in 0..235959) { "Invalid TSETMC trade time" }
        val text = raw.toString().padStart(6, '0')
        val time = LocalTime.parse(text, DateTimeFormatter.ofPattern("HHmmss"))
        return date.atTime(time).atZone(marketZone).toInstant()
    }

    private fun JsonObject.optionalPrimitive(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return (value as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("Invalid primitive field: $key")
    }

    /**
     * TSETMC's detailed endpoint exposes canceled as a nullable boolean.
     * A JSON null means the provider did not mark the trade as cancelled;
     * explicit true rows are discarded. Missing or malformed fields still fail
     * validation so a schema change cannot silently contaminate OHLCV.
     */
    private fun JsonObject.nullableBoolean(key: String): Boolean {
        val raw =
            this[key] ?: throw IllegalArgumentException("Missing boolean field: $key")
        if (raw == JsonNull) return false
        val value =
            raw as? JsonPrimitive ?: throw IllegalArgumentException("Invalid boolean field: $key")
        value.booleanOrNull?.let { return it }
        if (value.isString) {
            return when (value.content.lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> throw IllegalArgumentException("Invalid boolean text: $key")
            }
        }
        value.intOrNull?.let {
            if (it == 0 || it == 1) return it == 1
        }
        throw IllegalArgumentException("Invalid boolean field: $key")
    }

    private fun JsonObject.requiredLong(key: String): Long =
        requiredNumberText(key).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: $key")

    private fun JsonObject.requiredDecimal(key: String): BigDecimal =
        requiredNumberText(key).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Missing or invalid decimal field: $key")

    private fun JsonObject.requiredNumberText(key: String): String {
        val value =
            this[key] as? JsonPrimitive
                ?: throw IllegalArgumentException("Missing or invalid numeric field: $key")
        require(!value.isString) { "Numeric field must be a JSON number: $key" }
        return value.contentOrNull
            ?: throw IllegalArgumentException("Invalid numeric field: $key")
    }

    private fun invalid(
        at: Instant,
        message: String,
    ): ProviderResult.Failure =
        ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.INVALID_PAYLOAD,
                message = message,
                occurredAt = at,
                retryable = false,
            ),
        )

    private companion object {
        val EXTENDED_EQUITY_SESSION_START: LocalDate = LocalDate.of(2026, 12, 29)
    }
}
