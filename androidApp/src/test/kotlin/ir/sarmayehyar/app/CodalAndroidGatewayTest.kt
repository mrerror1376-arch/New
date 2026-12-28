package ir.sarmayehyar.app

import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

class CodalAndroidGatewayTest {
    @Test
    fun responseHeaderTimeoutUsesRemainingTotalBudgetAfterConnect() {
        var elapsedNanos = 0L
        lateinit var fake: DeadlineFakeConnection
        val gateway =
            CodalAndroidGateway(
                worker = QueuedExecutorService(),
                callbackDispatcher = { command -> command.run() },
                connectionFactory = { url ->
                    DeadlineFakeConnection(url, { elapsedNanos += 81_000_000_000L }).also { fake = it }
                },
                monotonicTimeNanos = { elapsedNanos },
            )

        val response =
            gateway.transport.get(
                "https://search.codal.ir/api/search/v2/q",
                mapOf("Accept" to "application/json"),
            )

        assertEquals(200, response.statusCode)
        assertTrue(fake.responseReadTimeoutValues.contains(9_000))
        gateway.close()
    }

    private class DeadlineFakeConnection(
        url: URL,
        private val onConnect: () -> Unit,
        private val payload: ByteArray = "{}".toByteArray(),
        private val responseStatusCode: Int = 200,
    ) : HttpURLConnection(url) {
        val responseReadTimeoutValues = mutableListOf<Int>()

        override fun connect() {
            onConnect()
        }

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getResponseCode(): Int {
            responseReadTimeoutValues += readTimeout
            return responseStatusCode
        }

        override fun getInputStream() = ByteArrayInputStream(payload)

        override fun getHeaderField(name: String): String? = if (name.equals("Content-Type", true)) "application/json" else null
    }

    @Test
    fun retriesForbiddenCodalResponseOnceWithBrowserProfile() {
        var requests = 0
        val gateway =
            CodalAndroidGateway(
                worker = QueuedExecutorService(),
                callbackDispatcher = { command -> command.run() },
                connectionFactory = { url ->
                    requests++
                    DeadlineFakeConnection(
                        url = url,
                        onConnect = {},
                        responseStatusCode = if (requests == 1) 403 else 200,
                    )
                },
            )

        val response =
            gateway.transport.get(
                "https://search.codal.ir/api/search/v2/q",
                mapOf("Accept" to "application/json"),
            )

        assertEquals(2, requests)
        assertEquals(200, response.statusCode)
        gateway.close()
    }

    @Test
    fun rejectsCodalBodyAtOneByteBeyondTheTwoMegabyteLimit() {
        val gateway =
            CodalAndroidGateway(
                worker = QueuedExecutorService(),
                callbackDispatcher = { command -> command.run() },
                connectionFactory = { url ->
                    DeadlineFakeConnection(url, {}, ByteArray(2_000_001) { 'x'.code.toByte() })
                },
            )

        try {
            gateway.transport.get(
                "https://search.codal.ir/api/search/v2/q",
                mapOf("Accept" to "application/json"),
            )
            fail("Expected the oversized Codal response to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: the transport must stop at 2 MB + 1 byte.
        }
        gateway.close()
    }

    @Test
    fun queuedRequestReceivesExactlyOneCancellationCallbackWhenGatewayCloses() {
        val worker = QueuedExecutorService()
        val results = mutableListOf<ProviderResult<ir.sarmayehyar.data.codal.CodalDisclosureSearchPage>>()
        val gateway =
            CodalAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.searchPage(CodalDisclosureSearchQuery("فولاد"), results::add)
        assertTrue(results.isEmpty())
        assertEquals(1, worker.queuedCount)

        gateway.close()

        assertEquals(1, results.size)
        assertTrue(results.single() is ProviderResult.Failure)
        val failure = results.single() as ProviderResult.Failure
        assertEquals(ProviderFailureKind.UNKNOWN, failure.error.kind)
        assertEquals("درخواست کدال لغو شد", failure.error.message)
        assertEquals(false, failure.error.retryable)

        worker.runDiscardedTasks()
        assertEquals("A late worker completion must not invoke the callback twice", 1, results.size)
    }

    @Test
    fun requestSubmittedAfterCloseReceivesCancellationCallback() {
        val worker = QueuedExecutorService()
        val results = mutableListOf<ProviderResult<ir.sarmayehyar.data.codal.CodalDisclosureSearchPage>>()
        val gateway =
            CodalAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.close()
        gateway.searchPage(CodalDisclosureSearchQuery("فولاد"), results::add)

        assertEquals(1, results.size)
        assertTrue(results.single() is ProviderResult.Failure)
        val failure = results.single() as ProviderResult.Failure
        assertEquals("درخواست کدال لغو شد", failure.error.message)
        assertEquals(0, worker.queuedCount)
    }

    @Test
    fun rejectedSubmissionReturnsOneExplicitSchedulingFailure() {
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor().apply { shutdown() }
        val results = mutableListOf<ProviderResult<ir.sarmayehyar.data.codal.CodalDisclosureSearchPage>>()
        val gateway =
            CodalAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.searchPage(CodalDisclosureSearchQuery("فولاد"), results::add)

        assertEquals(1, results.size)
        val failure = results.single() as ProviderResult.Failure
        assertEquals("درخواست کدال در صف اجرا قرار نگرفت", failure.error.message)
        assertEquals(false, failure.error.retryable)

        gateway.close()
        assertEquals("Rejected work must produce exactly one callback", 1, results.size)
    }

    private class QueuedExecutorService : AbstractExecutorService() {
        private val queued = ArrayDeque<Runnable>()
        private val discarded = mutableListOf<Runnable>()
        private var shutdown = false

        val queuedCount: Int
            get() = queued.size

        override fun execute(command: Runnable) {
            check(!shutdown) { "executor is shut down" }
            queued.addLast(command)
        }

        override fun shutdown() {
            shutdown = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            shutdown = true
            val pending = queued.toMutableList()
            queued.clear()
            discarded += pending
            return pending
        }

        override fun isShutdown(): Boolean = shutdown

        override fun isTerminated(): Boolean = shutdown && queued.isEmpty()

        override fun awaitTermination(
            timeout: Long,
            unit: TimeUnit,
        ): Boolean = isTerminated()

        fun runDiscardedTasks() {
            discarded.forEach { it.run() }
            discarded.clear()
        }
    }
}
