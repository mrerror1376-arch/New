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
 * The endpoint can include non-tradable/synthetic rows and optional fields with
 * sentinel values. A bad row or optional field must not invalidate unrelated,
 * well-formed instruments. Instrument identity and symbol remain strict.
 */
class TsetmcMarketWatchParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<List<MarketWatchQuote>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "Market-watch response root is not an object")
            val rows = root["marketwatch"] as? JsonArray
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
                    "TSETMC market-watch contained no usable instrument rows (rejected=$rejectedRows)"
                )
            }
            ProviderResult.Success(quotes, receivedAt)
        } catch (error: Exception) {
            invalid(
                receivedAt,
                "Malformed TSETMC market-watch envelope: ${error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun parseRow(row: JsonObject, receivedAt: Instant): MarketWatchQuote? {
        return try {
            val rawCode = row.requiredText("insCode")
            val instrumentId = InstrumentId(parseTsetmcInsCode(rawCode).value)
            val symbol = row.requiredText("lva").trim()
            val fullName = row.requiredText("lvc").trim()
            if (symbol.isBlank() || fullName.isBlank()) return null

            var minimum = row.optionalNonNegativeDecimal("pmn")
            var maximum = row.optionalNonNegativeDecimal("pmx")
            if (minimum != null && maximum != null && minimum > maximum) {
                minimum = null
                maximum = null
            }

            MarketWatchQuote(
                instrumentId = instrumentId,
                symbol = symbol,
                fullName = fullName,
                marketFlow = row.optionalLong("flow")?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt(),
                lastTradePrice = row.optionalNonNegativeDecimal("pdv"),
                closingPrice = row.optionalNonNegativeDecimal("pcl"),
                previousClose = row.optionalNonNegativeDecimal("py"),
                firstPrice = row.optionalNonNegativeDecimal("pf"),
                minimumPrice = minimum,
                maximumPrice = maximum,
                tradedVolume = row.optionalNonNegativeDecimal("qtj"),
                tradedValueRial = row.optionalNonNegativeDecimal("qtc"),
                tradeCount = row.optionalLong("ztt")?.takeIf { it >= 0L },
                baseVolume = row.optionalLong("bv")?.takeIf { it in 0L..Int.MAX_VALUE.toLong() },
                eventDate = row.optionalEventDate("dEven"),
                eventTime = row.optionalEventTime("hEven"),
                receivedAt = receivedAt
            )
        } catch (_: Exception) {
            // Invalid identity/required fields reject this row only.
            null
        }
    }

    private fun JsonObject.requiredText(key: String): String =
        optionalText(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: $key")

    private fun JsonObject.optionalText(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }

    private fun JsonObject.optionalNonNegativeDecimal(key: String): BigDecimal? =
        optionalText(key)?.trim()
            ?.takeIf { it.isNotEmpty() && it != "-" }
            ?.toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 }

    private fun JsonObject.optionalLong(key: String): Long? =
        optionalText(key)?.trim()
            ?.takeIf { it.isNotEmpty() && it != "-" }
            ?.toBigDecimalOrNull()
            ?.let { value -> runCatching { value.longValueExact() }.getOrNull() }

    private fun JsonObject.optionalEventDate(key: String): Int? {
        val value = optionalLong(key) ?: return null
        if (value !in 19000101L..29991231L) return null
        val date = value.toInt()
        return try {
            LocalDate.of(date / 10000, (date / 100) % 100, date % 100)
            date
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun JsonObject.optionalEventTime(key: String): Int? {
        val value = optionalLong(key) ?: return null
        if (value !in 0L..235959L) return null
        val normalized = value.toString().padStart(6, '0')
        val hour = normalized.substring(0, 2).toInt()
        val minute = normalized.substring(2, 4).toInt()
        val second = normalized.substring(4, 6).toInt()
        return value.toInt().takeIf { hour <= 23 && minute <= 59 && second <= 59 }
    }

    private fun invalid(at: Instant, message: String): ProviderResult.Failure =
        ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.INVALID_PAYLOAD,
                message = message,
                occurredAt = at,
                retryable = false
            )
        )
}
