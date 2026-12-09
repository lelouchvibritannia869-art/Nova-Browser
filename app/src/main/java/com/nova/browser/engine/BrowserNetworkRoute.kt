package com.nova.browser.engine

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

enum class BrowserNetworkRoute { DIRECT, ONE_VPN, TOR }

data class BrowserNetworkPlan(val engine: EngineType, val route: BrowserNetworkRoute)

/** Browser routes are scoped to the selected browser engine, never the whole device. */
object BrowserNetworkRoutingPolicy {
    /**
     * Blocks loopback and unspecified addresses for non-direct routes.
     *
     * Prevents Guest (TOR) and 1VPN traffic from reaching local device
     * services. Covers IPv4 loopback (127.0.0.0/8), IPv6 loopback (::1),
     * localhost names, and the unspecified addresses 0.0.0.0 and ::
     * (previously not blocked, which let a wildcard address slip through).
     *
     * For the broader non-public policy (private, link-local, site-local,
     * multicast, IPv4-mapped IPv6), see [blocksNonPublicDestination].
     */
    fun blocksLoopbackDestination(route: BrowserNetworkRoute, url: String): Boolean {
        if (route == BrowserNetworkRoute.DIRECT) return false
        val host = runCatching { URI(url) }.map { it.host }
            ?.let { it.lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]").trimEnd('.') }
            ?: return true // Malformed or host-less URLs are blocked, never allowed.
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host == "0.0.0.0" || host == "::") return true
        if (host.startsWith("127.")) return true
        return if (host.contains(':') || host.matches(Pattern.compile("[0-9.]+"))) {
            runCatching { InetAddress.getByName(host) }
                .map { it.isLoopbackAddress || it.isAnyLocalAddress }
                .getOrDefault(true) // Unresolvable IP literal → block.
        } else false
    }

    /**
     * Blocks all non-public destinations for non-direct routes.
     *
     * Deliberate Guest (TOR) destination policy: Guest traffic must not reach
     * loopback, unspecified, private (RFC 1918 / RFC 4193 / RFC 6598),
     * link-local, site-local, or multicast addresses, nor IPv4-mapped IPv6
     * wrappers around those.
     *
     * Design notes:
     * - IP literals are classified through [InetAddress] (not string matching),
     *   so octal/hex/leading-zero forms are resolved consistently.
     * - Hostnames are NOT DNS-resolved here, to avoid DNS leaks outside Tor.
     *   Explicit local hostnames (localhost, *.localhost, *.local) are blocked
     *   by name; other public hostnames are allowed and rely on the Tor SOCKS
     *   route (including remote DNS) enforced by the engine/route layer.
     * - DNS rebinding is mitigated because every redirect target is re-validated
     *   against this policy before being followed ([validateAgentDownloadUrl]
     *   and the Gecko navigation gate).
     *
     * DNS resolution itself is forced through Tor via
     * [GeckoTorRuntimeConfig] (`network.proxy.socks_remote_dns: true`,
     * `network.trr.mode: 5`, `network.proxy.failover_direct: false`).
     */
    fun blocksNonPublicDestination(route: BrowserNetworkRoute, url: String): Boolean {
        if (route == BrowserNetworkRoute.DIRECT) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return true
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return true
        val host = uri.host ?: return true
        val normalized = host.lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]").trimEnd('.')
        if (normalized.isEmpty() || normalized == "localhost" || normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") || normalized == "0.0.0.0" || normalized == "::") return true
        if (normalized.startsWith("127.")) return true
        // IP literal: classify via InetAddress, never string-only assumptions.
        if (normalized.contains(':') || normalized.matches(Pattern.compile("[0-9.]+"))) {
            return runCatching { InetAddress.getByName(normalized) }
                .map { isNonPublicAddress(it) }
                .getOrDefault(true) // Unresolvable IP literal → block.
        }
        // Non-local hostname: do not DNS-resolve here (avoid leaks). Allow it
        // so the Tor SOCKS route + remote DNS handle it.
        return false
    }

    private fun isNonPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return true
        val bytes = address.address.map { it.toInt() and 0xff }
        if (address is Inet4Address) {
            val a = bytes[0]; val b = bytes[1]; val c = bytes[2]
            return a == 0 || (a == 100 && b in 64..127) ||
                (a == 192 && ((b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99))) ||
                (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) ||
                (a == 203 && b == 0 && c == 113) || a >= 224
        }
        if (address is Inet6Address) {
            // Unique-local (fc00::/7), link-local (fe80::/10), multicast (ff00::/8).
            if ((bytes[0] and 0xfe) == 0xfc || (bytes[0] == 0xfe && (bytes[1] and 0xc0) == 0x80) || bytes[0] == 0xff) return true
            // IPv4-mapped IPv6 (::ffff:0:0/96): classify the embedded IPv4.
            if (bytes.take(10).all { it == 0 } && bytes[10] == 0xff && bytes[11] == 0xff) {
                return isNonPublicAddress(InetAddress.getByAddress(address.address.copyOfRange(12, 16)))
            }
            // Discard prefix (::/122) and 100::/64.
            if (bytes.take(12).all { it == 0 }) return true
            // Documentation prefix (2001:db8::/32).
            if (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8) return true
        }
        return false
    }

    fun select(
        mode: TabMode,
        oneVpnEnabled: Boolean,
        engineOverride: EngineType? = null
    ): BrowserNetworkPlan = when {
        mode == TabMode.GUEST -> BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR)
        mode == TabMode.PRIVATE -> BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT)
        oneVpnEnabled -> BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN)
        else -> BrowserNetworkPlan(engineOverride ?: EngineType.CEFRIUM, BrowserNetworkRoute.DIRECT)
    }
}

/** Ephemeral tabs retain their browser storage until the tab itself is closed. */
internal object BrowserEngineEvictionPolicy {
    fun canEvict(mode: TabMode?, isActive: Boolean): Boolean =
        !isActive && mode == TabMode.NORMAL
}
