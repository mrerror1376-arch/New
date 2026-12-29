package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketIndustryIndex
import ir.sarmayehyar.data.provider.MarketIndustryIndexPoint
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class TsetmcIndustryIndexParser(
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun parseIndices(
        payload: String,
        receivedAt: Instant,
        excludedCodes: Set<String> = emptySet(),
        marketFlow: Int = 1,
    ): ProviderResult<List<MarketIndustryIndex>> =
        try {
            require(marketFlow in 1..2)
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "TSETMC index catalog root is not an object")
            val rows =
                root["indexB1"] as? JsonArray
                    ?: return invalid(receivedAt, "TSETMC index catalog has no indexB1 array")
            val seen = HashSet<String>()
            val result = ArrayList<MarketIndustryIndex>(rows.size)
            rows.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val code =
                    row.text("insCode")?.let { runCatching { parseTsetmcInsCode(it).value }.getOrNull() }
                        ?: return@forEach
                if (code in excludedCodes || !seen.add(code)) return@forEach
                val name =
                    row.text("lVal30")?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                val value =
                    row.decimal("xDrNivJIdx004")?.takeIf { it.signum() >= 0 } ?: return@forEach
                result +=
                    MarketIndustryIndex(
                        instrumentCode = code,
                        name = name,
                        marketFlow = marketFlow,
                        value = value,
                        change = row.decimal("indexChange"),
                        changePercent = row.decimal("xVarIdxJRfV"),
                        receivedAt = receivedAt,
                    )
            }
            if (rows.isNotEmpty() && result.isEmpty()) {
                invalid(receivedAt, "TSETMC index catalog contained no valid industry rows")
            } else {
                ProviderResult.Success(result, receivedAt)
            }
        } catch (_: Exception) {
            invalid(receivedAt, "Malformed TSETMC index catalog")
        }

    fun parseIndexCodes(
        payload: String,
        receivedAt: Instant,
    ): ProviderResult<Set<String>> =
        try {
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "TSETMC selected-index root is not an object")
            val rows =
                root["indexB1"] as? JsonArray
                    ?: return invalid(receivedAt, "TSETMC selected-index response has no indexB1 array")
            val codes =
                rows.mapNotNull { element ->
                    val row = element as? JsonObject ?: return@mapNotNull null
                    row.text("insCode")?.let { runCatching { parseTsetmcInsCode(it).value }.getOrNull() }
                }.toSet()
            if (rows.isEmpty() || codes.isEmpty()) {
                invalid(receivedAt, "TSETMC selected-index response contained no valid identities")
            } else {
                ProviderResult.Success(codes, receivedAt)
            }
        } catch (_: Exception) {
            invalid(receivedAt, "Malformed TSETMC selected-index response")
        }

    fun parseHistory(
        payload: String,
        expectedCode: String,
        receivedAt: Instant,
    ): ProviderResult<List<MarketIndustryIndexPoint>> =
        try {
            val normalizedCode = parseTsetmcInsCode(expectedCode).value
            val root =
                json.parseToJsonElement(payload) as? JsonObject
                    ?: return invalid(receivedAt, "TSETMC index history root is not an object")
            val rows =
                root["indexB2"] as? JsonArray
                    ?: return invalid(receivedAt, "TSETMC index history has no indexB2 array")
            val points = ArrayList<MarketIndustryIndexPoint>(rows.size)
            val seenDates = HashSet<LocalDate>()
            rows.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val code =
                    row.text("insCode")?.let { runCatching { parseTsetmcInsCode(it).value }.getOrNull() }
                        ?: return@forEach
                require(code == normalizedCode) { "Index history contains a different instrument code" }
                val rawDate =
                    row.text("dEven")?.toIntOrNull() ?: return@forEach
                val date = LocalDate.parse(rawDate.toString(), DateTimeFormatter.BASIC_ISO_DATE)
                val value =
                    row.decimal("xNivInuClMresIbs")?.takeIf { it.signum() >= 0 } ?: return@forEach
                if (seenDates.add(date)) points += MarketIndustryIndexPoint(normalizedCode, date, value)
            }
            if (rows.isNotEmpty() && points.isEmpty()) {
                invalid(receivedAt, "TSETMC index history contained no valid observations")
            } else {
                ProviderResult.Success(points.sortedBy { it.date }, receivedAt)
            }
        } catch (_: Exception) {
            invalid(receivedAt, "Malformed TSETMC index history")
        }

    private fun JsonObject.text(key: String): String? {
        val value = this[key]?.takeUnless { it == JsonNull } as? JsonPrimitive ?: return null
        return value.contentOrNull
    }

    private fun JsonObject.decimal(key: String): BigDecimal? =
        text(key)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "-" }
            ?.toBigDecimalOrNull()

    private fun invalid(
        at: Instant,
        message: String,
    ) = ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.INVALID_PAYLOAD,
                message = message,
                occurredAt = at,
                retryable = false,
            ),
        )
}
