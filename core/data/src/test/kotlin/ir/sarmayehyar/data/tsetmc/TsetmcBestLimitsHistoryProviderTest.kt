package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TsetmcBestLimitsHistoryProviderTest {
    private val instrumentId = InstrumentId("46348559193224090")
    private val tradingDate = LocalDate.parse("2026-12-22")
    private val receivedAt = Instant.parse("2026-12-22T12:00:00Z")
    private val zone = ZoneId.of("Asia/Tehran")

    private fun row(
        time: Int,
        level: Int,
        bid: Int = 3150 - (level - 1) * 10,
        ask: Int = 3160 + (level - 1) * 10,
        bidVolume: Int = 1000 * level,
        askVolume: Int = 900 * level,
    ): String {
        return "{\"hEven\":$time,\"number\":$level,\"zOrdMeDem\":2,\"zOrdMeOf\":3," +
            "\"pMeDem\":$bid,\"pMeOf\":$ask,\"qTitMeDem\":$bidVolume,\"qTitMeOf\":$askVolume}"
    }

    private fun payload(vararg rows: String): String {
        return """{"bestLimitsHistory":[${rows.joinToString(",")}] }"""
    }

    @Test
    fun `reconstructs five-level observed views from timestamped updates`() {
        val initialRows = (1..5).map { row(93000, it) }
        val changedLevel = row(93100, 1, bid = 3160, ask = 3170, bidVolume = 2500)
        val result =
            assertIs<ProviderResult.Success<TsetmcBestLimitsHistoryFeedData>>(
                TsetmcBestLimitsHistoryParser().parse(
                    payload(*(initialRows + changedLevel).toTypedArray()),
                    tradingDate,
                    receivedAt,
                ),
            )
        assertEquals(6, result.value.events.size)
        assertEquals(2, result.value.observations.size)
        val first = result.value.observations.first()
        val second = result.value.observations.last()
        assertTrue(first.hasFiveObservedLevels)
        assertFalse(first.depthVerified)
        assertEquals(3150, first.bestBid?.buyPrice?.toInt())
        assertEquals(3160, first.bestAsk?.sellPrice?.toInt())
        assertEquals(3160, second.bestBid?.buyPrice?.toInt())
        assertEquals(2500, second.bestBid?.buyVolume?.toInt())
        assertTrue(second.eventTime.isAfter(first.eventTime))
        assertEquals(
            tradingDate.atTime(9, 31).atZone(zone).toInstant(),
            second.eventTime,
        )
    }

    @Test
    fun `does not expose depth until all five levels have been observed`() {
        val partialRows = (1..4).map { row(93000, it) }
        val result =
            assertIs<ProviderResult.Success<TsetmcBestLimitsHistoryFeedData>>(
                TsetmcBestLimitsHistoryParser().parse(
                    payload(*partialRows.toTypedArray()),
                    tradingDate,
                    receivedAt,
                ),
            )
        assertTrue(result.value.observations.isEmpty())
    }

    @Test
    fun `rejects duplicate level updates at the same event time`() {
        val result =
            assertIs<ProviderResult.Failure>(
                TsetmcBestLimitsHistoryParser().parse(
                    payload(row(93000, 1), row(93000, 1, bid = 3140)),
                    tradingDate,
                    receivedAt,
                ),
            )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects event timestamps later than response receipt`() {
        val result =
            assertIs<ProviderResult.Failure>(
                TsetmcBestLimitsHistoryParser().parse(
                    payload(row(160000, 1)),
                    tradingDate,
                    receivedAt,
                ),
            )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects invalid level number and negative volume`() {
        val invalidLevel =
            TsetmcBestLimitsHistoryParser().parse(
                payload(row(93000, 6)),
                tradingDate,
                receivedAt,
            )
        val negativeVolume =
            TsetmcBestLimitsHistoryParser().parse(
                payload(row(93000, 1, bidVolume = -1)),
                tradingDate,
                receivedAt,
            )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(invalidLevel).error.kind,
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(negativeVolume).error.kind,
        )
    }

    @Test
    fun `provider requests the dated history endpoint and preserves identity`() {
        val body = payload(*(1..5).map { row(93000, it) }.toTypedArray())
        var requestedUrl: String? = null
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport { url ->
                    requestedUrl = url
                    TsetmcHttpResponse(200, body, receivedAt, "application/json")
                },
            )
        val provider =
            TsetmcBestLimitsHistoryProvider(
                client,
                clock = { receivedAt },
            )
        val result =
            assertIs<ProviderResult.Success<TsetmcBestLimitsHistoryFeed>>(
                provider.fetchHistory(instrumentId, tradingDate),
            )
        assertEquals(
            TsetmcEndpoints.bestLimitsHistory(TsetmcInsCode(instrumentId.value), tradingDate),
            requestedUrl,
        )
        assertEquals(instrumentId, result.value.instrumentId)
        assertEquals(tradingDate, result.value.tradingDate)
        assertEquals(1, result.value.observations.size)
    }

    @Test
    fun `provider rejects invalid instrument before transport`() {
        var called = false
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport {
                    called = true
                    TsetmcHttpResponse(200, payload(row(93000, 1)), receivedAt)
                },
            )
        val result =
            assertIs<ProviderResult.Failure>(
                TsetmcBestLimitsHistoryProvider(client, clock = { receivedAt })
                    .fetchHistory(InstrumentId("invalid"), tradingDate),
            )
        assertEquals(false, called)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
