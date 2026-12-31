package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.tsetmc.TsetmcHttpResponse
import ir.sarmayehyar.data.tsetmc.TsetmcHttpTransport
import ir.sarmayehyar.data.tsetmc.TsetmcRawClient
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterFlowSource
import ir.sarmayehyar.domain.HunterFlowValueBasis
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TsetmcAndroidGatewayTest {
    @Test
    fun multiDayIntradayBatchIsNotRetriedAfterRetryableProviderFailure() {
        var calls = 0
        val worker = Executors.newSingleThreadExecutor()
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport {
                    calls++
                    TsetmcHttpResponse(503, "upstream unavailable", Instant.now(), "application/json")
                },
            )
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                client = client,
                callbackDispatcher = { command -> command.run() },
            )
        val completed = CountDownLatch(1)
        var result: ProviderResult<Map<CandleInterval, List<MarketCandle>>>? = null

        gateway.fetchIntradayIntervals(
            InstrumentId("46348559193224090"),
            Instant.parse("2026-12-23T05:30:00Z"),
            Instant.parse("2026-12-23T05:45:00Z"),
            setOf(CandleInterval.FIVE_MINUTES),
        ) {
            result = it
            completed.countDown()
        }

        try {
            assertTrue("Intraday request should complete", completed.await(5, TimeUnit.SECONDS))
            assertEquals(1, calls)
            assertTrue(result is ProviderResult.Failure)
        } finally {
            gateway.close()
        }
    }

    @Test
    fun datedBestLimitsHistoryIsAvailableThroughTheAndroidGateway() {
        val worker = Executors.newSingleThreadExecutor()
        val date = LocalDate.parse("2026-12-22")
        val rows =
            (1..5).joinToString(",") { level ->
                val bid = 3160 - level * 10
                val ask = 3150 + level * 10
                """
                {
                  "hEven": 93000,
                  "number": $level,
                  "zOrdMeDem": 2,
                  "zOrdMeOf": 3,
                  "pMeDem": $bid,
                  "pMeOf": $ask,
                  "qTitMeDem": ${level * 1000},
                  "qTitMeOf": ${level * 900}
                }
                """.trimIndent()
            }
        val body = """{"bestLimitsHistory":[$rows]}"""
        val receivedAt = Instant.parse("2026-12-22T12:00:00Z")
        var requestedUrl: String? = null
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                client =
                    TsetmcRawClient(
                        TsetmcHttpTransport { url ->
                            requestedUrl = url
                            TsetmcHttpResponse(200, body, receivedAt, "application/json")
                        },
                    ),
                callbackDispatcher = { command -> command.run() },
            )
        val completed = CountDownLatch(1)
        var result: ProviderResult<ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsHistoryFeed>? = null

        gateway.fetchBestLimitsHistory(InstrumentId("46348559193224090"), date) {
            result = it
            completed.countDown()
        }

        try {
            assertTrue("Best-limits history request should complete", completed.await(5, TimeUnit.SECONDS))
            assertEquals(
                "https://cdn.tsetmc.com/api/BestLimits/46348559193224090/20261222",
                requestedUrl,
            )
            assertTrue(result is ProviderResult.Success)
            assertEquals(1, (result as ProviderResult.Success).value.observations.size)
        } finally {
            gateway.close()
        }
    }

    @Test
    fun hunterFlowUsesLatestDatedClientTypeHistoryAndProviderReportedValues() {
        val worker = Executors.newSingleThreadExecutor()
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport {
                    TsetmcHttpResponse(
                        200,
                        """
                        {
                          "clientType": [
                            {
                              "insCode": "46348559193224090",
                              "recDate": 20261222,
                              "buy_I_Volume": 900,
                              "buy_N_Volume": 300,
                              "sell_I_Volume": 700,
                              "sell_N_Volume": 200,
                              "buy_I_Value": 90000,
                              "buy_N_Value": 30000,
                              "sell_I_Value": 70000,
                              "sell_N_Value": 20000,
                              "buy_I_Count": 9,
                              "buy_N_Count": 3,
                              "sell_I_Count": 7,
                              "sell_N_Count": 2
                            },
                            {
                              "insCode": "46348559193224090",
                              "recDate": 20261223,
                              "buy_I_Volume": 1200,
                              "buy_N_Volume": 300,
                              "sell_I_Volume": 800,
                              "sell_N_Volume": 200,
                              "buy_I_Value": 135000,
                              "buy_N_Value": 30000,
                              "sell_I_Value": 85000,
                              "sell_N_Value": 20000,
                              "buy_I_Count": 12,
                              "buy_N_Count": 3,
                              "sell_I_Count": 8,
                              "sell_N_Count": 2
                            }
                          ]
                        }
                        """.trimIndent(),
                        Instant.parse("2026-12-23T09:00:00Z"),
                        "application/json",
                    )
                },
            )
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                client = client,
                callbackDispatcher = { command -> command.run() },
            )
        val completed = CountDownLatch(1)
        var result: ProviderResult<ir.sarmayehyar.domain.HunterFlow>? = null
        val quote =
            MarketWatchQuote(
                instrumentId = InstrumentId("46348559193224090"),
                symbol = "TEST",
                fullName = "Test",
                marketFlow = null,
                lastTradePrice = BigDecimal("100"),
                closingPrice = BigDecimal("99"),
                previousClose = BigDecimal("98"),
                firstPrice = null,
                minimumPrice = null,
                maximumPrice = null,
                tradedVolume = BigDecimal("1000"),
                tradedValueRial = BigDecimal("100000"),
                tradeCount = 10,
                baseVolume = null,
                eventDate = 20261223,
                eventTime = 120000,
                receivedAt = Instant.parse("2026-12-23T09:00:00Z"),
            )

        try {
            gateway.fetchCurrentClientFlow(quote) {
                result = it
                completed.countDown()
            }
            assertTrue("Dated client-type history should complete", completed.await(5, TimeUnit.SECONDS))
            val flow = (result as ProviderResult.Success).value
            assertEquals(java.time.LocalDate.parse("2026-12-23"), flow.tradingDate)
            assertEquals(HunterFlowSource.DAILY_CLIENT_TYPE_HISTORY, flow.source)
            assertEquals(HunterFlowValueBasis.PROVIDER_REPORTED, flow.valueBasis)
            assertEquals(1200L, flow.individualBuyVolume)
            assertEquals(800L, flow.individualSellVolume)
            assertEquals(BigDecimal("135000"), flow.individualBuyValueRial)
            assertEquals(BigDecimal("85000"), flow.individualSellValueRial)
        } finally {
            gateway.close()
        }
    }

    @Test
    fun queuedRequestReceivesExactlyOneCancellationCallbackWhenGatewayCloses() {
        val worker = QueuedExecutorService()
        val results = mutableListOf<ProviderResult<List<InstrumentSearchResult>>>()
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.search("فولاد", results::add)
        assertTrue(results.isEmpty())
        assertEquals(1, worker.queuedCount)

        gateway.close()

        assertEquals(1, results.size)
        assertTrue(results.single() is ProviderResult.Failure)
        val failure = results.single() as ProviderResult.Failure
        assertEquals(ProviderFailureKind.UNKNOWN, failure.error.kind)
        assertEquals("TSETMC request was cancelled", failure.error.message)
        assertEquals(false, failure.error.retryable)

        worker.runDiscardedTasks()
        assertEquals("A late worker completion must not invoke the callback twice", 1, results.size)
    }

    @Test
    fun runningRequestReceivesCancellationOnceEvenIfTransportReturnsAfterClose() {
        val enteredTransport = CountDownLatch(1)
        val releaseTransport = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val client =
            TsetmcRawClient(
                TsetmcHttpTransport {
                    enteredTransport.countDown()
                    while (true) {
                        try {
                            releaseTransport.await()
                            break
                        } catch (_: InterruptedException) {
                            // Keep waiting so the provider can finish after close has cancelled it.
                        }
                    }
                    TsetmcHttpResponse(200, "{}", Instant.now(), "application/json")
                },
            )
        val results = mutableListOf<ProviderResult<List<InstrumentSearchResult>>>()
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                client = client,
                callbackDispatcher = { command -> command.run() },
            )

        try {
            gateway.search("فولاد", results::add)
            assertTrue("Transport should start", enteredTransport.await(5, TimeUnit.SECONDS))

            gateway.close()
            assertEquals(1, results.size)
            val failure = results.single() as ProviderResult.Failure
            assertEquals("TSETMC request was cancelled", failure.error.message)

            releaseTransport.countDown()
            assertTrue("Worker should terminate", worker.awaitTermination(5, TimeUnit.SECONDS))
            assertEquals("Late transport completion must not call back twice", 1, results.size)
        } finally {
            releaseTransport.countDown()
            gateway.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun requestSubmittedAfterCloseReceivesCancellationCallback() {
        val worker = QueuedExecutorService()
        val results = mutableListOf<ProviderResult<List<InstrumentSearchResult>>>()
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.close()
        gateway.search("فولاد", results::add)

        assertEquals(1, results.size)
        assertTrue(results.single() is ProviderResult.Failure)
        val failure = results.single() as ProviderResult.Failure
        assertEquals("TSETMC request was cancelled", failure.error.message)
        assertEquals(0, worker.queuedCount)
    }

    @Test
    fun providerExecutorsUseFiniteQueuesAndPreserveConfiguredConcurrency() {
        val tsetmc = ProviderGatewayExecutors.tsetmc() as java.util.concurrent.ThreadPoolExecutor
        val codal = ProviderGatewayExecutors.codal() as java.util.concurrent.ThreadPoolExecutor

        try {
            assertEquals(ProviderGatewayExecutors.TSETMC_THREADS, tsetmc.corePoolSize)
            assertEquals(ProviderGatewayExecutors.TSETMC_QUEUE_CAPACITY, tsetmc.queue.remainingCapacity())
            assertEquals(1, codal.corePoolSize)
            assertEquals(ProviderGatewayExecutors.CODAL_QUEUE_CAPACITY, codal.queue.remainingCapacity())
            assertTrue(tsetmc.queue.remainingCapacity() < Int.MAX_VALUE)
            assertTrue(codal.queue.remainingCapacity() < Int.MAX_VALUE)
        } finally {
            tsetmc.shutdownNow()
            codal.shutdownNow()
        }
    }

    @Test
    fun rejectedSubmissionReturnsOneExplicitSchedulingFailure() {
        val worker = Executors.newSingleThreadExecutor().apply { shutdown() }
        val results = mutableListOf<ProviderResult<List<InstrumentSearchResult>>>()
        val gateway =
            TsetmcAndroidGateway(
                worker = worker,
                callbackDispatcher = { command -> command.run() },
            )

        gateway.search("فولاد", results::add)

        assertEquals(1, results.size)
        val failure = results.single() as ProviderResult.Failure
        assertEquals("TSETMC request could not be scheduled", failure.error.message)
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
