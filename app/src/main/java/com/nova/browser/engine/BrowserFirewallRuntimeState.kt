package com.nova.browser.engine

import android.content.Context
import android.util.AtomicFile
import com.nova.browser.data.BrowserSettingsRepository
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Process-safe state for Nova's browser-only domain firewall. */
object BrowserFirewallRuntimeState {
    @Volatile private var initialized = false
    @Volatile private var enabled = true
    @Volatile private var lastEnabledRefreshNanos = 0L
    @Volatile private var appContext: Context? = null
    private const val ENABLED_FILE = "nova_firewall_enabled"
    private const val ENABLED_LOCK = "nova_firewall_enabled.lock"
    private const val BLOCK_COUNT_FILE = "nova_firewall_blocks"
    private const val BLOCK_COUNT_LOCK = "nova_firewall_blocks.lock"
    private val enabledProcessLock = Any()
    private val counterProcessLock = Any()
    private val pendingBlocks = AtomicLong(0L)
    private val counterExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "NovaFirewallCounter").apply { isDaemon = true }
    }

    init {
        counterExecutor.scheduleWithFixedDelay({ flushPendingBlocks() }, 2, 2, java.util.concurrent.TimeUnit.SECONDS)
    }

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            appContext = app
            val preferenceValue = runCatching { BrowserSettingsRepository(app).read().firewallEnabled }.getOrDefault(true)
            val fileValue = runCatching {
                withFileLock(app, ENABLED_LOCK) { readBooleanFile(app) }
            }.getOrNull()
            enabled = fileValue ?: preferenceValue
            val persisted = fileValue != null || runCatching {
                withFileLock(app, ENABLED_LOCK) {
                    writeAtomic(app, ENABLED_FILE, if (enabled) "1" else "0")
                }
                true
            }.getOrDefault(false)
            if (persisted) {
                runCatching { BrowserSettingsRepository(app).update { it.copy(firewallEnabled = enabled) } }
                initialized = true
                lastEnabledRefreshNanos = System.nanoTime()
            }
            // If persistence failed, leave initialization retryable without breaking engine startup.
        }
    }

    fun isEnabled(): Boolean = enabled

    /** Refreshes cross-process changes at most twice per second. */
    fun isEnabled(context: Context): Boolean {
        val now = System.nanoTime()
        if (now - lastEnabledRefreshNanos < ENABLED_REFRESH_NANOS) return enabled
        val app = context.applicationContext
        val value = runCatching {
            withFileLock(app, ENABLED_LOCK) { readBooleanFile(app) }
        }.getOrNull()
        if (value != null) {
            enabled = value
            lastEnabledRefreshNanos = now
        }
        return enabled
    }

    fun setEnabled(context: Context, value: Boolean): Boolean = runCatching {
        val app = context.applicationContext
        synchronized(this) {
            withFileLock(app, ENABLED_LOCK) {
                val previousPreference = BrowserSettingsRepository(app).read().firewallEnabled
                // Commit the preference mirror first. The file consumed by Gecko is published only
                // after that commit succeeds, so Gecko never sees an unacknowledged toggle.
                BrowserSettingsRepository(app).update { it.copy(firewallEnabled = value) }
                try {
                    writeAtomic(app, ENABLED_FILE, if (value) "1" else "0")
                } catch (error: Throwable) {
                    runCatching { BrowserSettingsRepository(app).update { it.copy(firewallEnabled = previousPreference) } }
                    throw error
                }
                enabled = value
                initialized = true
                lastEnabledRefreshNanos = System.nanoTime()
            }
        }
        true
    }.getOrDefault(false)

    /** Queue only an in-memory increment on the request callback path. */
    fun recordCustomRuleBlock(context: Context) {
        appContext = context.applicationContext
        pendingBlocks.incrementAndGet()
    }

    fun customRuleBlockCount(context: Context): Long {
        flushPendingBlocks(context.applicationContext)
        return runCatching {
            val app = context.applicationContext
            withFileLock(app, BLOCK_COUNT_LOCK) { readLongFile(app, BLOCK_COUNT_FILE) }
        }.getOrDefault(0L)
    }

    private fun flushPendingBlocks(context: Context? = null) {
        val app = context ?: appContext ?: return
        val count = pendingBlocks.getAndSet(0L)
        if (count <= 0L) return
        val saved = runCatching {
            withFileLock(app, BLOCK_COUNT_LOCK) {
                val current = readLongFile(app, BLOCK_COUNT_FILE)
                writeAtomic(app, BLOCK_COUNT_FILE, (current + count).toString())
            }
            true
        }.getOrDefault(false)
        if (!saved) pendingBlocks.addAndGet(count)
    }

    private fun readBooleanFile(context: Context): Boolean? = runCatching {
        val file = File(context.noBackupFilesDir, ENABLED_FILE)
        if (!file.exists() && !File(file.path + ".bak").exists()) return null
        val value = AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        when (value) { "1" -> true; "0" -> false; else -> null }
    }.getOrNull()

    private fun readLongFile(context: Context, name: String): Long = runCatching {
        val file = File(context.noBackupFilesDir, name)
        if (!file.exists() && !File(file.path + ".bak").exists()) return 0L
        AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText().trim().toLong().coerceAtLeast(0L) }
    }.getOrDefault(0L)

    private fun writeAtomic(context: Context, name: String, value: String) {
        val atomic = AtomicFile(File(context.noBackupFilesDir, name))
        var output: FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(value.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            output?.let { atomic.failWrite(it) }
            throw error
        }
    }

    private fun <T> withFileLock(context: Context, lockName: String, block: () -> T): T {
        val monitor = if (lockName == ENABLED_LOCK) enabledProcessLock else counterProcessLock
        return synchronized(monitor) {
            val lockFile = File(context.noBackupFilesDir, lockName)
            lockFile.parentFile?.mkdirs()
            FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use { block() }
            }
        }
    }

    private const val ENABLED_REFRESH_NANOS = 500_000_000L
    private const val COUNTER_FLUSH_BATCH = 8L
}
