package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketIndustryIndex
import ir.sarmayehyar.data.provider.MarketIndustryIndexHistoryProvider
import ir.sarmayehyar.data.provider.MarketIndustryIndexPoint
import ir.sarmayehyar.data.provider.MarketIndustryIndexProvider
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant

class TsetmcIndustryIndexProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcIndustryIndexParser = TsetmcIndustryIndexParser(),
) : MarketIndustryIndexProvider, MarketIndustryIndexHistoryProvider {
    override fun fetchAllIndustryIndices(): ProviderResult<List<MarketIndustryIndex>> {
        val receivedAt = Instant.now()
        val excluded = mutableSetOf<String>()
        for (flow in 1..2) {
            when (val response = client.get(TsetmcEndpoints.selectedIndices(flow))) {
                is ProviderResult.Failure -> return response
                is ProviderResult.Success -> {
                    when (val parsed = parser.parseIndexCodes(response.value, response.receivedAt)) {
                        is ProviderResult.Failure -> return parsed
                        is ProviderResult.Success -> excluded.addAll(parsed.value)
                    }
                }
            }
        }

        val tse =
            when (val response = client.get(TsetmcEndpoints.allIndices(flow = 1))) {
                is ProviderResult.Failure -> return response
                is ProviderResult.Success ->
                    parser.parseIndices(response.value, response.receivedAt, excluded, marketFlow = 1)
            }
        val ifb =
            when (val response = client.get(TsetmcEndpoints.allIndices(flow = 2))) {
                is ProviderResult.Failure -> return response
                is ProviderResult.Success ->
                    parser.parseIndices(response.value, response.receivedAt, excluded, marketFlow = 2)
            }
        if (tse is ProviderResult.Failure) return tse
        if (ifb is ProviderResult.Failure) return ifb
        val rows = (tse as ProviderResult.Success).value + (ifb as ProviderResult.Success).value
        val unique = rows.distinctBy { it.instrumentCode }
        if (unique.isEmpty()) {
            return ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.PROVIDER_UNAVAILABLE,
                    "TSETMC returned no industry indices for either market",
                    receivedAt,
                    true,
                ),
            )
        }
        return ProviderResult.Success(
            unique.sortedByDescending { it.changePercent ?: BigDecimal.ZERO },
            receivedAt,
        )
    }

    override fun fetchHistory(instrumentCode: String): ProviderResult<List<MarketIndustryIndexPoint>> {
        val code =
            runCatching { TsetmcInsCode(instrumentCode) }.getOrElse {
                return ProviderResult.Failure(
                    ProviderFailure(
                        ProviderFailureKind.INVALID_PAYLOAD,
                        "Invalid TSETMC index instrument code",
                        Instant.now(),
                        false,
                    ),
                )
            }
        return when (val response = client.get(TsetmcEndpoints.indexHistory(code))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> parser.parseHistory(response.value, code.value, response.receivedAt)
        }
    }
}
