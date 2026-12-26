package ir.sarmayehyar.app

import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodalAndroidGatewayTest {
    @Test
    fun queuedRequestReceivesExactlyOneCancellationCallbackWhenGatewayCloses() {
        val worker = QueuedExecutorService()
        val results = mutableListOf<ProviderResult<ir.sarmayehyar.data.codal.CodalDisclosureSearchPage>>()
        val gateway = CodalAndroidGateway(
            worker = worker,
            callbackDispatcher = { command -> command.run() }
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
        val gateway = CodalAndroidGateway(
            worker = worker,
            callbackDispatcher = { command -> command.run() }
        )

        gateway.close()
        gateway.searchPage(CodalDisclosureSearchQuery("فولاد"), results::add)

        assertEquals(1, results.size)
        assertTrue(results.single() is ProviderResult.Failure)
        val failure = results.single() as ProviderResult.Failure
        assertEquals("درخواست کدال لغو شد", failure.error.message)
        assertEquals(0, worker.queuedCount)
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

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = isTerminated()

        fun runDiscardedTasks() {
            discarded.forEach { it.run() }
            discarded.clear()
        }
    }
}
