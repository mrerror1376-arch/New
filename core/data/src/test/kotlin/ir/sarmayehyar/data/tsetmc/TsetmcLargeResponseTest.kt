package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TsetmcLargeResponseTest {
    @Test
    fun `accepts a response larger than the previous two megabyte cap`() {
        val payload = "x".repeat(2_000_001)
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport {
                    TsetmcHttpResponse(
                        statusCode = 200,
                        body = payload,
                        receivedAt = Instant.EPOCH,
                        contentType = "application/json",
                    )
                },
            )

        val result = client.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertTrue(result is ProviderResult.Success<*>)
        val success = result as ProviderResult.Success<String>
        assertEquals(payload, success.value)
    }
}
