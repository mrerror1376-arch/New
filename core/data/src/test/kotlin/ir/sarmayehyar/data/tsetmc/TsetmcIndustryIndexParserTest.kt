package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TsetmcIndustryIndexParserTest {
    private val parser = TsetmcIndustryIndexParser()
    private val receivedAt = Instant.parse("2026-12-29T08:00:00Z")
    private val code = "12345678901234567"

    @Test
    fun parsesPublishedIndustryIndicesAndExcludesSelectedBenchmarks() {
        val payload =
            """{"indexB1":[
            {"insCode":"12345678901234567","lVal30":"27-فلزات اساسی","xDrNivJIdx004":12345.6,"indexChange":120.5,"xVarIdxJRfV":0.98},
            {"insCode":"22345678901234567","lVal30":"شاخص کل","xDrNivJIdx004":90000,"indexChange":-10,"xVarIdxJRfV":-0.01}
        ]}"""

        val result =
            parser.parseIndices(
                payload,
                receivedAt,
                excludedCodes = setOf("22345678901234567"),
                marketFlow = 2,
            )

        val success = assertIs<ProviderResult.Success<*>>(result)
        val rows = success.value as List<*>
        assertEquals(1, rows.size)
        val row = rows.single() as ir.sarmayehyar.data.provider.MarketIndustryIndex
        assertEquals("27-فلزات اساسی", row.name)
        assertEquals(2, row.marketFlow)
        assertEquals("12345.6", row.value.toPlainString())
        assertEquals("0.98", row.changePercent?.toPlainString())
    }

    @Test
    fun parsesAndSortsDailyIndexHistory() {
        val payload = """{"indexB2":[
            {"insCode":"12345678901234567","dEven":20261228,"xNivInuClMresIbs":120.0},
            {"insCode":"12345678901234567","dEven":20261227,"xNivInuClMresIbs":118.0}
        ]}"""

        val result = parser.parseHistory(payload, code, receivedAt)
        val success = assertIs<ProviderResult.Success<*>>(result)
        val rows = success.value as List<*>
        assertEquals(LocalDate.parse("2026-12-27"), (rows.first() as ir.sarmayehyar.data.provider.MarketIndustryIndexPoint).date)
        assertEquals(2, rows.size)
    }

    @Test
    fun rejectsHistoryForAnotherIndexIdentity() {
        val payload = """{"indexB2":[{"insCode":"22345678901234567","dEven":20261228,"xNivInuClMresIbs":120.0}]}"""
        val result = parser.parseHistory(payload, code, receivedAt)
        assertIs<ProviderResult.Failure>(result)
    }

    @Test
    fun reportsMalformedCatalogInsteadOfReturningFakeZeroRows() {
        val result = parser.parseIndices("""{"unexpected":[]}""", receivedAt)
        assertTrue(result is ProviderResult.Failure)
    }

    @Test
    fun parsesSelectedIndexIdentitiesWithoutDependingOnPriceFields() {
        val payload = """{"indexB1":[{"insCode":"12345678901234567"}]}"""
        val result = parser.parseIndexCodes(payload, receivedAt)
        val success = assertIs<ProviderResult.Success<*>>(result)
        assertEquals(setOf(code), success.value)
    }
}
