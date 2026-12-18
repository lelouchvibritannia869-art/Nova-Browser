package com.nova.browser.engine

import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverStatsWriteQueueTest {
    private class ManualExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.addLast(command) }
        fun pendingCount(): Int = tasks.size
        fun runNext() { tasks.removeFirst().run() }
    }

    private fun stats(totalBytes: Long, totalBlocked: Long = 0L) = DataSaverStats(
        sessionReceivedBytes = totalBytes,
        sessionBlockedRequests = totalBlocked,
        totalReceivedBytes = totalBytes,
        totalBlockedRequests = totalBlocked
    )

    @Test fun coalescesPendingWritesToTheNewestSnapshot() {
        val executor = ManualExecutor()
        val writes = mutableListOf<DataSaverStats>()
        val queue = DataSaverStatsWriteQueue(executor) { writes += it; true }

        queue.submit(stats(10))
        queue.submit(stats(20))
        queue.submit(stats(30))

        assertEquals(1, executor.pendingCount())
        executor.runNext()
        assertEquals(listOf(stats(30)), writes)
    }

    @Test fun resetCompletionWaitsForTheOrderedWrite() {
        val executor = ManualExecutor()
        val queue = DataSaverStatsWriteQueue(executor) { true }
        var completed: Boolean? = null

        queue.submit(stats(0), onPersisted = { completed = it })
        assertNull(completed)
        executor.runNext()
        assertEquals(true, completed)
    }

    @Test fun failedWriteDoesNotReportResetSuccess() {
        val executor = ManualExecutor()
        val queue = DataSaverStatsWriteQueue(executor) { false }
        var completed: Boolean? = null

        queue.submit(stats(0), onPersisted = { completed = it })
        executor.runNext()
        assertEquals(false, completed)
    }

    @Test fun aNewerSuccessfulSnapshotCanCompleteAnOlderReset() {
        val executor = ManualExecutor()
        lateinit var queue: DataSaverStatsWriteQueue
        var attempts = 0
        var completed: Boolean? = null
        queue = DataSaverStatsWriteQueue(executor) {
            attempts += 1
            if (attempts == 1) {
                queue.submit(stats(0))
                false
            } else {
                true
            }
        }

        queue.submit(stats(100), onPersisted = { completed = it })
        executor.runNext()

        assertEquals(2, attempts)
        assertEquals(true, completed)
    }

    @Test fun rejectedExecutorReportsFailureAndClearsPendingWork() {
        val executor = Executor { throw RejectedExecutionException("test rejection") }
        val queue = DataSaverStatsWriteQueue(executor) { true }
        var completed: Boolean? = null

        queue.submit(stats(0), onPersisted = { completed = it })

        assertFalse(completed ?: true)
        assertEquals(false, completed)
    }
}
