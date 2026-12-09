package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Executor

class DataSaverStatsWriteQueueTest {
    private class ManualExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()
        val queuedTasks: Int get() = tasks.size

        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runNext() {
            tasks.removeFirst().run()
        }
    }

    private fun stats(totalBytes: Long) = DataSaverStats(
        sessionReceivedBytes = totalBytes,
        sessionBlockedRequests = 0L,
        totalReceivedBytes = totalBytes,
        totalBlockedRequests = 0L
    )

    @Test
    fun coalescesManyUpdatesIntoOneDrainAndWritesOnlyLatestSnapshot() {
        val executor = ManualExecutor()
        val writes = mutableListOf<DataSaverStats>()
        val queue = DataSaverStatsWriteQueue(executor) { snapshot ->
            writes += snapshot
            true
        }

        queue.submit(stats(10L))
        queue.submit(stats(20L))
        queue.submit(stats(30L))

        assertEquals(1, executor.queuedTasks)
        executor.runNext()

        assertEquals(listOf(30L), writes.map { it.totalReceivedBytes })
        assertEquals(0, executor.queuedTasks)
    }

    @Test
    fun resetCompletionWaitsForLatestPostResetSnapshot() {
        val executor = ManualExecutor()
        val writes = mutableListOf<DataSaverStats>()
        var resetPersisted: Boolean? = null
        val queue = DataSaverStatsWriteQueue(executor) { snapshot ->
            writes += snapshot
            true
        }

        queue.submit(stats(900L))
        queue.submit(stats(0L)) { resetPersisted = it }
        queue.submit(stats(12L))

        executor.runNext()

        assertEquals(listOf(12L), writes.map { it.totalReceivedBytes })
        assertEquals(true, resetPersisted)
    }

    @Test
    fun resetCompletionReportsFailedDiskWrite() {
        val executor = ManualExecutor()
        var resetPersisted: Boolean? = null
        val queue = DataSaverStatsWriteQueue(executor) { false }

        queue.submit(stats(0L)) { resetPersisted = it }
        executor.runNext()

        assertEquals(false, resetPersisted)
    }

    @Test
    fun updatesArrivingDuringDrainAreWrittenBeforeDrainStops() {
        val executor = ManualExecutor()
        val writes = mutableListOf<DataSaverStats>()
        var resetPersisted = false
        var firstWrite = true
        lateinit var queue: DataSaverStatsWriteQueue
        queue = DataSaverStatsWriteQueue(executor) { snapshot ->
            writes += snapshot
            if (firstWrite) {
                firstWrite = false
                queue.submit(stats(0L)) { resetPersisted = it }
            }
            true
        }

        queue.submit(stats(500L))
        executor.runNext()

        assertEquals(listOf(500L, 0L), writes.map { it.totalReceivedBytes })
        assertTrue(resetPersisted)
        assertEquals(0, executor.queuedTasks)
    }
}
