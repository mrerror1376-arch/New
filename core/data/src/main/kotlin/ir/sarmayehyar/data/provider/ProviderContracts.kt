package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.MarketSnapshot
import ir.sarmayehyar.domain.CandleInterval
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class ProviderFailureKind { NETWORK, TIMEOUT, RATE_LIMITED, UNAUTHORIZED, NOT_FOUND, INVALID_PAYLOAD, PROVIDER_UNAVAILABLE, UNKNOWN }

data class ProviderFailure(val kind: ProviderFailureKind, val message: String, val occurredAt: Instant, val retryable: Boolean) {
    init { require(message.isNotBlank()) { "Provider failure message must not be blank" } }
}

sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T, val receivedAt: Instant) : ProviderResult<T>
    data class Failure(val error: ProviderFailure) : ProviderResult<Nothing>
}

fun interface MarketSnapshotProvider { fun fetchSnapshot(instrumentId: InstrumentId): ProviderResult<MarketSnapshot> }

/** Provider-neutral trading-state assessment, separate from price snapshots. */
fun interface InstrumentTradingStatusProvider {
    fun fetchTradingAssessment(instrumentId: InstrumentId): ProviderResult<InstrumentTradingAssessment>
}

data class CandleQuery(val instrumentId: InstrumentId, val interval: CandleInterval, val from: Instant, val until: Instant) {
    init { require(until.isAfter(from)) { "Candle query until must be after from" } }
}

fun interface CandleHistoryProvider { fun fetchCandles(query: CandleQuery): ProviderResult<List<MarketCandle>> }

/** Normalized daily natural/legal client activity; raw provider payloads stay outside this contract. */
data class ClientTypeDailyActivity(
    val tradingDate: LocalDate,
    val naturalBuyVolume: BigDecimal, val legalBuyVolume: BigDecimal,
    val naturalSellVolume: BigDecimal, val legalSellVolume: BigDecimal,
    val naturalBuyValue: BigDecimal, val legalBuyValue: BigDecimal,
    val naturalSellValue: BigDecimal, val legalSellValue: BigDecimal,
    val naturalBuyCount: Long, val legalBuyCount: Long,
    val naturalSellCount: Long, val legalSellCount: Long
) {
    init {
        require(listOf(naturalBuyVolume, legalBuyVolume, naturalSellVolume, legalSellVolume,
            naturalBuyValue, legalBuyValue, naturalSellValue, legalSellValue).all { it.signum() >= 0 })
        require(listOf(naturalBuyCount, legalBuyCount, naturalSellCount, legalSellCount).all { it >= 0 })
    }
    val naturalNetValue: BigDecimal get() = naturalBuyValue.subtract(naturalSellValue)
    val legalNetValue: BigDecimal get() = legalBuyValue.subtract(legalSellValue)
}

data class ClientTypeHistoryQuery(val instrumentId: InstrumentId, val fromDate: LocalDate, val throughDate: LocalDate) {
    init { require(!throughDate.isBefore(fromDate)) { "Client history end date must not precede start date" } }
}

fun interface ClientTypeHistoryProvider {
    fun fetchClientTypeHistory(query: ClientTypeHistoryQuery): ProviderResult<List<ClientTypeDailyActivity>>
}

data class InstrumentSearchResult(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?
) {
    init {
        require(symbol.isNotBlank()) { "Instrument symbol must not be blank" }
        require(fullName.isNotBlank()) { "Instrument full name must not be blank" }
    }
}

data class InstrumentSearchQuery(val text: String) {
    init { require(text.isNotBlank()) { "Instrument search query must not be blank" } }
}

fun interface InstrumentSearchProvider {
    fun search(query: InstrumentSearchQuery): ProviderResult<List<InstrumentSearchResult>>
}

data class InstrumentDetails(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?,
    val marketFlow: Int?,
    val totalShares: BigDecimal?,
    val baseVolume: Long?,
    val eps: BigDecimal?,
    val sectorPe: BigDecimal?,
    val priceToSales: BigDecimal?,
    val sectorName: String?,
    val minimumPriceLimit: BigDecimal?,
    val maximumPriceLimit: BigDecimal?,
    val dataDate: Int?
) {
    init {
        require(symbol.isNotBlank()) { "Instrument symbol must not be blank" }
        require(fullName.isNotBlank()) { "Instrument full name must not be blank" }
        require(marketFlow == null || marketFlow >= 0) { "Market flow must not be negative" }
        require(totalShares == null || totalShares.signum() >= 0) { "Total shares must not be negative" }
        require(baseVolume == null || baseVolume >= 0) { "Base volume must not be negative" }
        require(minimumPriceLimit == null || minimumPriceLimit.signum() >= 0)
        require(maximumPriceLimit == null || maximumPriceLimit.signum() >= 0)
        require(minimumPriceLimit == null || maximumPriceLimit == null ||
            minimumPriceLimit <= maximumPriceLimit) { "Minimum price limit exceeds maximum" }
    }
}

fun interface InstrumentDetailsProvider {
    fun fetchDetails(instrumentId: InstrumentId): ProviderResult<InstrumentDetails>
}
