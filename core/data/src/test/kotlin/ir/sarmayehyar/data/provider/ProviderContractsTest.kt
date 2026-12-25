package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketObservation
import ir.sarmayehyar.domain.MarketSnapshot
import ir.sarmayehyar.domain.DataQuality
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class ProviderContractsTest {
    private val instrument = InstrumentId("IRO1TEST0001")
    private val now = Instant.parse("2026-12-22T10:00:00Z")

    @Test
    fun `provider success carries value and receive timestamp`() {
        val snapshot = MarketSnapshot(
            instrumentId = instrument,
            snapshotTime = now.minusSeconds(1),
            receivedTime = now,
            source = "fixture",
            observations = listOf(
                MarketObservation(
                    instrumentId = instrument,
                    metric = "last_price",
                    value = BigDecimal.ZERO,
                    unit = "IRR",
                    eventTime = now.minusSeconds(1),
                    receivedTime = now,
                    source = "fixture",
                    quality = DataQuality.VALID
                )
            )
        )
        val result: ProviderResult<MarketSnapshot> = ProviderResult.Success(snapshot, now)
        val success = assertIs<ProviderResult.Success<MarketSnapshot>>(result)
        assertEquals(now, success.receivedAt)
        assertEquals(BigDecimal.ZERO, success.value.observation("last_price")?.value)
    }

    @Test
    fun `provider failure is explicit and never masquerades as a zero value`() {
        val result: ProviderResult<String> = ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.TIMEOUT,
                message = "Provider timed out",
                occurredAt = now,
                retryable = true
            )
        )
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.TIMEOUT, failure.error.kind)
        assertEquals(true, failure.error.retryable)
    }

    @Test
    fun `rejects blank provider failure message`() {
        assertFailsWith<IllegalArgumentException> {
            ProviderFailure(ProviderFailureKind.UNKNOWN, " ", now, false)
        }
    }

    @Test
    fun `rejects empty candle query interval`() {
        assertFailsWith<IllegalArgumentException> {
            CandleQuery(instrument, CandleInterval.ONE_DAY, now, now)
        }
    }

    @Test
    fun `rejects reversed candle query interval`() {
        assertFailsWith<IllegalArgumentException> {
            CandleQuery(instrument, CandleInterval.ONE_DAY, now, now.minusSeconds(1))
        }
    }

    @Test
    fun `accepts a bounded candle query`() {
        val query = CandleQuery(
            instrument,
            CandleInterval.FIVE_MINUTES,
            now.minusSeconds(600),
            now
        )
        assertEquals(CandleInterval.FIVE_MINUTES, query.interval)
    }
}
