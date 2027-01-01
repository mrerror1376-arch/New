package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import ir.sarmayehyar.data.codal.CodalDisclosureSearchAdapter
import ir.sarmayehyar.data.codal.CodalDisclosureSearchPage
import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.codal.CodalDocumentClient
import ir.sarmayehyar.data.codal.CodalHttpResponse
import ir.sarmayehyar.data.codal.CodalHttpTransport
import ir.sarmayehyar.data.codal.CodalJalaliDate
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialsClient
import ir.sarmayehyar.data.codal.CodalRawClient
import ir.sarmayehyar.data.codal.CodalReferenceDataClient
import ir.sarmayehyar.data.codal.CodalReferenceEntry
import ir.sarmayehyar.data.codal.CodalStatementSheet
import ir.sarmayehyar.data.codal.CodalStatementSheetClient
import ir.sarmayehyar.data.codal.CodalStatementSheetLoader
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Native Android Codal search gateway. Network work never runs on the UI thread. */
class CodalAndroidGateway(
    private val worker: ExecutorService = ProviderGatewayExecutors.codal(),
    private val callbackDispatcher: (Runnable) -> Unit = { command ->
        Handler(Looper.getMainLooper()).post(command)
    },
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
    private val monotonicTimeNanos: () -> Long = System::nanoTime,
) : AutoCloseable, CodalSearchGateway {
    internal val transport =
        CodalHttpTransport { address, headers ->
            val deadlineNanos = monotonicTimeNanos() + 90_000_000_000L
            var browserProfile = false
            while (true) {
                var current = URI(address)
                var redirects = 0
                try {
                    while (true) {
                        val host = current.host?.lowercase() ?: throw IllegalArgumentException("Invalid Codal host")
                        require(
                            current.scheme.equals("https", true) && current.userInfo == null &&
                                current.fragment == null && (current.port == -1 || current.port == 443) &&
                                (
                                    host == "search.codal.ir" ||
                                        host == "www.codal.ir" ||
                                        host == "codal.ir" ||
                                        host == "excel.codal.ir"
                                ),
                        ) {
                            "Blocked Codal redirect destination"
                        }
                        val connection =
                            connectionFactory(current.toURL()).apply {
                                requestMethod = "GET"
                                useCaches = false
                                instanceFollowRedirects = false
                                connectTimeout = minOf(30000, remainingTimeoutMillis(deadlineNanos))
                                readTimeout = minOf(45000, remainingTimeoutMillis(deadlineNanos))
                                setRequestProperty("Accept", headers["Accept"] ?: "application/json")
                                setRequestProperty(
                                    "User-Agent",
                                    if (browserProfile) {
                                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
                                    } else {
                                        headers["User-Agent"] ?: "Mozilla/5.0 (compatible; Sarmayehyar/1.0)"
                                    },
                                )
                                setRequestProperty("Accept-Encoding", "identity")
                                if (browserProfile) {
                                    setRequestProperty("Cache-Control", "no-cache")
                                    setRequestProperty("Referer", "https://codal.ir/")
                                }
                            }
                        try {
                            // Recompute the shared deadline after connect; otherwise the
                            // connect and response-header waits can each consume a full timeout.
                            connection.connect()
                            connection.readTimeout = minOf(45000, remainingTimeoutMillis(deadlineNanos))
                            val status = connection.responseCode
                            if (status in 300..399) {
                                val location =
                                    connection.getHeaderField("Location")
                                        ?: throw IllegalArgumentException("Codal redirect has no Location header")
                                if (redirects >= 3) throw IllegalArgumentException("Too many Codal redirects")
                                current = current.resolve(location)
                                redirects++
                            } else if (status == 403 && !browserProfile) {
                                // Codal sometimes rejects the lightweight client profile while
                                // serving the same public endpoint to a normal browser session.
                                // Retry once with the existing browser headers, under the same deadline.
                                browserProfile = true
                            } else {
                                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                                val body =
                                    stream?.use { input ->
                                        val output = ByteArrayOutputStream()
                                        val buffer = ByteArray(8192)
                                        var total = 0
                                        while (total <= 2_000_000) {
                                            connection.readTimeout = minOf(45000, remainingTimeoutMillis(deadlineNanos))
                                            val allowedRead = minOf(buffer.size, 2_000_001 - total)
                                            val count = input.read(buffer, 0, allowedRead)
                                            if (count < 0) break
                                            total += count
                                            if (total > 2_000_000) throw IllegalArgumentException("Codal response exceeds 2 MB")
                                            output.write(buffer, 0, count)
                                        }
                                        output.toString(Charsets.UTF_8.name())
                                    } ?: ""
                                return@CodalHttpTransport CodalHttpResponse(status, body, Instant.now(), connection.contentType)
                            }
                        } finally {
                            connection.disconnect()
                        }
                    }
                } catch (error: java.io.IOException) {
                    if (browserProfile) throw error
                    // Retry once with the same browser-style profile used by the
                    // Accuracy Native bridge when the transport itself fails.
                    browserProfile = true
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw java.io.IOException("Codal request did not complete")
        }

    private fun remainingTimeoutMillis(deadlineNanos: Long): Int {
        val remainingNanos = deadlineNanos - monotonicTimeNanos()
        if (remainingNanos <= 0L) throw java.net.SocketTimeoutException("Codal request exceeded its time budget")
        return ((remainingNanos + 999_999L) / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private val client = CodalRawClient(transport, minRequestIntervalMillis = 4000)
    private val search = CodalDisclosureSearchAdapter(client)
    private val referenceData = CodalReferenceDataClient(client)
    private val documents = CodalDocumentClient(transport)
    private val statementSheets = CodalStatementSheetClient(documents)
    private val quarterlyFinancials =
        CodalQuarterlyFinancialsClient(
            search = search,
            sheets = CodalStatementSheetLoader { url, sheetId -> statementSheets.loadSheet(url, sheetId) },
            maxSearchPages = 100,
            parallelSheets = 3,
        )

    private data class CachedQuarterlyHistory(
        val value: CodalQuarterlyFinancialHistory,
        val expiresAt: Instant,
    )

    private val quarterlyLock = Any()
    private val quarterlyCache = ConcurrentHashMap<String, CachedQuarterlyHistory>()
    private data class CachedQuarterlyFailure(val error: ProviderFailure, val expiresAt: Instant)
    private val quarterlyFailures = ConcurrentHashMap<String, CachedQuarterlyFailure>()
    private val quarterlyInFlight =
        mutableMapOf<String, MutableList<(ProviderResult<CodalQuarterlyFinancialHistory>) -> Unit>>()
    private val closed = AtomicBoolean(false)
    private val requestSequence = AtomicLong(0L)
    private val pendingCancellations = ConcurrentHashMap<Long, () -> Unit>()

    override fun searchPage(
        query: CodalDisclosureSearchQuery,
        callback: (ProviderResult<CodalDisclosureSearchPage>) -> Unit,
    ) {
        if (query.symbol.isBlank()) {
            callbackDispatcher(Runnable { callback(failure("نماد معتبر نیست")) })
            return
        }
        submit(callback, maxAttempts = 3) {
            search.searchPage(query.copy(symbol = query.symbol.trim()))
        }
    }

    fun loadReportPage(
        url: String,
        callback: (ProviderResult<String>) -> Unit,
    ) = submit(callback) { documents.get(url) }

    fun loadStatementSheet(
        url: String,
        sheetId: Int,
        callback: (ProviderResult<CodalStatementSheet>) -> Unit,
    ) = submit(callback) { statementSheets.loadSheet(url, sheetId) }

    /**
     * Shares one in-flight eight-quarter request per symbol and caches only complete
     * histories. Partial/error results remain visible to callers but are never
     * cached as if they were a complete fundamental snapshot.
     */
    fun loadQuarterlyFinancials(
        symbol: String,
        callback: (ProviderResult<CodalQuarterlyFinancialHistory>) -> Unit,
    ) {
        val normalized = symbol.trim()
        if (normalized.isEmpty()) {
            callbackDispatcher(Runnable { callback(failure("نماد معتبر نیست")) })
            return
        }
        val key = normalized.uppercase(java.util.Locale.ROOT)
        var cached: CachedQuarterlyHistory? = null
        var cachedFailure: CachedQuarterlyFailure? = null
        var shouldStart = false
        synchronized(quarterlyLock) {
            val now = Instant.now()
            val existing = quarterlyCache[key]
            val failed = quarterlyFailures[key]
            when {
                existing != null && now.isBefore(existing.expiresAt) -> cached = existing
                failed != null && now.isBefore(failed.expiresAt) -> cachedFailure = failed
                else -> {
                    quarterlyCache.remove(key)
                    quarterlyFailures.remove(key)
                    val callbacks = quarterlyInFlight[key]
                    if (callbacks != null) {
                        callbacks += callback
                    } else {
                        quarterlyInFlight[key] = mutableListOf(callback)
                        shouldStart = true
                    }
                }
            }
        }
        cached?.let { entry ->
            callbackDispatcher(Runnable { callback(ProviderResult.Success(entry.value, entry.value.receivedAt)) })
            return
        }
        cachedFailure?.let { entry ->
            callbackDispatcher(Runnable { callback(ProviderResult.Failure(entry.error)) })
            return
        }
        if (!shouldStart) return
        submit({ result ->
            val callbacks = synchronized(quarterlyLock) {
                when (result) {
                    is ProviderResult.Success -> {
                        if (result.value.isComplete) {
                            quarterlyFailures.remove(key)
                            quarterlyCache[key] = CachedQuarterlyHistory(
                                result.value,
                                Instant.now().plusSeconds(QUARTERLY_CACHE_TTL_SECONDS),
                            )
                        } else {
                            quarterlyFailures[key] = CachedQuarterlyFailure(
                                ProviderFailure(
                                    ProviderFailureKind.INVALID_PAYLOAD,
                                    "Codal history is incomplete; retry is deferred",
                                    result.receivedAt,
                                    retryable = false,
                                ),
                                Instant.now().plusSeconds(TRANSIENT_FAILURE_CACHE_TTL_SECONDS),
                            )
                        }
                    }
                    is ProviderResult.Failure -> {
                        val ttlSeconds =
                            if (result.error.kind == ProviderFailureKind.RATE_LIMITED) {
                                RATE_LIMIT_FAILURE_CACHE_TTL_SECONDS
                            } else {
                                TRANSIENT_FAILURE_CACHE_TTL_SECONDS
                            }
                        quarterlyFailures[key] = CachedQuarterlyFailure(
                            result.error,
                            Instant.now().plusSeconds(ttlSeconds),
                        )
                    }
                }
                quarterlyInFlight.remove(key).orEmpty().toList()
            }
            callbacks.forEach { it(result) }
        }) { quarterlyFinancials.loadEightQuarters(normalized) }
    }

    fun loadCompanies(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) = submit(callback) { referenceData.companies() }

    fun loadCategories(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) = submit(callback) { referenceData.categories() }

    fun loadIndustryGroups(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) =
        submit(callback) { referenceData.industryGroups() }

    fun loadAuditors(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) = submit(callback) { referenceData.auditors() }

    fun loadFinancialYears(
        symbol: String,
        callback: (ProviderResult<List<CodalJalaliDate>>) -> Unit,
    ) = submit(callback) { referenceData.financialYears(symbol) }

    /**
     * All Codal operations share one bounded executor path. Only explicitly
     * retryable failures are retried; multi-document financial-history loads
     * are not replayed wholesale. Rejected submissions are reported to callers.
     */
    private fun <T> submit(
        callback: (ProviderResult<T>) -> Unit,
        maxAttempts: Int = 1,
        request: () -> ProviderResult<T>,
    ) {
        require(maxAttempts in 1..3)
        val requestId = requestSequence.incrementAndGet()
        val completed = AtomicBoolean(false)
        val complete: (ProviderResult<T>) -> Unit = { result ->
            if (completed.compareAndSet(false, true)) {
                pendingCancellations.remove(requestId)
                callbackDispatcher(Runnable { callback(result) })
            }
        }
        val cancel = {
            complete(failure("درخواست کدال لغو شد"))
        }
        pendingCancellations[requestId] = cancel

        if (closed.get()) {
            cancel()
            return
        }

        try {
            worker.execute {
                if (closed.get()) {
                    cancel()
                } else {
                    val result = executeWithRetry(maxAttempts, request)
                    complete(result ?: failure("درخواست کدال لغو شد"))
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (closed.get()) {
                cancel()
            } else {
                complete(failure("درخواست کدال در صف اجرا قرار نگرفت"))
            }
        }
    }

    private fun <T> executeWithRetry(
        maxAttempts: Int,
        request: () -> ProviderResult<T>,
    ): ProviderResult<T>? {
        for (attempt in 0 until maxAttempts) {
            if (closed.get()) return null
            if (Thread.currentThread().isInterrupted) return failure("درخواست کدال لغو شد")
            val result =
                try {
                    request()
                } catch (_: Exception) {
                    failure("دریافت اطلاعات کدال ناموفق بود")
                }
            val providerFailure = result as? ProviderResult.Failure ?: return result
            if (!providerFailure.error.retryable || attempt == maxAttempts - 1) return result
            try {
                Thread.sleep(if (attempt == 0) 2_000L else 5_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return failure("درخواست کدال متوقف شد")
            }
        }
        return failure("دریافت اطلاعات کدال ناموفق بود")
    }

    private fun <T> failure(message: String): ProviderResult<T> =
        ProviderResult.Failure(
            ProviderFailure(ProviderFailureKind.UNKNOWN, message, Instant.now(), retryable = false),
        )

    private companion object {
        const val QUARTERLY_CACHE_TTL_SECONDS = 21_600L
        const val TRANSIENT_FAILURE_CACHE_TTL_SECONDS = 120L
        const val RATE_LIMIT_FAILURE_CACHE_TTL_SECONDS = 600L
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            worker.shutdownNow()
            pendingCancellations.values.toList().forEach { cancel -> cancel() }
        }
    }
}
