package com.nova.browser.engine

import android.content.Context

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

/** Tracks measured received bytes and blocked-request counts while Data Saver is active on Cefrium Normal tabs. */
class DataSaverStatsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_data_saver_stats", Context.MODE_PRIVATE)

    fun recordReceived(bytes: Long): DataSaverStats {
        if (bytes <= 0L) return snapshot()
        val updated = synchronized(LOCK) {
            ensureInitialized()
            accumulator!!.recordReceived(bytes)
        }
        persistTotals(updated)
        return updated
    }

    fun recordBlocked(): DataSaverStats {
        val updated = synchronized(LOCK) {
            ensureInitialized()
            accumulator!!.recordBlocked()
        }
        persistTotals(updated)
        return updated
    }

    fun snapshot(): DataSaverStats = synchronized(LOCK) {
        ensureInitialized()
        accumulator!!.snapshot()
    }

    fun reset() {
        val cleared = synchronized(LOCK) {
            ensureInitialized()
            accumulator!!.reset()
        }
        prefs.edit().putLong(KEY_TOTAL_BYTES, 0L).putLong(KEY_TOTAL_BLOCKED, 0L).apply()
        check(cleared.totalReceivedBytes == 0L && cleared.totalBlockedRequests == 0L)
    }

    private fun ensureInitialized() {
        if (accumulator == null) {
            accumulator = DataSaverStatsAccumulator(
                initialTotalBytes = prefs.getLong(KEY_TOTAL_BYTES, 0L),
                initialTotalBlocked = prefs.getLong(KEY_TOTAL_BLOCKED, 0L)
            )
        }
    }

    private fun persistTotals(stats: DataSaverStats) {
        prefs.edit()
            .putLong(KEY_TOTAL_BYTES, stats.totalReceivedBytes)
            .putLong(KEY_TOTAL_BLOCKED, stats.totalBlockedRequests)
            .apply()
    }

    private companion object {
        const val KEY_TOTAL_BYTES = "total_received_bytes"
        const val KEY_TOTAL_BLOCKED = "total_blocked_requests"
        val LOCK = Any()
        var accumulator: DataSaverStatsAccumulator? = null
    }
}
