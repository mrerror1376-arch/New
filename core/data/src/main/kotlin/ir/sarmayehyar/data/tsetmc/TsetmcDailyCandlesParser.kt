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
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Strict parser for ClosingPrice/GetClosingPriceDailyList/{insCode}/{top}.
 *
 * This endpoint's closingPriceDaily rows provide dEven, priceFirst,
 * priceMax, priceMin, pClosing, pDrCotVal, priceYesterday, qTotTran5J and qTotCap.
 * It is deliberately used
 * instead of guessing the undocumented ChartData row layout.
 *
 * Halt/placeholder rows are preserved as reported. Consumers must not
 * infer returns from zero-price/zero-volume rows until trading-state and
 * corporate-action filtering are applied.
 */
class TsetmcDailyCandlesParser(
    private val json: Json =
        Json {
            isLenient = false
            ignoreUnknownKeys = true
        },
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran"),
) {
    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        receivedAt: Instant,
    ): ProviderResult<List<MarketCandle>> {
        return try {
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "TSETMC daily history root is not an object")
            val rows =
                (root["closingPriceDaily"] ?: root["ClosingPriceDaily"]) as? JsonArray
                    ?: return invalid(receivedAt, "TSETMC response has no closingPriceDaily array")

            val candles =
                rows.mapIndexed { index, element ->
                    val row =
                        element as? JsonObject
                            ?: throw IllegalArgumentException("Daily history row $index is not an object")
                    val code = TsetmcInsCode(row.requiredString("insCode", "InsCode"))
                    require(code == expectedInsCode) {
                        "Daily history row belongs to another instrument"
                    }
                    val date =
                        LocalDate.parse(
                            row.requiredLong("dEven", "DEven", "date").toString(),
                            DateTimeFormatter.BASIC_ISO_DATE,
                        )
                    val openTime = date.atStartOfDay(marketZone).toInstant()
                    require(!openTime.isAfter(receivedAt)) {
                        "Daily history contains a trading date after the response receipt time"
                    }
                    val open = row.requiredDecimal("priceFirst", "PriceFirst", "pFirst")
                    val high = row.requiredDecimal("priceMax", "PriceMax")
                    val low = row.requiredDecimal("priceMin", "PriceMin")
                    val close = row.requiredDecimal("pClosing", "PClosing", "pDrCotVal", "PDrCotVal")
                    val volume = row.requiredLong("qTotTran5J", "QTotTran5J")
                    require(volume >= 0) { "Daily volume must not be negative" }
                    require(high >= low) { "Daily high must not be below daily low" }

                    MarketCandle(
                        instrumentId = InstrumentId(code.value),
                        interval = CandleInterval.ONE_DAY,
                        openTime = openTime,
                        closeTime = date.plusDays(1).atStartOfDay(marketZone).toInstant(),
                        open = open,
                        // pClosing is volume-weighted against the base volume, so TSETMC
                        // can legitimately report it outside the day's traded range.
                        high = high.max(close),
                        low = low.min(close),
                        close = close,
                        volume = volume,
                        source = "TSETMC",
                        previousClose = row.optionalDecimal("priceYesterday", "PriceYesterday", "pYVal"),
                        lastTradePrice = row.optionalDecimal("pDrCotVal", "PDrCotVal"),
                        tradedValueRial = row.optionalDecimal("qTotCap", "QTotCap"),
                    )
                }

            require(candles.map { it.openTime }.distinct().size == candles.size) {
                "Daily history contains duplicate trading dates"
            }
            ProviderResult.Success(candles.sortedBy { it.openTime }, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC daily closing-price history payload")
        }
    }

    private fun JsonObject.firstPresent(vararg keys: String) = keys.firstNotNullOfOrNull { key -> this[key]?.takeUnless { it == JsonNull } }

    private fun JsonObject.requiredString(vararg keys: String): String =
        optionalPrimitive(*keys)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: ${keys.joinToString("/")}")

    private fun JsonObject.requiredLong(vararg keys: String): Long =
        requiredNumberText(*keys).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: ${keys.joinToString("/")}")

    private fun JsonObject.optionalDecimal(vararg keys: String): BigDecimal? {
        val value = firstPresent(*keys) ?: return null
        val primitive =
            value as? JsonPrimitive
                ?: throw IllegalArgumentException("Invalid decimal field: ${keys.joinToString("/")}")
        val text =
            primitive.contentOrNull?.trim()
                ?: throw IllegalArgumentException("Invalid decimal field: ${keys.joinToString("/")}")
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: ${keys.joinToString("/")}")
    }

    private fun JsonObject.requiredDecimal(vararg keys: String): BigDecimal =
        requiredNumberText(*keys).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Missing or invalid decimal field: ${keys.joinToString("/")}")

    private fun JsonObject.requiredNumberText(vararg keys: String): String {
        val value =
            firstPresent(*keys) as? JsonPrimitive
                ?: throw IllegalArgumentException("Missing or invalid numeric field: ${keys.joinToString("/")}")
        require(!value.isString) { "Numeric field must be a JSON number: ${keys.joinToString("/")}" }
        return value.contentOrNull
            ?: throw IllegalArgumentException("Invalid numeric field: ${keys.joinToString("/")}")
    }

    private fun JsonObject.optionalPrimitive(vararg keys: String): String? {
        val value = firstPresent(*keys) ?: return null
        return (value as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("Invalid primitive field: ${keys.joinToString("/")}")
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
