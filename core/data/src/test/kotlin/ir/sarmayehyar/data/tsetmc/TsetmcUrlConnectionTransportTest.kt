package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TsetmcUrlConnectionTransportTest {
    private val receivedAt = Instant.parse("2026-12-22T11:00:00Z")

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val payload: ByteArray,
        private val onInputStream: () -> Unit = {},
        private val responseFailure: java.io.IOException? = null,
        private val redirectLocation: String? = null,
        private val onConnect: () -> Unit = {},
    ) : HttpURLConnection(url) {
        val headers = mutableMapOf<String, String>()
        val readTimeoutValues = mutableListOf<Int>()
        val responseReadTimeoutValues = mutableListOf<Int>()
        var disconnected = false

        override fun connect() {
            onConnect()
        }

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy() = false

        override fun getResponseCode(): Int {
            responseReadTimeoutValues += readTimeout
            responseFailure?.let { throw it }
            return status
        }

        override fun getInputStream(): InputStream {
            onInputStream()
            return ByteArrayInputStream(payload)
        }

        override fun getErrorStream() = if (status >= 400) ByteArrayInputStream(payload) else null

        override fun setReadTimeout(timeout: Int) {
            super.setReadTimeout(timeout)
            readTimeoutValues += timeout
        }

        override fun getHeaderField(name: String): String? =
            when {
                name.equals("Content-Type", true) -> "application/json; charset=utf-8"
                name.equals("Location", true) -> redirectLocation
                else -> null
            }
    }

    @Test
    fun `sends Accuracy compatible headers disables redirects and captures response metadata`() {
        lateinit var fake: FakeConnection
        val transport =
            TsetmcUrlConnectionTransport(
                clock = { receivedAt },
                connectionFactory = { url -> FakeConnection(url, 200, """{"ok":true}""".toByteArray()).also { fake = it } },
            )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentSearch/test")
        assertEquals(200, result.statusCode)
        assertEquals("""{"ok":true}""", result.body)
        assertEquals(receivedAt, result.receivedAt)
        assertEquals("application/json; charset=utf-8", result.contentType)
        assertEquals("application/json, text/plain, text/html, */*", fake.getRequestProperty("Accept"))
        assertEquals("fa,en;q=0.8", fake.getRequestProperty("Accept-Language"))
        assertEquals("identity", fake.getRequestProperty("Accept-Encoding"))
        assertEquals("https://www.tsetmc.com/", fake.getRequestProperty("Referer"))
        assertEquals("https://www.tsetmc.com", fake.getRequestProperty("Origin"))
        assertNotNull(fake.getRequestProperty("User-Agent"))
        assertEquals(false, fake.instanceFollowRedirects)
        assertEquals(true, fake.disconnected)
    }

    @Test
    fun `does not follow redirects and preserves HTTP error status`() {
        lateinit var fake: FakeConnection
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url -> FakeConnection(url, 403, "blocked".toByteArray()).also { fake = it } },
            )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        assertEquals(403, result.statusCode)
        assertEquals("blocked", result.body)
        assertEquals(false, fake.instanceFollowRedirects)
    }

    @Test
    fun `uses Accuracy style headers on the initial request and retry`() {
        val connections = mutableListOf<FakeConnection>()
        var attempts = 0
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url ->
                    attempts++
                    FakeConnection(
                        url = url,
                        status = 200,
                        payload = """{"ok":true}""".toByteArray(),
                        responseFailure = if (attempts == 1) java.io.IOException("offline") else null,
                    ).also { connections += it }
                },
            )

        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertEquals(200, result.statusCode)
        assertEquals(2, attempts)
        assertEquals("https://www.tsetmc.com/", connections[0].getRequestProperty("Referer"))
        assertEquals("https://www.tsetmc.com", connections[0].getRequestProperty("Origin"))
        assertEquals("https://www.tsetmc.com/", connections[1].getRequestProperty("Referer"))
        assertEquals("https://www.tsetmc.com", connections[1].getRequestProperty("Origin"))
        assertTrue(connections.all { it.disconnected })
    }

    @Test
    fun `does not activate fallback for an HTTP error response`() {
        var attempts = 0
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url ->
                    attempts++
                    FakeConnection(url, 403, "blocked".toByteArray())
                },
            )

        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertEquals(403, result.statusCode)
        assertEquals(1, attempts)
    }

    @Test
    fun `follows only an allowed CDN redirect in the fallback profile`() {
        val connections = mutableListOf<FakeConnection>()
        var attempts = 0
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url ->
                    attempts++
                    val fake =
                        when (attempts) {
                            1 -> FakeConnection(url, 200, byteArrayOf(), responseFailure = java.io.IOException("offline"))
                            2 ->
                                FakeConnection(
                                    url,
                                    302,
                                    byteArrayOf(),
                                    redirectLocation = "/api/Instrument/GetInstrumentInfo/123",
                                )
                            else -> FakeConnection(url, 200, """{"ok":true}""".toByteArray())
                        }
                    connections += fake
                    fake
                },
            )

        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertEquals(200, result.statusCode)
        assertEquals("""{"ok":true}""", result.body)
        assertEquals(3, attempts)
        assertEquals("https://www.tsetmc.com/", connections[1].getRequestProperty("Referer"))
        assertTrue(connections.all { it.disconnected })
    }

    @Test
    fun `blocks fallback redirects containing dot path segments`() {
        var attempts = 0
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url ->
                    attempts++
                    FakeConnection(
                        url = url,
                        status = if (attempts == 1) 200 else 302,
                        payload = byteArrayOf(),
                        responseFailure = if (attempts == 1) java.io.IOException("offline") else null,
                        redirectLocation = "/api/../Loader.aspx",
                    )
                },
            )

        assertFailsWith<java.io.IOException> {
            transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        }
        assertEquals(2, attempts)
    }

    @Test
    fun `blocks a fallback redirect to a different host`() {
        val connections = mutableListOf<FakeConnection>()
        var attempts = 0
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = { url ->
                    attempts++
                    FakeConnection(
                        url = url,
                        status = if (attempts == 1) 200 else 302,
                        payload = byteArrayOf(),
                        responseFailure = if (attempts == 1) java.io.IOException("offline") else null,
                        redirectLocation = "https://example.com/api/steal",
                    ).also { connections += it }
                },
            )

        assertFailsWith<java.io.IOException> {
            transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        }
        assertEquals(2, attempts)
        assertTrue(connections.all { it.disconnected })
    }

    @Test
    fun `reads no more than configured limit plus one byte`() {
        val transport =
            TsetmcUrlConnectionTransport(
                maxResponseBytes = 4,
                connectionFactory = { url -> FakeConnection(url, 200, "0123456789".toByteArray()) },
            )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        assertEquals(5, result.body.toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun `reduces read timeout to the remaining total request budget`() {
        var elapsedNanos = 0L
        lateinit var fake: FakeConnection
        val transport =
            TsetmcUrlConnectionTransport(
                requestTimeoutMillis = 20_000,
                monotonicTimeNanos = { elapsedNanos },
                connectionFactory = { url ->
                    FakeConnection(
                        url = url,
                        status = 200,
                        payload = """{"ok":true}""".toByteArray(),
                        onInputStream = {
                            // Simulate eleven seconds spent receiving response headers.
                            elapsedNanos += 11_000_000_000L
                        },
                    ).also { fake = it }
                },
            )

        transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertTrue(fake.readTimeoutValues.any { it == 9_000 })
    }

    @Test
    fun `recomputes response header timeout after connection consumes request budget`() {
        var elapsedNanos = 0L
        lateinit var fake: FakeConnection
        val transport =
            TsetmcUrlConnectionTransport(
                connectTimeoutMillis = 15_000,
                readTimeoutMillis = 15_000,
                requestTimeoutMillis = 20_000,
                monotonicTimeNanos = { elapsedNanos },
                connectionFactory = { url ->
                    FakeConnection(
                        url = url,
                        status = 200,
                        payload = """{"ok":true}""".toByteArray(),
                        onConnect = { elapsedNanos += 11_000_000_000L },
                    ).also { fake = it }
                },
            )

        transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertTrue(fake.responseReadTimeoutValues.any { it == 9_000 })
    }

    @Test
    fun `raw client rejects response exceeding the transport byte cap`() {
        val transport =
            TsetmcUrlConnectionTransport(
                maxResponseBytes = 4,
                clock = { receivedAt },
                connectionFactory = { url ->
                    FakeConnection(url, 200, """{"ok":true}""".toByteArray())
                },
            )
        val client = TsetmcRawClient(transport, maxResponseBytes = 4)
        val result = client.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, failure.error.kind)
        assertEquals(false, failure.error.retryable)
    }

    @Test
    fun `requires positive timeouts and response limit`() {
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(connectTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(readTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(requestTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(maxResponseBytes = 0) }
    }

    @Test
    fun `rejects non HTTPS URL before opening connection`() {
        var opened = false
        val transport =
            TsetmcUrlConnectionTransport(
                connectionFactory = {
                    opened = true
                    FakeConnection(it, 200, byteArrayOf())
                },
            )
        assertFailsWith<IllegalArgumentException> {
            transport.get("http://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        }
        assertEquals(false, opened)
    }
}
