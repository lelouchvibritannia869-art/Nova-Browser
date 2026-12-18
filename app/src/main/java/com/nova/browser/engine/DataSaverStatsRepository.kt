package com.nova.browser.engine

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class DataSaverStats(
    val sessionReceivedBytes: Long,
    val sessionBlockedRequests: Long,
    val totalReceivedBytes: Long,
    val totalBlockedRequests: Long
)

internal class DataSaverStatsAccumulator(
    initialTotalBytes: Long = 0L,
    initialTotalBlocked: Long = 0L
) {
    private var sessionBytes: Long = 0L
    private var sessionBlocked: Long = 0L
    private var totalBytes: Long = initialTotalBytes.coerceAtLeast(0L)
    private var totalBlocked: Long = initialTotalBlocked.coerceAtLeast(0L)

    @Synchronized
    fun recordReceived(bytes: Long): DataSaverStats {
        val safeBytes = bytes.coerceAtLeast(0L)
        sessionBytes += safeBytes
        totalBytes += safeBytes
        return snapshot()
    }

    @Synchronized
    fun recordBlocked(): DataSaverStats {
        sessionBlocked += 1L
        totalBlocked += 1L
        return snapshot()
    }

    @Synchronized
    fun snapshot(): DataSaverStats = DataSaverStats(
        sessionReceivedBytes = sessionBytes,
        sessionBlockedRequests = sessionBlocked,
        totalReceivedBytes = totalBytes,
        totalBlockedRequests = totalBlocked
    )

    @Synchronized
    fun reset(): DataSaverStats {
        sessionBytes = 0L
        sessionBlocked = 0L
        totalBytes = 0L
        totalBlocked = 0L
        return snapshot()
    }
}

/**
 * Keeps only the newest totals snapshot and schedules at most one drain task.
 * Reset callbacks complete only after a successful write at or after their
 * version, so a stale in-flight snapshot cannot undo a reset.
 */
internal class DataSaverStatsWriteQueue(
    private val executor: Executor,
    private val writer: (DataSaverStats) -> Boolean
) {
    private data class VersionedSnapshot(val version: Long, val stats: DataSaverStats)
    private data class Completion(val version: Long, val callback: (Boolean) -> Unit)

    private val lock = Any()
    private var nextVersion = 0L
    private var pending: VersionedSnapshot? = null
    private val completions = mutableListOf<Completion>()
    private var drainScheduled = false

    fun submit(stats: DataSaverStats, onPersisted: ((Boolean) -> Unit)? = null) {
        val shouldSchedule = synchronized(lock) {
            val version = ++nextVersion
            pending = VersionedSnapshot(version, stats)
            if (onPersisted != null) completions += Completion(version, onPersisted)
            if (drainScheduled) {
                false
            } else {
                drainScheduled = true
                true
            }
        }
        if (!shouldSchedule) return

        try {
            executor.execute { drain() }
        } catch (_: RejectedExecutionException) {
            val failed = synchronized(lock) {
                drainScheduled = false
                pending = null
                completions.toList().also { completions.clear() }
            }
            failed.forEach { completion -> runCatching { completion.callback(false) } }
        }
    }

    private fun drain() {
        while (true) {
            val snapshot = synchronized(lock) {
                val next = pending
                if (next == null) {
                    drainScheduled = false
                    return
                }
                pending = null
                next
            }

            val success = runCatching { writer(snapshot.stats) }.getOrDefault(false)
            val ready = synchronized(lock) {
                val newerPending = pending?.version?.let { it > snapshot.version } == true
                if (success || !newerPending) {
                    completions.filter { it.version <= snapshot.version }.also { completions.removeAll(it) }
                } else {
                    emptyList()
                }
            }
            ready.forEach { completion -> runCatching { completion.callback(success) } }
        }
    }
}

/** Tracks measured received bytes and blocked-request counts while Data Saver is active on Cefrium Normal tabs. */
class DataSaverStatsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("nova_data_saver_stats", Context.MODE_PRIVATE)
    private val atomicStatsFile = AtomicFile(File(appContext.filesDir, "nova_data_saver_stats.bin"))

    fun recordReceived(bytes: Long): DataSaverStats {
        if (bytes <= 0L) return snapshot()
        return synchronized(LOCK) {
            ensureInitialized()
            accumulator!!.recordReceived(bytes).also { persistenceQueue!!.submit(it) }
        }
    }

    fun recordBlocked(): DataSaverStats = synchronized(LOCK) {
        ensureInitialized()
        accumulator!!.recordBlocked().also { persistenceQueue!!.submit(it) }
    }

    fun snapshot(): DataSaverStats = synchronized(LOCK) {
        ensureInitialized()
        pendingResetDisplaySnapshot ?: accumulator!!.snapshot()
    }

    /**
     * Reset is immediate in memory, but its completion callback runs only after
     * the ordered background write succeeds. While one or more resets are pending,
     * snapshot() retains the last durable totals so the UI cannot imply success early.
     */
    fun reset(onComplete: (Boolean) -> Unit = {}) {
        synchronized(LOCK) {
            ensureInitialized()
            if (pendingResetCount == 0) pendingResetDisplaySnapshot = accumulator!!.snapshot()
            pendingResetCount += 1
            persistenceQueue!!.submit(accumulator!!.reset()) { persisted ->
                synchronized(LOCK) {
                    pendingResetCount = (pendingResetCount - 1).coerceAtLeast(0)
                    if (pendingResetCount == 0) pendingResetDisplaySnapshot = null
                }
                onComplete(persisted)
            }
        }
    }

    private fun ensureInitialized() {
        if (accumulator == null) {
            val (totalBytes, totalBlocked) = readPersistedTotals()
            accumulator = DataSaverStatsAccumulator(
                initialTotalBytes = totalBytes,
                initialTotalBlocked = totalBlocked
            )
            persistenceQueue = DataSaverStatsWriteQueue(PERSISTENCE_EXECUTOR, ::persistTotals)
            // Migrate legacy SharedPreferences totals and repair a damaged atomic file
            // off the UI thread. Later updates coalesce with this initial snapshot.
            persistenceQueue!!.submit(accumulator!!.snapshot())
        }
    }

    private fun readPersistedTotals(): Pair<Long, Long> {
        val atomicTotals = runCatching {
            DataInputStream(atomicStatsFile.openRead()).use { input ->
                check(input.readInt() == STATS_FORMAT_VERSION) { "Unsupported Data Saver stats format" }
                input.readLong().coerceAtLeast(0L) to input.readLong().coerceAtLeast(0L)
            }
        }.getOrNull()
        return atomicTotals ?: (
            prefs.getLong(KEY_TOTAL_BYTES, 0L).coerceAtLeast(0L) to
                prefs.getLong(KEY_TOTAL_BLOCKED, 0L).coerceAtLeast(0L)
            )
    }

    /**
     * AtomicFile performs the durable write on the dedicated statistics worker.
     * It deliberately avoids SharedPreferences.commit(), whose queued-work
     * finisher can make Android wait for background writes during Activity stop.
     */
    private fun persistTotals(stats: DataSaverStats): Boolean {
        var stream: FileOutputStream? = null
        return try {
            val output = atomicStatsFile.startWrite()
            stream = output
            DataOutputStream(output).apply {
                writeInt(STATS_FORMAT_VERSION)
                writeLong(stats.totalReceivedBytes.coerceAtLeast(0L))
                writeLong(stats.totalBlockedRequests.coerceAtLeast(0L))
                flush()
            }
            atomicStatsFile.finishWrite(output)
            // AtomicFile.finishWrite() can log a sync/rename failure without throwing
            // on some Android releases. Read the published file back before reporting
            // a successful reset or statistics write.
            val published = DataInputStream(atomicStatsFile.openRead()).use { input ->
                check(input.readInt() == STATS_FORMAT_VERSION) { "Unsupported Data Saver stats format" }
                input.readLong().coerceAtLeast(0L) to input.readLong().coerceAtLeast(0L)
            }
            check(published.first == stats.totalReceivedBytes.coerceAtLeast(0L) &&
                published.second == stats.totalBlockedRequests.coerceAtLeast(0L)) {
                "Data Saver totals were not durably published."
            }
            true
        } catch (_: Throwable) {
            stream?.let { runCatching { atomicStatsFile.failWrite(it) } }
            false
        }
    }

    private companion object {
        const val KEY_TOTAL_BYTES = "total_received_bytes"
        const val KEY_TOTAL_BLOCKED = "total_blocked_requests"
        const val STATS_FORMAT_VERSION = 1
        val LOCK = Any()
        val PERSISTENCE_EXECUTOR = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(1),
            { runnable -> Thread(runnable, "Nova-DataSaver-Stats").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy()
        )
        var accumulator: DataSaverStatsAccumulator? = null
        var persistenceQueue: DataSaverStatsWriteQueue? = null
        var pendingResetDisplaySnapshot: DataSaverStats? = null
        var pendingResetCount: Int = 0
    }
}
