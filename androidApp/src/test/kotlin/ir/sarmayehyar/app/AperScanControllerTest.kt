package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

class AperScanControllerTest {
    @Test
    fun emptyMarketDoesNotRequestDailyHistory() {
        val at = Instant.parse("2026-12-25T10:00:00Z")
        var state = AperUiState()
        val gateway = object : HunterScanGateway {
            override fun fetchMarketWatch(query: MarketWatchQuery,
                callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit) {
                callback(ProviderResult.Success(emptyList(), at))
            }
            override fun fetchDailyCandles(instrumentId: InstrumentId, from: Instant, until: Instant,
                callback: (ProviderResult<List<MarketCandle>>) -> Unit) {
                error("No history request expected")
            }
            override fun fetchClientTypeHistory(instrumentId: InstrumentId, fromDate: LocalDate,
                throughDate: LocalDate,
                callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit) {
                error("Aper does not use client flow")
            }
        }
        AperScanController(gateway, { state = it }, { at }).scan(AperRange.ONE_YEAR)
        assertFalse(state.loading)
        assertEquals(0, state.evaluated)
        assertEquals(0, state.skipped)
        assertEquals("نماد دارای معامله و ارزش معاملات معتبر پیدا نشد", state.error)
    }

    @Test
    fun scansEveryTradedInstrumentInsteadOfCappingAtEight() {
        val at = Instant.parse("2026-12-25T10:00:00Z")
        var state = AperUiState()
        var historyRequests = 0
        val quotes = (1..12).map { index ->
            MarketWatchQuote(
                instrumentId = InstrumentId(index.toString().padStart(15, '0')),
                symbol = "SYM$index",
                fullName = "Symbol $index",
                marketFlow = 1,
                lastTradePrice = BigDecimal("100"),
                closingPrice = BigDecimal("100"),
                previousClose = BigDecimal("99"),
                firstPrice = BigDecimal("100"),
                minimumPrice = BigDecimal("99"),
                maximumPrice = BigDecimal("101"),
                tradedVolume = BigDecimal("1000"),
                tradedValueRial = BigDecimal("100000"),
                tradeCount = 10,
                baseVolume = 100,
                eventDate = 20261225,
                eventTime = 130000,
                receivedAt = at
            )
        }
        val gateway = object : HunterScanGateway {
            override fun fetchMarketWatch(query: MarketWatchQuery,
                callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit) {
                callback(ProviderResult.Success(quotes, at))
            }
            override fun fetchDailyCandles(instrumentId: InstrumentId, from: Instant, until: Instant,
                callback: (ProviderResult<List<MarketCandle>>) -> Unit) {
                historyRequests++
                callback(ProviderResult.Success(emptyList(), at))
            }
            override fun fetchClientTypeHistory(instrumentId: InstrumentId, fromDate: LocalDate,
                throughDate: LocalDate,
                callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit) {
                error("Aper does not use client flow")
            }
        }

        AperScanController(gateway, { state = it }, { at }).scan(AperRange.ONE_YEAR)

        assertEquals(12, historyRequests)
        assertEquals(12, state.marketCount)
        assertEquals(12, state.scanned)
        assertEquals(0, state.evaluated)
        assertEquals(12, state.skipped)
    }

}
