package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeakRadarTest {
    private fun candle(
        day: Int,
        high: Int,
        close: Int,
        previous: Int? = null,
    ): MarketCandle {
        val open = Instant.parse("2025-01-01T06:00:00Z").plusSeconds(day * 86_400L)
        return MarketCandle(
            instrumentId = InstrumentId("1"),
            interval = CandleInterval.ONE_DAY,
            openTime = open,
            closeTime = open.plusSeconds(3_600),
            open = BigDecimal(close),
            high = BigDecimal(high),
            low = BigDecimal(close),
            close = BigDecimal(close),
            volume = 100,
            source = "test",
            previousClose = previous?.let { BigDecimal(it) },
        )
    }

    @Test
    fun shortHistoryGivesNoReport() {
        assertNull(PeakRadar.evaluate(List(60) { candle(it, 110, 100) }))
    }

    @Test
    fun latestSessionIsExcludedFromPeak() {
        val report =
            PeakRadar.evaluate(List(60) { candle(it, 110, 100) } + candle(60, 130, 121))!!
        assertEquals(110.0, report.levels.first().peakPrice, 0.001)
        assertEquals(10.0, report.levels.first().changeFromPeakPercent, 0.001)
        assertEquals(60, report.levels.last().sessions)
    }

    @Test
    fun corporateActionAdjustsOlderHighs() {
        val report =
            PeakRadar.evaluate(
                List(60) { candle(it, 200, 200) } + candle(60, 100, 100, previous = 100),
            )!!
        assertEquals(100.0, report.levels.first().peakPrice, 0.001)
    }

    @Test
    fun mixedInstrumentAndOverlappingSessionsAreRejected() {
        val base = List(61) { candle(it, 110, 100) }
        assertNull(PeakRadar.evaluate(base.dropLast(1) + base.last().copy(instrumentId = InstrumentId("2"))))
        assertNull(PeakRadar.evaluate(base.dropLast(1) + base.last().copy(openTime = base[10].closeTime.minusSeconds(1))))
    }

    @Test
    fun invalidOhlcAndOutOfRangeLastPriceAreRejected() {
        val base = List(61) { candle(it, 110, 100) }
        assertFailsWith<IllegalArgumentException> {
            base.last().copy(high = BigDecimal("90"))
        }
        assertNull(
            PeakRadar.evaluate(
                base.dropLast(1) + base.last().copy(lastTradePrice = BigDecimal("120")),
            ),
        )
    }

    @Test
    fun alertDirectionAndSymbolNormalization() {
        assertTrue(priceAlertReached(90.0, 100.0, AlertDirection.BELOW))
        assertFalse(priceAlertReached(90.0, 100.0, AlertDirection.ABOVE))
        assertEquals("کی", normalizeSymbol(" كي "))
    }
}
