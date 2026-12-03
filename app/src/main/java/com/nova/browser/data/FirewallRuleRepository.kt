package com.nova.browser.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.IDN

/** A browser-only domain rule. A rule applies to its host and all subdomains. */
enum class FirewallRuleAction { BLOCK, ALLOW }

data class FirewallDomainRule(val host: String, val action: FirewallRuleAction)

class FirewallRuleRepository(context: Context) {
    private val storageFile = File(context.applicationContext.noBackupFilesDir, RULES_FILE)
    private val atomicFile = AtomicFile(storageFile)

    fun rules(forceRefresh: Boolean = false): List<FirewallDomainRule> = synchronized(LOCK) {
        if (forceRefresh || !loaded) {
            cached = readFromDisk()
            loaded = true
        }
        cached.toList()
    }

    fun addRule(host: String, action: FirewallRuleAction): Boolean = synchronized(LOCK) {
        val normalized = normalizeDomain(host) ?: return false
        val current = if (loaded) cached else readFromDisk().also { cached = it; loaded = true }
        val next = current.filterNot { it.host == normalized } + FirewallDomainRule(normalized, action)
        if (next.size > MAX_RULES) return false
        if (!write(next)) return false
        cached = next.sortedBy { it.host }
        loaded = true
        true
    }

    fun removeRule(host: String): Boolean = synchronized(LOCK) {
        val normalized = normalizeDomain(host) ?: return false
        val current = if (loaded) cached else readFromDisk().also { cached = it; loaded = true }
        val next = current.filterNot { it.host == normalized }
        if (next.size == current.size) return false
        if (!write(next)) return false
        cached = next
        true
    }

    private fun readFromDisk(): List<FirewallDomainRule> = runCatching {
        val raw = atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText().take(MAX_FILE_CHARS + 1) }
        if (raw.length > MAX_FILE_CHARS) return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val host = normalizeDomain(item.optString("host")) ?: return@mapNotNull null
            val action = runCatching { FirewallRuleAction.valueOf(item.optString("action")) }.getOrNull()
                ?: return@mapNotNull null
            FirewallDomainRule(host, action)
        }.distinctBy { it.host }.take(MAX_RULES)
    }.getOrDefault(emptyList())

    private fun write(rules: List<FirewallDomainRule>): Boolean {
        val array = JSONArray().apply {
            rules.forEach { rule -> put(JSONObject().put("host", rule.host).put("action", rule.action.name)) }
        }
        var output: java.io.FileOutputStream? = null
        return try {
            output = atomicFile.startWrite()
            output.write(array.toString().toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(output)
            true
        } catch (_: Exception) {
            output?.let { atomicFile.failWrite(it) }
            false
        }
    }

    companion object {
        private const val RULES_FILE = "nova_firewall_rules.json"
        private const val MAX_RULES = 250
        private const val MAX_FILE_CHARS = 64 * 1024
        private val LOCK = Any()
        @Volatile private var loaded = false
        @Volatile private var cached: List<FirewallDomainRule> = emptyList()

        /** Accepts a hostname only; schemes, ports, paths, wildcards and credentials are rejected. */
        fun normalizeDomain(value: String): String? = runCatching {
            val input = value.trim().lowercase(java.util.Locale.ROOT)
            val raw = if (input.endsWith('.')) input.dropLast(1) else input
            if (raw.isBlank() || raw.endsWith('.') || raw.startsWith('.') || raw.length > 253 || raw.any { it.isWhitespace() } ||
                raw.contains('/') || raw.contains('\\') || raw.contains(':') ||
                raw.contains('@') || raw.contains('*') || raw.contains('?') || raw.contains('#')) return null
            val ascii = IDN.toASCII(raw, IDN.USE_STD3_ASCII_RULES).lowercase(java.util.Locale.ROOT)
            if (ascii.length > 253 || ascii.split('.').any { label ->
                    label.isBlank() || label.length > 63 || label.startsWith('-') || label.endsWith('-') ||
                        label.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-') }
                }) return null
            ascii
        }.getOrNull()
    }
}
