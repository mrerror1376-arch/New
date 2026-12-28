package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class TsetmcMarketWatchProviderTest {
    private val receivedAt = Instant.parse("2026-12-23T10:00:00Z")
    private val row = """{
        "insCode":"46348559193224090",
        "lva":"فولاد",
        "lvc":"فولاد مباركه اصفهان",
        "flow":1,
        "pdv":3210,
        "pcl":3200,
        "py":3150,
        "pf":3160,
        "pmn":3100,
        "pmx":3250,
        "qtj":1250000,
        "qtc":4000000000,
        "ztt":850,
        "bv":5000000,
        "hEven":123045
    }"""

    private fun provider(body: String = """{"marketwatch":[$row]}"""): TsetmcMarketWatchProvider {
        val expectedUrl = TsetmcEndpoints.marketWatch()
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport { url ->
                    assertEquals(expectedUrl, url)
                    TsetmcHttpResponse(200, body, receivedAt, "application/json")
                },
            )
        return TsetmcMarketWatchProvider(client)
    }

    @Test
    fun `maps full market quote and keeps traded value separate from volume`() {
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider().fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("فولاد", quote.symbol)
        assertEquals("46348559193224090", quote.instrumentId.value)
        assertEquals(BigDecimal("4000000000"), quote.tradedValueRial)
        assertEquals(BigDecimal("1250000"), quote.tradedVolume)
        assertEquals(850L, quote.tradeCount)
        assertEquals(123045, quote.eventTime)
        assertNull(quote.eventDate)
        assertEquals(receivedAt, quote.receivedAt)
    }

    @Test
    fun `parses descriptive TSETMC market watch field names used by Accuracy`() {
        val descriptive =
            row
                .replace("\"lva\":", "\"lVal18AFC\":")
                .replace("\"lvc\":", "\"lVal30\":")
                .replace("\"pdv\":", "\"pDrCotVal\":")
                .replace("\"pcl\":", "\"pClosing\":")
                .replace("\"py\":", "\"priceYesterday\":")
                .replace("\"pf\":", "\"priceFirst\":")
                .replace("\"pmn\":", "\"priceMin\":")
                .replace("\"pmx\":", "\"priceMax\":")
                .replace("\"qtj\":", "\"qTotTran5J\":")
                .replace("\"qtc\":", "\"qTotCap\":")
                .replace("\"ztt\":", "\"zTotTran\":")
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$descriptive]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("فولاد", quote.symbol)
        assertEquals("فولاد مباركه اصفهان", quote.fullName)
        assertEquals(BigDecimal("3210"), quote.lastTradePrice)
        assertEquals(BigDecimal("3200"), quote.closingPrice)
        assertEquals(BigDecimal("1250000"), quote.tradedVolume)
        assertEquals(BigDecimal("4000000000"), quote.tradedValueRial)
        assertEquals(850L, quote.tradeCount)
    }

    @Test
    fun `accepts market rows with only the long display name field`() {
        val longNameOnly = """{
            "insCode":"46348559193224090",
            "lVal30":"نماد با نام بلند",
            "qTotTran5J":1250000
        }"""
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$longNameOnly]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("نماد با نام بلند", quote.symbol)
        assertEquals("نماد با نام بلند", quote.fullName)
        assertEquals(BigDecimal("1250000"), quote.tradedVolume)
    }

    @Test
    fun `preserves precision when InsCode is returned as a JSON number`() {
        val numericInsCode =
            row.replace(
                "\"insCode\":\"46348559193224090\"",
                "\"insCode\":46348559193224090",
            )
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$numericInsCode]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("46348559193224090", quote.instrumentId.value)
    }

    @Test
    fun `rejects fractional numeric InsCode instead of rounding it`() {
        val fractionalInsCode =
            row.replace(
                "\"insCode\":\"46348559193224090\"",
                "\"insCode\":46348559193224090.5",
            )
        val result =
            provider("""{"marketwatch":[$fractionalInsCode]}""")
                .fetchMarketWatch(MarketWatchQuery())
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(result).error.kind,
        )
    }

    @Test
    fun `skips non instrument rows and preserves valid market rows`() {
        val invalidId = row.replace("\"insCode\":\"46348559193224090\"", "\"insCode\":\"0\"")
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$invalidId,$row]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quotes = result.value as List<*>
        assertEquals(1, quotes.size)
        assertEquals("فولاد", (quotes.single() as ir.sarmayehyar.data.provider.MarketWatchQuote).symbol)
    }

    @Test
    fun `fails clearly when every market row has an invalid instrument identity`() {
        val invalidId = row.replace("\"insCode\":\"46348559193224090\"", "\"insCode\":\"0\"")
        val result = provider("""{"marketwatch":[$invalidId]}""").fetchMarketWatch(MarketWatchQuery())
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }

    @Test
    fun `accepts an empty market watch result`() {
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        assertEquals(0, (result.value as List<*>).size)
    }

    @Test
    fun `rejects missing marketwatch envelope`() {
        val result =
            assertIs<ProviderResult.Failure>(
                provider("{}").fetchMarketWatch(MarketWatchQuery()),
            )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `keeps first quote and skips duplicate instrument rows`() {
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$row,$row]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        assertEquals(1, (result.value as List<*>).size)
    }

    @Test
    fun `invalid optional trading fields are omitted without losing the quote`() {
        val invalidValue = row.replace("\"qtc\":4000000000", "\"qtc\":-1")
        val invertedLimits = row.replace("\"pmn\":3100", "\"pmn\":3300")
        val first =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$invalidValue]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val firstQuote = (first.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertNull(firstQuote.tradedValueRial)

        val second =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$invertedLimits]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val secondQuote = (second.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertNull(secondQuote.minimumPrice)
        assertNull(secondQuote.maximumPrice)
    }

    @Test
    fun `ignores impossible optional event dates without discarding market quotes`() {
        val invalidDate = row.replace("\"hEven\":123045", "\"dEven\":20260230, \"hEven\":123045")
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$invalidDate]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertNull(quote.eventDate)
        assertEquals("فولاد", quote.symbol)
    }

    @Test
    fun `omits impossible optional event times without losing the quote`() {
        val invalidTime = row.replace("\"hEven\":123045", "\"hEven\":126060")
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$invalidTime]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertNull(quote.eventTime)
    }

    @Test
    fun `maps valid event date and compact time from TSETMC payload`() {
        val validEvent = row.replace("\"hEven\":123045", "\"dEven\":20261224, \"hEven\":93000")
        val result =
            assertIs<ProviderResult.Success<*>>(
                provider("""{"marketwatch":[$validEvent]}""").fetchMarketWatch(MarketWatchQuery()),
            )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote

        assertEquals(20261224, quote.eventDate)
        assertEquals(93000, quote.eventTime)
    }
}
