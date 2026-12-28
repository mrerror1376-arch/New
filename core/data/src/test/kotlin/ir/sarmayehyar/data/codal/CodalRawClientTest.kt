package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CodalRawClientTest {
    private val at = Instant.parse("2026-12-22T10:00:00Z")
    private val url = "https://search.codal.ir/api/search/v2/q?Symbol=%D9%81%D9%88%D9%84%D8%A7%D8%AF"

    @Test fun sendsJsonNegotiationAndBrowserUserAgent() {
        var headers: Map<String, String>? = null
        val client =
            CodalRawClient(
                CodalHttpTransport { _, supplied ->
                    headers = supplied
                    CodalHttpResponse(200, """{"Letters":[]}""", at, "application/json; charset=utf-8")
                },
                minRequestIntervalMillis = 0,
            )
        assertIs<ProviderResult.Success<String>>(client.get(url))
        assertEquals("application/json", headers?.get("Accept"))
        assertEquals(true, headers?.get("User-Agent")?.contains("Mozilla/5.0"))
    }

    @Test fun rejectsNonJsonEvenOnHttp200() {
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ -> CodalHttpResponse(200, "<xml/>", at, "application/xml") },
                minRequestIntervalMillis = 0,
            )
        val result = assertIs<ProviderResult.Failure>(client.get(url))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test fun rateLimitCooldownExpiresAndAllowsRequestsAgain() {
        var calls = 0
        var now = 1_000L
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ ->
                    calls++
                    if (calls == 1) {
                        CodalHttpResponse(429, "blocked", at, "text/plain")
                    } else {
                        CodalHttpResponse(200, """{"Letters":[]}""", at, "application/json")
                    }
                },
                minRequestIntervalMillis = 0,
                rateLimitCooldownMillis = 60_000,
                clockMillis = { now },
            )
        assertEquals(ProviderFailureKind.RATE_LIMITED, assertIs<ProviderResult.Failure>(client.get(url)).error.kind)
        assertEquals(ProviderFailureKind.RATE_LIMITED, assertIs<ProviderResult.Failure>(client.get(url)).error.kind)
        assertEquals(1, calls)
        now = 61_001L
        assertIs<ProviderResult.Success<String>>(client.get(url))
        assertEquals(2, calls)
    }

    @Test fun enforcesMinimumRequestInterval() {
        var now = 1_000L
        var slept = 0L
        var calls = 0
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ ->
                    calls++
                    CodalHttpResponse(200, """{"Letters":[]}""", at, "application/json")
                },
                minRequestIntervalMillis = 1_500,
                clockMillis = { now },
                sleeper = { delay ->
                    slept += delay
                    now += delay
                },
            )
        assertIs<ProviderResult.Success<String>>(client.get(url))
        assertIs<ProviderResult.Success<String>>(client.get(url))
        assertEquals(1_500L, slept)
        assertEquals(2, calls)
    }

    @Test fun rejectsOversizedResponse() {
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ ->
                    CodalHttpResponse(200, "x".repeat(6), at, "application/json")
                },
                minRequestIntervalMillis = 0,
                maxResponseBytes = 5,
            )
        val result = assertIs<ProviderResult.Failure>(client.get(url))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test fun allowsOnlyKnownCodalReferenceEndpoints() {
        var calls = 0
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ ->
                    calls++
                    CodalHttpResponse(200, "[]", at, "application/json")
                },
                minRequestIntervalMillis = 0,
            )
        val accepted =
            listOf(
                "https://search.codal.ir/api/search/v1/companies",
                "https://search.codal.ir/api/search/v1/categories",
                "https://search.codal.ir/api/search/v1/IndustryGroup",
                "https://search.codal.ir/api/search/v1/auditors",
                "https://search.codal.ir/api/search/v1/financialYears?Symbol=%D9%81%D9%88%D9%84%D8%A7%D8%AF",
            )
        accepted.forEach { assertIs<ProviderResult.Success<String>>(client.get(it)) }
        val rejected =
            assertIs<ProviderResult.Failure>(
                client.get("https://search.codal.ir/api/search/v1/unlisted"),
            )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, rejected.error.kind)
        assertEquals(5, calls)
    }

    @Test fun rejectsForeignHostsBeforeCallingTransport() {
        var calls = 0
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ ->
                    calls++
                    CodalHttpResponse(200, """{"Letters":[]}""", at, "application/json")
                },
                minRequestIntervalMillis = 0,
            )
        val result =
            assertIs<ProviderResult.Failure>(
                client.get(url.replace("search.codal.ir", "evil.example")),
            )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(0, calls)
    }

    @Test fun invalidRequestFailureUsesInjectedClock() {
        val expected = Instant.parse("2026-12-28T08:30:00Z")
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ -> error("Transport must not be called") },
                minRequestIntervalMillis = 0,
                clockInstant = { expected },
            )

        val result =
            assertIs<ProviderResult.Failure>(
                client.get("https://example.com/not-codal"),
            )

        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(expected, result.error.occurredAt)
    }

    @Test fun networkFailureUsesInjectedClock() {
        val expected = Instant.parse("2026-12-28T08:31:00Z")
        val client =
            CodalRawClient(
                CodalHttpTransport { _, _ -> throw java.io.IOException("fixture failure") },
                minRequestIntervalMillis = 0,
                clockInstant = { expected },
            )

        val result = assertIs<ProviderResult.Failure>(client.get(url))

        assertEquals(ProviderFailureKind.NETWORK, result.error.kind)
        assertEquals(expected, result.error.occurredAt)
    }
}
