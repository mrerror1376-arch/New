package ir.sarmayehyar.data.provider

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class MarketIndustryIndex(
    val instrumentCode: String,
    val name: String,
    val marketFlow: Int,
    val value: BigDecimal,
    val change: BigDecimal?,
    val changePercent: BigDecimal?,
    val receivedAt: Instant,
) {
    init {
        require(instrumentCode.matches(Regex("[0-9]{15,20}")))
        require(name.isNotBlank())
        require(marketFlow in 1..2)
        require(value.signum() >= 0)
    }
}

data class MarketIndustryIndexPoint(
    val instrumentCode: String,
    val date: LocalDate,
    val value: BigDecimal,
) {
    init {
        require(instrumentCode.matches(Regex("[0-9]{15,20}")))
        require(value.signum() >= 0)
    }
}

fun interface MarketIndustryIndexProvider {
    fun fetchAllIndustryIndices(): ProviderResult<List<MarketIndustryIndex>>
}

fun interface MarketIndustryIndexHistoryProvider {
    fun fetchHistory(instrumentCode: String): ProviderResult<List<MarketIndustryIndexPoint>>
}
