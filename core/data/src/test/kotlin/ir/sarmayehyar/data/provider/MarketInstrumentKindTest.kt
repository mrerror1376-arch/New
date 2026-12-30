package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class MarketInstrumentKindTest {
    @Test
    fun classifiesCommonStockFromTsetmcYVal() {
        assertEquals(
            MarketInstrumentKind.COMMON_STOCK,
            quote("فولاد", "فولاد مبارکه اصفهان", 300).instrumentKind,
        )
    }

    @Test
    fun classifiesPreemptiveRightsFromTsetmcYVal() {
        assertEquals(
            MarketInstrumentKind.PREEMPTIVE_RIGHT,
            quote("فولادح", "حق تقدم فولاد", 301).instrumentKind,
        )
    }

    @Test
    fun classifiesCallAndPutOptionsWithoutMixingThemIntoStocks() {
        assertEquals(
            MarketInstrumentKind.OPTION,
            quote("ضفولاد", "اختیارخ فولاد", null).instrumentKind,
        )
        assertEquals(
            MarketInstrumentKind.OPTION,
            quote("طفولاد", "اختیارف فولاد", null).instrumentKind,
        )
    }

    @Test
    fun leavesOtherAndUnclassifiedInstrumentsOutOfTheThreeHunterGroups() {
        assertEquals(MarketInstrumentKind.OTHER, quote("اخزا", "اسناد خزانه", 310).instrumentKind)
        assertEquals(MarketInstrumentKind.OTHER, quote("نماد", "نماد نامشخص", null).instrumentKind)
    }

    private fun quote(
        symbol: String,
        fullName: String,
        yVal: Int?,
    ) = MarketWatchQuote(
        instrumentId = InstrumentId("12345678901234567"),
        symbol = symbol,
        fullName = fullName,
        marketFlow = 1,
        lastTradePrice = null,
        closingPrice = null,
        previousClose = null,
        firstPrice = null,
        minimumPrice = null,
        maximumPrice = null,
        tradedVolume = null,
        tradedValueRial = null,
        tradeCount = null,
        baseVolume = null,
        eventDate = null,
        eventTime = null,
        receivedAt = Instant.parse("2026-12-30T12:00:00Z"),
        instrumentTypeCode = yVal,
    )
}
