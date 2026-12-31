package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TsetmcBestLimitsHistoryEvent(
    val eventTime: Instant,
    val update: TsetmcBestLimitUpdate,
)

data class TsetmcBestLimitsHistoryObservation(
    val eventTime: Instant,
    val levels: List<TsetmcBestLimitUpdate>,
) {
    val hasFiveObservedLevels: Boolean
        get() = levels.size == 5

    val depthVerified: Boolean = false
    val bids: List<TsetmcBestLimitUpdate>
        get() = levels.sortedByDescending { it.buyPrice ?: BigDecimal.ZERO }

    val asks: List<TsetmcBestLimitUpdate>
        get() = levels.sortedBy { it.sellPrice ?: BigDecimal.ZERO }

    val bestBid: TsetmcBestLimitUpdate?
        get() = bids.firstOrNull { it.buyPrice?.signum() == 1 }

    val bestAsk: TsetmcBestLimitUpdate?
        get() = asks.firstOrNull { it.sellPrice?.signum() == 1 }
}

data class TsetmcBestLimitsHistoryFeed(
    val instrumentId: InstrumentId,
    val tradingDate: LocalDate,
    val events: List<TsetmcBestLimitsHistoryEvent>,
    val observations: List<TsetmcBestLimitsHistoryObservation>,
)

data class TsetmcBestLimitsHistoryFeedData(
    val events: List<TsetmcBestLimitsHistoryEvent>,
    val observations: List<TsetmcBestLimitsHistoryObservation>,
)

/**
 * Parses dated BestLimitsHistory rows. hEven is exchange event time;
 * response receipt time is only a provenance boundary.
 *
 * Rows are level updates, not independent full observations. Levels are carried
 * forward only after their first observation. A five-level observation is
 * emitted only after all five levels have valid two-sided price and volume; it is not a verified exchange snapshot.
 */
class TsetmcBestLimitsHistoryParser(
    private val json: Json =
        Json {
            isLenient = false
            ignoreUnknownKeys = true
        },
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran"),
) {
    fun parse(
        payload: String,
        tradingDate: LocalDate,
        receivedAt: Instant,
    ): ProviderResult<TsetmcBestLimitsHistoryFeedData> {
        return try {
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "Best-limits history root is not an object")
            val rows =
                root["bestLimitsHistory"] as? JsonArray
                    ?: return invalid(receivedAt, "Best-limits history array is missing")
            val events =
                rows.mapIndexed { index, element ->
                    val row =
                        element as? JsonObject
                            ?: throw IllegalArgumentException("History row $index is not an object")
                    val eventTime = parseEventTime(row.requiredLong("hEven"), tradingDate)
                    require(!eventTime.isAfter(receivedAt)) {
                        "Best-limits event time is after response receipt"
                    }
                    val level = row.requiredLong("number")
                    require(level in 1L..5L) { "Best-limits level must be between 1 and 5" }
                    val update =
                        TsetmcBestLimitUpdate(
                            levelNumber = level.toInt(),
                            buyOrderCount = row.optionalLong("zOrdMeDem"),
                            sellOrderCount = row.optionalLong("zOrdMeOf"),
                            buyPrice = row.requiredDecimal("pMeDem"),
                            sellPrice = row.requiredDecimal("pMeOf"),
                            buyVolume = row.requiredDecimal("qTitMeDem"),
                            sellVolume = row.requiredDecimal("qTitMeOf"),
                        )
                    require(
                        listOfNotNull(update.buyOrderCount, update.sellOrderCount)
                            .all { it >= 0L },
                    ) { "Order counts must not be negative" }
                    require(
                        listOf(
                            requireNotNull(update.buyPrice),
                            requireNotNull(update.sellPrice),
                            requireNotNull(update.buyVolume),
                            requireNotNull(update.sellVolume),
                        ).all { it.signum() >= 0 },
                    ) { "Prices and volumes must not be negative" }
                    TsetmcBestLimitsHistoryEvent(eventTime, update)
                }.sortedWith(
                    compareBy<TsetmcBestLimitsHistoryEvent> { it.eventTime }
                        .thenBy { it.update.levelNumber },
                )
            require(events.isNotEmpty()) { "Best-limits history contains no events" }
            require(
                events.map { it.eventTime to it.update.levelNumber }.distinct().size ==
                    events.size,
            ) { "Duplicate level update at the same event time" }
            ProviderResult.Success(
                TsetmcBestLimitsHistoryFeedData(events, reconstructObservations(events)),
                receivedAt,
            )
        } catch (error: Exception) {
            invalid(
                receivedAt,
                "Malformed TSETMC best-limits history: " +
                    (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName),
            )
        }
    }

    private fun reconstructSnapshots(
        events: List<TsetmcBestLimitsHistoryEvent>,
    ): List<TsetmcBestLimitsHistoryObservation> {
        val state = linkedMapOf<Int, TsetmcBestLimitUpdate>()
        val observations = mutableListOf<TsetmcBestLimitsHistoryObservation>()
        events.groupBy { it.eventTime }.toSortedMap().forEach { (eventTime, updates) ->
            updates.forEach { state[it.update.levelNumber] = it.update }
            if (state.keys.containsAll(1..5) && state.values.all(::hasBothSides)) {
                val levels = (1..5).map { state.getValue(it) }
                if (hasValidPriceOrdering(levels)) {
                    observations += TsetmcBestLimitsHistoryObservation(eventTime, levels)
                }
            }
        }
        return observations
    }

    private fun hasBothSides(update: TsetmcBestLimitUpdate): Boolean =
        update.buyPrice != null &&
            update.sellPrice != null &&
            update.buyVolume != null &&
            update.sellVolume != null

    private fun hasValidPriceOrdering(levels: List<TsetmcBestLimitUpdate>): Boolean {
        val bids =
            levels.mapNotNull { it.buyPrice?.takeIf { price -> price.signum() > 0 } }
        val asks =
            levels.mapNotNull { it.sellPrice?.takeIf { price -> price.signum() > 0 } }
        val bidsOrdered = bids.zipWithNext().all { (left, right) -> left >= right }
        val asksOrdered = asks.zipWithNext().all { (left, right) -> left <= right }
        val notCrossed = bids.isEmpty() || asks.isEmpty() || bids.first() < asks.first()
        return bidsOrdered && asksOrdered && notCrossed
    }

    private fun parseEventTime(
        raw: Long,
        date: LocalDate,
    ): Instant {
        require(raw in 0L..235959L) { "Invalid TSETMC hEven value" }
        val value = raw.toString().padStart(6, '0')
        val time = LocalTime.parse(value, DateTimeFormatter.ofPattern("HHmmss"))
        return date.atTime(time).atZone(marketZone).toInstant()
    }

    private fun JsonObject.requiredLong(key: String): Long =
        optionalLong(key) ?: throw IllegalArgumentException("Missing integer field: $key")

    private fun JsonObject.optionalLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive =
            value as? JsonPrimitive
                ?: throw IllegalArgumentException("Invalid integer field: $key")
        require(!primitive.isString) { "Integer field must be numeric: $key" }
        val text =
            primitive.contentOrNull
                ?: throw IllegalArgumentException("Invalid integer field: $key")
        return text.toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Invalid integer field: $key")
    }

    private fun JsonObject.requiredDecimal(key: String): BigDecimal {
        val value = this[key] ?: throw IllegalArgumentException("Missing decimal field: $key")
        if (value == JsonNull) throw IllegalArgumentException("Null decimal field: $key")
        val primitive =
            value as? JsonPrimitive
                ?: throw IllegalArgumentException("Invalid decimal field: $key")
        require(!primitive.isString) { "Decimal field must be numeric: $key" }
        val text =
            primitive.contentOrNull
                ?: throw IllegalArgumentException("Invalid decimal field: $key")
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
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
}

class TsetmcBestLimitsHistoryProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcBestLimitsHistoryParser = TsetmcBestLimitsHistoryParser(),
    private val clock: () -> Instant = Instant::now,
) {
    fun fetchHistory(
        instrumentId: InstrumentId,
        tradingDate: LocalDate,
    ): ProviderResult<TsetmcBestLimitsHistoryFeed> {
        val requestedAt = clock()
        val insCode =
            try {
                TsetmcInsCode(instrumentId.value)
            } catch (_: IllegalArgumentException) {
                return invalid(requestedAt, "Instrument ID is not a valid TSETMC InsCode")
            }
        return when (
            val response =
                client.get(TsetmcEndpoints.bestLimitsHistory(insCode, tradingDate))
        ) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success ->
                when (
                    val parsed =
                        parser.parse(response.value, tradingDate, response.receivedAt)
                ) {
                    is ProviderResult.Failure -> parsed
                    is ProviderResult.Success ->
                        ProviderResult.Success(
                            TsetmcBestLimitsHistoryFeed(
                                instrumentId = instrumentId,
                                tradingDate = tradingDate,
                                events = parsed.value.events,
                                observations = parsed.value.observations,
                            ),
                            response.receivedAt,
                        )
                }
        }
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
}
