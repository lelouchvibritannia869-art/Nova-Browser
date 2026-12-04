package com.nova.browser.engine

import android.content.Context
import android.util.AtomicFile
import com.nova.browser.data.BrowserSettingsRepository
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Process-safe state for Nova's browser-only domain firewall. */
object BrowserFirewallRuntimeState {
    @Volatile private var initialized = false
    @Volatile private var enabled = true
    private const val ENABLED_FILE = "nova_firewall_enabled"
    private const val ENABLED_LOCK = "nova_firewall_enabled.lock"
    private const val BLOCK_COUNT_FILE = "nova_firewall_blocks"
    private const val BLOCK_COUNT_LOCK = "nova_firewall_blocks.lock"
    private val enabledProcessLock = Any()
    private val counterProcessLock = Any()

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                val app = context.applicationContext
                enabled = withFileLock(app, ENABLED_LOCK) {
                    readBooleanFile(app) ?: BrowserSettingsRepository(app).read().firewallEnabled.also {
                        writeAtomic(app, ENABLED_FILE, if (it) "1" else "0")
                    }
                }
                // The atomic file is authoritative across Android processes. Keep the
                // preferences mirror aligned for settings export/sync code.
                runCatching { BrowserSettingsRepository(app).update { it.copy(firewallEnabled = enabled) } }
                initialized = true
            }
        }
    }

    fun isEnabled(): Boolean = enabled

    /** Read the atomic flag for Gecko's isolated process. */
    fun isEnabled(context: Context): Boolean {
        val app = context.applicationContext
        return withFileLock(app, ENABLED_LOCK) { readBooleanFile(app) ?: enabled }
    }

    fun setEnabled(context: Context, value: Boolean): Boolean = runCatching {
        val app = context.applicationContext
        synchronized(this) {
            withFileLock(app, ENABLED_LOCK) {
                val previous = readBooleanFile(app) ?: if (initialized) enabled
                    else BrowserSettingsRepository(app).read().firewallEnabled
                writeAtomic(app, ENABLED_FILE, if (value) "1" else "0")
                try {
                    BrowserSettingsRepository(app).update { it.copy(firewallEnabled = value) }
                } catch (error: Throwable) {
                    writeAtomic(app, ENABLED_FILE, if (previous) "1" else "0")
                    throw error
                }
                enabled = value
                initialized = true
            }
        }
        true
    }.getOrDefault(false)

    /** Cumulative device-local count; no URLs, hostnames, or browsing history are stored. */
    fun recordCustomRuleBlock(context: Context) {
        runCatching {
            val app = context.applicationContext
            withFileLock(app, BLOCK_COUNT_LOCK) {
                val current = readLongFile(app, BLOCK_COUNT_FILE)
                writeAtomic(app, BLOCK_COUNT_FILE, (current + 1L).toString())
            }
        }
    }

    fun customRuleBlockCount(context: Context): Long = runCatching {
        val app = context.applicationContext
        withFileLock(app, BLOCK_COUNT_LOCK) { readLongFile(app, BLOCK_COUNT_FILE) }
    }.getOrDefault(0L)

    private fun readBooleanFile(context: Context): Boolean? = runCatching {
        val value = AtomicFile(File(context.noBackupFilesDir, ENABLED_FILE))
            .openRead().bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        when (value) { "1" -> true; "0" -> false; else -> null }
    }.getOrNull()

    private fun readLongFile(context: Context, name: String): Long = runCatching {
        AtomicFile(File(context.noBackupFilesDir, name)).openRead()
            .bufferedReader(Charsets.UTF_8).use { it.readText().trim().toLong().coerceAtLeast(0L) }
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
}
