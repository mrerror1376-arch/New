package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class TsetmcTradeHistoryParserTest {
    private val parser = TsetmcTradeHistoryParser()
    private val code = TsetmcInsCode("12345678901234567")
    private val date = LocalDate.parse("2026-12-23")
    private val receivedAt = Instant.parse("2026-12-23T12:00:00Z")
    private val instrument = InstrumentId(code.value)

    @Test
    fun `parses detailed trades and excludes cancelled rows`() {
        val payload = """{"tradeHistory":[
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":false},
            {"hEven":90100,"pTran":110,"qTitTran":20,"canceled":true},
            {"hEven":90200,"pTran":105,"qTitTran":5,"canceled":false}
        ]}"""
        val result =
            assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
                parser.parse(payload, code, date, receivedAt),
            )
        assertEquals(2, result.value.size)
        assertEquals(BigDecimal("100"), result.value.first().price)
        assertEquals(BigDecimal("105"), result.value.last().price)
    }

    @Test
    fun `rejects a trade row carrying a different instrument code`() {
        val payload = """{"tradeHistory":[{"insCode":"99999999999999999","hEven":90000,"pTran":100,"qTitTran":10,"canceled":false}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(payload, code, date, receivedAt))
    }

    @Test
    fun `accepts nullable cancellation flag and excludes only explicitly cancelled rows`() {
        val payload = """{"tradeHistory":[
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":null},
            {"hEven":90100,"pTran":101,"qTitTran":5,"canceled":false},
            {"hEven":90200,"pTran":102,"qTitTran":7,"canceled":true}
        ]}"""
        val result =
            assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
                parser.parse(payload, code, date, receivedAt),
            )
        assertEquals(2, result.value.size)
        assertEquals(listOf(BigDecimal("100"), BigDecimal("101")), result.value.map { it.price })
    }

    @Test
    fun `accepts numeric cancellation flags used by compatible payloads`() {
        val payload = """{"tradeHistory":[
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":0},
            {"hEven":90100,"pTran":101,"qTitTran":5,"canceled":1}
        ]}"""
        val result =
            assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
                parser.parse(payload, code, date, receivedAt),
            )
        assertEquals(1, result.value.size)
        assertEquals(BigDecimal("100"), result.value.single().price)
    }

    @Test
    fun `fails closed when cancellation flag is missing`() {
        val payload = """{"tradeHistory":[{"hEven":90000,"pTran":100,"qTitTran":10}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(payload, code, date, receivedAt))
    }

    @Test
    fun `rejects invalid time price and volume`() {
        val badTime = """{"tradeHistory":[{"hEven":250000,"pTran":100,"qTitTran":10,"canceled":false}]}"""
        val badPrice = """{"tradeHistory":[{"hEven":90000,"pTran":0,"qTitTran":10,"canceled":false}]}"""
        val badVolume = """{"tradeHistory":[{"hEven":90000,"pTran":100,"qTitTran":0,"canceled":false}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(badTime, code, date, receivedAt))
        assertIs<ProviderResult.Failure>(parser.parse(badPrice, code, date, receivedAt))
        assertIs<ProviderResult.Failure>(parser.parse(badVolume, code, date, receivedAt))
    }

    @Test
    fun `aggregates five minute candles with chronological OHLCV`() {
        val payload = """{"tradeHistory":[
            {"hEven":90430,"pTran":103,"qTitTran":7,"canceled":false},
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":false},
            {"hEven":90400,"pTran":98,"qTitTran":3,"canceled":false},
            {"hEven":91000,"pTran":105,"qTitTran":4,"canceled":false}
        ]}"""
        val trades =
            assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
                parser.parse(payload, code, date, receivedAt),
            ).value
        val candles = parser.toCandles(trades, instrument, CandleInterval.FIVE_MINUTES)
        assertEquals(2, candles.size)
        assertEquals(BigDecimal("100"), candles[0].open)
        assertEquals(BigDecimal("103"), candles[0].close)
        assertEquals(BigDecimal("103"), candles[0].high)
        assertEquals(BigDecimal("98"), candles[0].low)
        assertEquals(20L, candles[0].volume)
        assertEquals("TSETMC_TRADE_HISTORY", candles[0].source)
    }

    @Test
    fun `supports independent hourly and three hour buckets`() {
        val trades =
            listOf(
                trade("2026-12-23T09:05:00+03:30", "100", 1),
                trade("2026-12-23T10:05:00+03:30", "101", 2),
                trade("2026-12-23T12:05:00+03:30", "102", 3),
            )
        val hourly = parser.toCandles(trades, instrument, CandleInterval.ONE_HOUR)
        val threeHourly = parser.toCandles(trades, instrument, CandleInterval.THREE_HOURS)
        assertEquals(3, hourly.size)
        assertEquals(2, threeHourly.size)
        assertEquals(3L, threeHourly.first().volume)
        assertEquals(3L, threeHourly.last().volume)
    }

    @Test
    fun `rejects candle volume aggregation that overflows Long`() {
        val trades =
            listOf(
                trade("2026-12-23T09:05:00+03:30", "100", Long.MAX_VALUE),
                trade("2026-12-23T09:06:00+03:30", "101", 1),
            )
        assertFailsWith<ArithmeticException> {
            parser.toCandles(trades, instrument, CandleInterval.FIVE_MINUTES)
        }
    }

    @Test
    fun `rejects daily and unsupported intervals for trade aggregation`() {
        assertFailsWith<IllegalArgumentException> {
            parser.toCandles(emptyList(), instrument, CandleInterval.ONE_DAY)
        }
    }

    @Test
    fun `clips final intraday bars to the applicable session close and excludes preopen and TAL`() {
        val revisedScheduleTrades =
            listOf(
                trade("2026-12-30T08:55:00+03:30", "90", 2),
                trade("2026-12-30T12:05:00+03:30", "100", 10),
                trade("2026-12-30T12:59:00+03:30", "105", 20),
                trade("2026-12-30T13:15:00+03:30", "110", 30),
            )

        val hourly = parser.toCandles(revisedScheduleTrades, instrument, CandleInterval.ONE_HOUR)
        assertEquals(1, hourly.size)
        assertEquals(Instant.parse("2026-12-30T08:30:00Z"), hourly.single().openTime)
        assertEquals(Instant.parse("2026-12-30T09:30:00Z"), hourly.single().closeTime)
        assertEquals(30L, hourly.single().volume)

        val threeHourly = parser.toCandles(revisedScheduleTrades, instrument, CandleInterval.THREE_HOURS)
        assertEquals(1, threeHourly.size)
        assertEquals(Instant.parse("2026-12-30T09:30:00Z"), threeHourly.single().closeTime)
        assertEquals(30L, threeHourly.single().volume)

        val fiveMinute = parser.toCandles(revisedScheduleTrades, instrument, CandleInterval.FIVE_MINUTES)
        assertEquals(2, fiveMinute.size)
        assertEquals(Instant.parse("2026-12-30T09:30:00Z"), fiveMinute.last().closeTime)
        assertEquals(30L, fiveMinute.last().volume)

        val previousScheduleTrades =
            listOf(
                trade("2026-12-23T12:29:00+03:30", "100", 7),
                trade("2026-12-23T12:45:00+03:30", "120", 50),
            )
        val previousSchedule =
            parser.toCandles(previousScheduleTrades, instrument, CandleInterval.ONE_HOUR)
        assertEquals(1, previousSchedule.size)
        assertEquals(Instant.parse("2026-12-23T09:00:00Z"), previousSchedule.single().closeTime)
        assertEquals(7L, previousSchedule.single().volume)
    }

    private fun trade(
        time: String,
        price: String,
        volume: Long,
    ) = TsetmcTradeHistoryParser.Trade(
        Instant.parse(time).atZone(ZoneId.of("Asia/Tehran")).toInstant(),
        BigDecimal(price),
        volume,
    )
}
