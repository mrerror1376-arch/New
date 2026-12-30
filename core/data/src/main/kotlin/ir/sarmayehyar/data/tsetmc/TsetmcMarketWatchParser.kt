package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketWatchQuote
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
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate

/**
 * Defensive parser for TSETMC's bulk market-watch response.
 *
 * TSETMC and its proxy variants expose both abbreviated fields (lva, pdv,
 * qtj, ...) and descriptive fields (lVal18AFC, pDrCotVal, qTotTran5J, ...).
 * Both schemas are accepted so a valid row is not silently discarded merely
 * because the upstream response uses the other field naming convention.
 */
class TsetmcMarketWatchParser(
    private val json: Json =
        Json {
            isLenient = false
            ignoreUnknownKeys = true
        },
) {
    fun parse(
        payload: String,
        receivedAt: Instant,
    ): ProviderResult<List<MarketWatchQuote>> {
        return try {
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "Market-watch response root is not an object")
            val rows =
                (root["marketwatch"] ?: root["MarketWatch"] ?: root["marketWatch"]) as? JsonArray
                    ?: return invalid(receivedAt, "Market-watch response has no marketwatch array")

            val quotes = ArrayList<MarketWatchQuote>(rows.size)
            val seen = HashSet<String>()
            var rejectedRows = 0
            rows.forEach { element ->
                val row = element as? JsonObject
                val quote = row?.let { parseRow(it, receivedAt) }
                if (quote == null || !seen.add(quote.instrumentId.value)) {
                    rejectedRows++
                } else {
                    quotes += quote
                }
            }

            if (rows.isNotEmpty() && quotes.isEmpty()) {
                return invalid(
                    receivedAt,
                    "TSETMC market-watch contained no usable instrument rows (rejected=$rejectedRows)",
                )
            }
            ProviderResult.Success(quotes, receivedAt)
        } catch (error: Exception) {
            invalid(
                receivedAt,
                "Malformed TSETMC market-watch envelope: ${error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName}",
            )
        }
    }

    private fun parseRow(
        row: JsonObject,
        receivedAt: Instant,
    ): MarketWatchQuote? {
        return try {
            val rawCode = row.requiredText("insCode", "InsCode")
            val instrumentId = InstrumentId(parseTsetmcInsCode(rawCode).value)
            // Accuracy accepts any available display-name field; some TSETMC
            // variants omit lva/lvc but still provide lVal30.
            val symbol = row.requiredText("lva", "lVal18AFC", "LVal18AFC", "lVal30", "LVal30").trim()
            val fullName =
                row.optionalText("lvc", "lVal30", "LVal30")
                    ?.trim()?.takeIf { it.isNotBlank() } ?: symbol
            if (symbol.isBlank()) return null

            var minimum = row.optionalNonNegativeDecimal("pmn", "priceMin", "pMin")
            var maximum = row.optionalNonNegativeDecimal("pmx", "priceMax", "pMax")
            if (minimum != null && maximum != null && minimum > maximum) {
                minimum = null
                maximum = null
            }

            MarketWatchQuote(
                instrumentId = instrumentId,
                symbol = symbol,
                fullName = fullName,
                marketFlow = row.optionalLong("flow")?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt(),
                lastTradePrice = row.optionalNonNegativeDecimal("pdv", "pDrCotVal"),
                closingPrice = row.optionalNonNegativeDecimal("pcl", "pClosing"),
                previousClose = row.optionalNonNegativeDecimal("py", "priceYesterday"),
                firstPrice = row.optionalNonNegativeDecimal("pf", "priceFirst"),
                minimumPrice = minimum,
                maximumPrice = maximum,
                tradedVolume = row.optionalNonNegativeDecimal("qtj", "qTotTran5J"),
                tradedValueRial = row.optionalNonNegativeDecimal("qtc", "qTotCap"),
                tradeCount = row.optionalLong("ztt", "zTotTran")?.takeIf { it >= 0L },
                baseVolume = row.optionalLong("bv", "baseVolume")?.takeIf { it >= 0L },
                eventDate = row.optionalEventDate("dEven", "DEven"),
                eventTime = row.optionalEventTime("hEven", "HEven"),
                receivedAt = receivedAt,
                instrumentTypeCode =
                    row.optionalLong("yVal", "yval")
                        ?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }
                        ?.toInt(),
            )
        } catch (_: Exception) {
            // Invalid identity/required fields reject this row only.
            null
        }
    }

    private fun JsonObject.firstValue(vararg keys: String) =
        keys.firstNotNullOfOrNull { key ->
            this[key]?.takeUnless { it == JsonNull }
        }

    private fun JsonObject.requiredText(vararg keys: String): String =
        optionalText(*keys)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: ${keys.joinToString("/")}")

    private fun JsonObject.optionalText(vararg keys: String): String? {
        val primitive = firstValue(*keys) as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }

    private fun JsonObject.optionalNonNegativeDecimal(vararg keys: String): BigDecimal? =
        optionalText(*keys)?.trim()
            ?.takeIf { it.isNotEmpty() && it != "-" }
            ?.toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 }

    private fun JsonObject.optionalLong(vararg keys: String): Long? =
        optionalText(*keys)?.trim()
            ?.takeIf { it.isNotEmpty() && it != "-" }
            ?.toBigDecimalOrNull()
            ?.let { value -> runCatching { value.longValueExact() }.getOrNull() }

    private fun JsonObject.optionalEventDate(vararg keys: String): Int? {
        val value = optionalLong(*keys) ?: return null
        if (value !in 19000101L..29991231L) return null
        val date = value.toInt()
        return try {
            LocalDate.of(date / 10000, (date / 100) % 100, date % 100)
            date
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun JsonObject.optionalEventTime(vararg keys: String): Int? {
        val value = optionalLong(*keys) ?: return null
        if (value !in 0L..235959L) return null
        val normalized = value.toString().padStart(6, '0')
        val hour = normalized.substring(0, 2).toInt()
        val minute = normalized.substring(2, 4).toInt()
        val second = normalized.substring(4, 6).toInt()
        return value.toInt().takeIf { hour <= 23 && minute <= 59 && second <= 59 }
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
