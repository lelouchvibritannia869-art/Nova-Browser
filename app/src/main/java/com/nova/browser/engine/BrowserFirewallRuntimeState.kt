package com.nova.browser.engine

import android.content.Context
import android.util.AtomicFile
import com.nova.browser.data.BrowserSettingsRepository
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong

/** Process-wide state for Nova's browser-only domain firewall. */
object BrowserFirewallRuntimeState {
    @Volatile private var initialized = false
    @Volatile private var enabled = true
    private val customRuleBlocks = AtomicLong(0L)
    private const val ENABLED_FILE = "nova_firewall_enabled"

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                enabled = readEnabledFile(context.applicationContext)
                    ?: BrowserSettingsRepository(context.applicationContext).read().firewallEnabled
                initialized = true
            }
        }
    }

    fun isEnabled(): Boolean = enabled

    /** Read the atomic flag for the Gecko subprocess, whose static memory is isolated. */
    fun isEnabled(context: Context): Boolean = readEnabledFile(context.applicationContext) ?: enabled

    fun setEnabled(context: Context, value: Boolean): Boolean = runCatching {
        val app = context.applicationContext
        synchronized(this) {
            val previous = if (initialized) enabled else readEnabledFile(app)
                ?: BrowserSettingsRepository(app).read().firewallEnabled
            writeEnabledFile(app, value)
            try {
                BrowserSettingsRepository(app).update { it.copy(firewallEnabled = value) }
            } catch (error: Throwable) {
                writeEnabledFile(app, previous)
                throw error
            }
            enabled = value
            initialized = true
        }
        true
    }.getOrDefault(false)

    fun recordCustomRuleBlock() { customRuleBlocks.incrementAndGet() }
    fun customRuleBlockCount(): Long = customRuleBlocks.get()

    private fun readEnabledFile(context: Context): Boolean? = runCatching {
        val value = AtomicFile(File(context.noBackupFilesDir, ENABLED_FILE)).openRead()
            .bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        when (value) {
            "1" -> true
            "0" -> false
            else -> null
        }
    }.getOrNull()

    private fun writeEnabledFile(context: Context, value: Boolean) {
        val atomic = AtomicFile(File(context.noBackupFilesDir, ENABLED_FILE))
        var output: FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(if (value) "1".toByteArray(Charsets.UTF_8) else "0".toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            output?.let { atomic.failWrite(it) }
            throw error
        }
    }
}
