package com.nova.browser.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.IDN
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

enum class FirewallRuleAction { BLOCK, ALLOW }
data class FirewallDomainRule(val host: String, val action: FirewallRuleAction)
data class FirewallPolicySnapshot(val rules: List<FirewallDomainRule>, val available: Boolean)

/** Device-local domain policy shared by Nova browser processes. */
class FirewallRuleRepository(context: Context) {
    private val app = context.applicationContext
    private val storageFile = File(app.noBackupFilesDir, RULES_FILE)
    private val atomicFile = AtomicFile(storageFile)
    private val lockFile = File(app.noBackupFilesDir, RULES_LOCK_FILE)
    @Volatile private var lastReadFailed = false

    fun rules(forceRefresh: Boolean = false): List<FirewallDomainRule> {
        if (!forceRefresh && loaded) return cached.toList()
        return synchronized(LOCK) {
            if (!forceRefresh && loaded) return@synchronized cached.toList()
            runCatching {
                withDiskLock {
                    val disk = readFromDiskLocked()
                    if (disk != null) {
                        cached = disk
                        loaded = true
                        lastReadFailed = false
                        lastRefreshNanos = System.nanoTime()
                    } else {
                        lastReadFailed = true
                    }
                    cached.toList()
                }
            }.getOrElse {
                lastReadFailed = true
                cached.toList()
            }
        }
    }

    /** Refreshes at most once per second, avoiding disk I/O for every resource request. */
    fun hasReadFailure(): Boolean = lastReadFailed

    fun hasUsablePolicy(): Boolean = loaded

    fun rulesForRequest(): List<FirewallDomainRule> = policySnapshot().rules

    /** Returns rules and availability from the same lock-protected state. */
    fun policySnapshot(): FirewallPolicySnapshot = synchronized(LOCK) {
        val now = System.nanoTime()
        if (!loaded || now - lastRefreshNanos >= REFRESH_INTERVAL_NANOS) rules(forceRefresh = true)
        FirewallPolicySnapshot(cached.toList(), loaded)
    }

    fun addRule(host: String, action: FirewallRuleAction): Boolean {
        val normalized = normalizeDomain(host) ?: return false
        return synchronized(LOCK) {
            runCatching {
                withDiskLock {
                    val current = readFromDiskLocked() ?: run { lastReadFailed = true; return@withDiskLock false }
                    val next = current.filterNot { it.host == normalized } + FirewallDomainRule(normalized, action)
                    if (next.size > MAX_RULES || !writeLocked(next)) return@withDiskLock false
                    cached = next.sortedBy { it.host }
                    loaded = true
                    lastReadFailed = false
                    lastRefreshNanos = System.nanoTime()
                    true
                }
            }.getOrElse { lastReadFailed = true; false }
        }
    }

    fun removeRule(host: String): Boolean {
        val normalized = normalizeDomain(host) ?: return false
        return synchronized(LOCK) {
            runCatching {
                withDiskLock {
                    val current = readFromDiskLocked() ?: run { lastReadFailed = true; return@withDiskLock false }
                    val next = current.filterNot { it.host == normalized }
                    if (next.size == current.size || !writeLocked(next)) return@withDiskLock false
                    cached = next
                    loaded = true
                    lastReadFailed = false
                    lastRefreshNanos = System.nanoTime()
                    true
                }
            }.getOrElse { lastReadFailed = true; false }
        }
    }

    private fun readFromDiskLocked(): List<FirewallDomainRule>? {
        if (!storageFile.exists() && !File(storageFile.path + ".bak").exists()) return emptyList()
        return try {
            val raw = atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText().take(MAX_FILE_CHARS + 1) }
            if (raw.length > MAX_FILE_CHARS) return null
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val host = normalizeDomain(item.optString("host")) ?: return@mapNotNull null
                val action = runCatching { FirewallRuleAction.valueOf(item.optString("action")) }.getOrNull()
                    ?: return@mapNotNull null
                FirewallDomainRule(host, action)
            }.distinctBy { it.host }.take(MAX_RULES)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeLocked(rules: List<FirewallDomainRule>): Boolean {
        val array = JSONArray().apply {
            rules.forEach { rule -> put(JSONObject().put("host", rule.host).put("action", rule.action.name)) }
        }
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FILE_CHARS) return false
        var output: FileOutputStream? = null
        return try {
            output = atomicFile.startWrite()
            output.write(bytes)
            atomicFile.finishWrite(output)
            val published = atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            check(published == array.toString()) { "Firewall rules were not durably published." }
            true
        } catch (_: Exception) {
            output?.let { atomicFile.failWrite(it) }
            false
        }
    }

    private fun <T> withDiskLock(block: () -> T): T {
        lockFile.parentFile?.mkdirs()
        return FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { block() }
        }
    }

    companion object {
        private const val RULES_FILE = "nova_firewall_rules.json"
        private const val RULES_LOCK_FILE = "nova_firewall_rules.lock"
        private const val MAX_RULES = 250
        private const val MAX_FILE_CHARS = 128 * 1024
        private const val REFRESH_INTERVAL_NANOS = 1_000_000_000L
        private val LOCK = Any()
        @Volatile private var loaded = false
        @Volatile private var cached: List<FirewallDomainRule> = emptyList()
        @Volatile private var lastRefreshNanos = 0L

        fun normalizeDomain(value: String): String? = runCatching {
            val input = value.trim().lowercase(java.util.Locale.ROOT)
            val raw = if (input.endsWith('.')) input.dropLast(1) else input
            if (raw.isBlank() || raw.endsWith('.') || raw.startsWith('.') || raw.length > 253 || raw.any { it.isWhitespace() } ||
                raw.contains('/') || raw.contains('\\') || raw.contains(':') || raw.contains('@') ||
                raw.contains('*') || raw.contains('?') || raw.contains('#')) return null
            val ascii = IDN.toASCII(raw, IDN.USE_STD3_ASCII_RULES).lowercase(java.util.Locale.ROOT)
            if (ascii.length > 253 || ascii.split('.').any { label ->
                    label.isBlank() || label.length > 63 || label.startsWith('-') || label.endsWith('-') ||
                        label.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-') }
                }) return null
            ascii
        }.getOrNull()
    }
}
