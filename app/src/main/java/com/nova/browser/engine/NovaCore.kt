package com.nova.browser.engine

/** JNI boundary to Nova's versioned C++20 policy and Guest Tor core. */
object NovaCore {
    private const val EXPECTED_NATIVE_ABI_VERSION = 2
    private val nativeAvailable: Boolean by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        runCatching { System.loadLibrary("nova_jni"); nativeAbiVersion() == EXPECTED_NATIVE_ABI_VERSION }.getOrDefault(false)
    }
    @JvmStatic private external fun nativeAbiVersion(): Int
    @JvmStatic private external fun nativeResolveNavigation(input: String): String?
    @JvmStatic private external fun nativeCanHandoff(method: String, url: String): Boolean
    @JvmStatic private external fun nativeGuestTorShouldBlock(guest: Boolean, ready: Boolean, bound: Boolean, port: Int, lost: Boolean): Boolean
    @JvmStatic private external fun nativeGuestTorRouteDecision(guest: Boolean, verified: Boolean, bound: Boolean, port: Int): Int
    @JvmStatic private external fun nativeGuestTorRelayAdmit(guest: Boolean, verified: Boolean, bound: Boolean, running: Boolean, port: Int, hasSiteOrPending: Boolean): Boolean
    @JvmStatic private external fun nativeNextGuestTorGeneration(current: Long): Long
    @JvmStatic private external fun nativeGuestTorGenerationMatches(current: Long, candidate: Long): Boolean
    @JvmStatic private external fun nativeCanonicalGuestTorSite(site: String): String?
    @JvmStatic private external fun nativeCanonicalGuestTorDestination(host: String): String?
    @JvmStatic private external fun nativeGuestTorIsolationUsername(site: String, nonce: String): ByteArray?

    fun resolveNavigation(input: String): String? = if (nativeAvailable) runCatching { nativeResolveNavigation(input) }.getOrNull() else null
    fun canHandoff(method: String, url: String): Boolean = nativeAvailable && runCatching { nativeCanHandoff(method, url) }.getOrDefault(false)
    fun guestTorShouldBlock(guest: Boolean, torReady: Boolean, torBound: Boolean, socksPort: Int, torLost: Boolean): Boolean =
        if (nativeAvailable) runCatching { nativeGuestTorShouldBlock(guest, torReady, torBound, socksPort, torLost) }.getOrDefault(guest)
        else guest && (torLost || !torReady || !torBound || socksPort !in 1..65_535)
    fun guestTorRouteDecision(guest: Boolean, verified: Boolean, bound: Boolean, port: Int): Int =
        if (nativeAvailable) runCatching { nativeGuestTorRouteDecision(guest, verified, bound, port) }.getOrDefault(0)
        else if (!guest) 1 else if (verified && bound && port in 1..65_535) 2 else 0
    fun guestTorRelayAdmit(guest: Boolean, verified: Boolean, bound: Boolean, running: Boolean, port: Int, hasSiteOrPending: Boolean): Boolean =
        if (nativeAvailable) runCatching { nativeGuestTorRelayAdmit(guest, verified, bound, running, port, hasSiteOrPending) }.getOrDefault(false)
        else guest && verified && bound && running && port in 1..65_535 && hasSiteOrPending
    fun nextGuestTorGeneration(current: Long): Long? =
        if (current < 0L) null else if (nativeAvailable) runCatching { nativeNextGuestTorGeneration(current) }.getOrNull()?.takeIf { it >= 0L }
        else if (current == Long.MAX_VALUE) null else current + 1L
    fun guestTorGenerationMatches(current: Long, candidate: Long): Boolean =
        if (current < 0L || candidate < 0L) false else if (nativeAvailable)
            runCatching { nativeGuestTorGenerationMatches(current, candidate) }.getOrDefault(false) else current == candidate
    internal fun isNativeAvailable(): Boolean = nativeAvailable
    fun guestTorIsolationUsername(site: String, nonce: String): ByteArray? =
        if (nativeAvailable) runCatching { nativeGuestTorIsolationUsername(site, nonce) }.getOrNull() else null
    fun canonicalGuestTorDestination(host: String): String? =
        if (nativeAvailable) runCatching { nativeCanonicalGuestTorDestination(host) }.getOrNull() else null
    fun canonicalGuestTorSite(site: String): String? {
        if (nativeAvailable) return runCatching { nativeCanonicalGuestTorSite(site) }.getOrNull()
        val value = site.lowercase()
        if (value.isBlank() || value.length > 253 || value.any { it <= ' ' || it in "/\\@%?#" }) return null
        val labels = value.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) return null
        return value
    }
}
