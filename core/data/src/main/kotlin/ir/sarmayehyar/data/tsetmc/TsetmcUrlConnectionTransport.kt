package ir.sarmayehyar.data.tsetmc

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.time.Instant

/**
 * Bounded native HTTP transport for the TSETMC CDN.
 *
 * Uses the same browser-compatible request headers as the working Accuracy
 * Android bridge on every attempt. After an I/O failure, a retry may follow
 * redirects manually, and only on the exact TSETMC CDN host.
 */
class TsetmcUrlConnectionTransport(
    private val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
    private val requestTimeoutMillis: Int = DEFAULT_REQUEST_TIMEOUT_MILLIS,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val clock: () -> Instant = Instant::now,
    private val monotonicTimeNanos: () -> Long = System::nanoTime,
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
) : TsetmcHttpTransport {
    init {
        require(connectTimeoutMillis > 0) { "Connect timeout must be positive" }
        require(readTimeoutMillis > 0) { "Read timeout must be positive" }
        require(requestTimeoutMillis > 0) { "Request timeout must be positive" }
        require(maxResponseBytes > 0) { "Maximum response size must be positive" }
        require(userAgent.isNotBlank()) { "User-Agent must not be blank" }
    }

    override fun get(url: String): TsetmcHttpResponse {
        val parsed = URI(url)
        require(isAllowedRedirectTarget(parsed)) { "TSETMC transport requires an allowed HTTPS CDN URL" }
        val deadlineNanos = monotonicTimeNanos() + requestTimeoutMillis.toLong() * NANOS_PER_MILLI
        var response = fetch(parsed.toURL(), deadlineNanos)
        var retries = 0
        // Like Accuracy: the CDN's gateway errors are usually transient.
        while (response.statusCode in 502..504 && retries < MAX_GATEWAY_RETRIES) {
            retries++
            try {
                Thread.sleep(GATEWAY_RETRY_DELAY_MILLIS * retries)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            response = fetch(parsed.toURL(), deadlineNanos)
        }
        return response
    }

    private fun fetch(
        url: URL,
        deadlineNanos: Long,
    ): TsetmcHttpResponse =
        try {
            execute(url, deadlineNanos, browserProfile = false)
        } catch (error: IOException) {
            // A second profile is useful only for connection-level failures.
            // Never retry an HTTP response or a validation/parsing failure.
            execute(url, deadlineNanos, browserProfile = true)
        }

    private fun execute(
        initialUrl: URL,
        deadlineNanos: Long,
        browserProfile: Boolean,
    ): TsetmcHttpResponse {
        var current = initialUrl
        var redirects = 0
        while (true) {
            val connection = connectionFactory(current)
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = minOf(connectTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
                connection.readTimeout = minOf(readTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", userAgent)
                // Match the working Accuracy Android bridge. Sending only
                // Accept: application/json can trigger a different CDN response.
                connection.setRequestProperty(
                    "Accept",
                    "application/json, text/plain, text/html, */*",
                )
                connection.setRequestProperty("Accept-Language", "fa,en;q=0.8")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.setRequestProperty("Referer", "https://www.tsetmc.com/")
                connection.setRequestProperty("Origin", "https://www.tsetmc.com")

                // Connect first, then recompute the remaining total budget before
                // waiting for response headers. Otherwise connect + header waits
                // can each consume their own timeout and exceed the request deadline.
                connection.connect()
                connection.readTimeout = minOf(readTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
                val status = connection.responseCode
                if (browserProfile && status in 300..399) {
                    val location =
                        connection.getHeaderField("Location")
                            ?: throw IOException("TSETMC redirect has no Location header")
                    if (redirects >= MAX_REDIRECTS) throw IOException("Too many TSETMC redirects")
                    val next = URI(current.toString()).resolve(location)
                    if (!isAllowedRedirectTarget(next)) {
                        throw IOException("Blocked TSETMC redirect destination")
                    }
                    current = next.toURL()
                    redirects++
                    continue
                }

                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body =
                    stream?.use { readAtMostLimitPlusOne(it, connection, deadlineNanos) }
                        ?: ByteArray(0)
                return TsetmcHttpResponse(
                    statusCode = status,
                    body = body.toString(Charsets.UTF_8),
                    receivedAt = clock(),
                    contentType = connection.getHeaderField("Content-Type"),
                )
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun isAllowedRedirectTarget(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.equals("cdn.tsetmc.com", ignoreCase = true) == true &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null && uri.fragment == null &&
            uri.rawPath.matches(Regex("/api/(?:[A-Za-z0-9/_-]|%[0-9A-Fa-f]{2})+")) &&
            uri.rawPath.length > "/api/".length &&
            !Regex("%(?:2e|2f|5c|25)", RegexOption.IGNORE_CASE).containsMatchIn(uri.rawPath) &&
            uri.path.split('/').none { it == "." || it == ".." } &&
            !uri.path.contains("\\")

    private fun readAtMostLimitPlusOne(
        input: InputStream,
        connection: HttpURLConnection,
        deadlineNanos: Long,
    ): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxResponseBytes.toLong() + 1L, 8192L).toInt())
        val buffer = ByteArray(8192)
        var remaining = maxResponseBytes.toLong() + 1L
        while (remaining > 0) {
            connection.readTimeout = minOf(readTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray()
    }

    private fun remainingTimeoutMillis(deadlineNanos: Long): Int {
        val remainingNanos = deadlineNanos - monotonicTimeNanos()
        if (remainingNanos <= 0L) {
            throw SocketTimeoutException("TSETMC request exceeded its total time budget")
        }
        val remainingMillis = (remainingNanos + NANOS_PER_MILLI - 1L) / NANOS_PER_MILLI
        return remainingMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 8_000
        const val DEFAULT_READ_TIMEOUT_MILLIS = 12_000
        const val DEFAULT_REQUEST_TIMEOUT_MILLIS = 20_000
        const val DEFAULT_MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        const val MAX_GATEWAY_RETRIES = 2
        const val GATEWAY_RETRY_DELAY_MILLIS = 700L
        const val MAX_REDIRECTS = 3
        const val NANOS_PER_MILLI = 1_000_000L
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
