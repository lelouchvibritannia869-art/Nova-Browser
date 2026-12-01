package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.NavigationRecord
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/** Shared lock for browser-state reads, sync apply, and user edits across repository instances. */
internal val BROWSER_STATE_LOCK = Any()

internal object BrowserSyncLocalSettingsPolicy {
    /** Network-route preferences stay on this device and are never applied from a cloud snapshot. */
    fun oneVpnEnabled(localValue: Boolean): Boolean = localValue
}

/** Converts normal browsing state to/from a JSON payload that must be encrypted before upload. */
class BrowserSyncSnapshotCodec(context: Context) {
    private val bookmarks = BookmarkRepository(context)
    private val history = NavigationHistoryRepository(context)
    private val settings = BrowserSettingsRepository(context)
    private val tabs = TabRepository(context)
    private val vault = PasswordVaultRepository(context)

    fun exportBrowserSnapshot(): String = synchronized(BROWSER_STATE_LOCK) {
        val bookmarkJson = JSONArray().apply { bookmarks.all().forEach { item ->
            put(JSONObject().put("id", item.id).put("url", item.url).put("title", item.title)
                .put("folder", item.folder).put("createdAt", item.createdAt))
        } }
        val historyJson = JSONArray().apply { history.recent(2_000).forEach { item ->
            put(JSONObject().put("url", item.url).put("title", item.title)
                .put("engine", item.engine.name).put("visitedAt", item.visitedAt))
        } }
        val tabJson = JSONArray().apply { tabs.restore().forEach { tab ->
            if (tab.mode == TabMode.NORMAL && isHttpOrHome(tab.url)) put(JSONObject()
                .put("id", tab.id).put("url", tab.url).put("title", tab.title)
                .put("engine", tab.engine.name).put("engineOverride", tab.engineOverride).put("lastAccessedAt", tab.lastAccessedAt)
                .put("groupName", tab.groupName).put("workspace", tab.workspace))
        } }
        val current = settings.read()
        return JSONObject().put("version", BROWSER_VERSION)
            .put("bookmarks", bookmarkJson).put("history", historyJson)
            .put("tabs", tabJson).put("activeTabId", tabs.restoreActiveId())
            .put("settings", JSONObject().put("homePage", current.homePage)
                .put("homePageTheme", current.homePageTheme.name)
                .put("searchProvider", current.searchProvider.name).put("darkMode", current.darkMode)
                .put("dataSaver", current.dataSaver).put("trackingProtection", current.trackingProtection)
                .put("clearCookiesOnExit", current.clearCookiesOnExit)
                .put("secureDnsEnabled", current.secureDnsEnabled).put("secureDnsUrl", current.secureDnsUrl)
                .put("globalPrivacyControl", current.globalPrivacyControl)
                .put("fingerprintingProtection", current.fingerprintingProtection).put("secureDnsStrict", current.secureDnsStrict)).toString()
    }

    fun exportVaultSnapshot(): String {
        check(vault.isUnlocked()) { "Unlock the password vault before syncing" }
        val items = JSONArray().apply { vault.all().forEach { item ->
            put(JSONObject().put("id", item.id).put("origin", item.origin)
                .put("username", item.username).put("password", item.password).put("createdAt", item.createdAt))
        } }
        return JSONObject().put("version", VAULT_VERSION).put("credentials", items).toString()
    }

    fun validateBrowserSnapshot(raw: String) {
        val root = JSONObject(raw)
        require(root.getInt("version") == BROWSER_VERSION) { "Unsupported browser sync version" }
        require((root.optJSONArray("bookmarks")?.length() ?: 0) <= 5_000) { "Too many bookmarks in cloud snapshot" }
        require((root.optJSONArray("history")?.length() ?: 0) <= 2_000) { "Too much history in cloud snapshot" }
        require((root.optJSONArray("tabs")?.length() ?: 0) <= 50) { "Too many tabs in cloud snapshot" }
        root.optJSONArray("bookmarks")?.let { array -> for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            require(isHttp(item.optString("url"))) { "Cloud snapshot contains an invalid bookmark URL" }
        } }
        root.optJSONArray("history")?.let { array -> for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            require(isHttp(item.optString("url"))) { "Cloud snapshot contains an invalid history URL" }
        } }
        root.optJSONArray("tabs")?.let { array -> for (i in 0 until array.length()) {
            val url = array.getJSONObject(i).optString("url")
            require(url == "nova://home" || isHttp(url)) { "Cloud snapshot contains an invalid tab URL" }
        } }
    }

    fun validateVaultSnapshot(raw: String) {
        val root = JSONObject(raw)
        require(root.getInt("version") == VAULT_VERSION) { "Unsupported password vault sync version" }
        val array = root.optJSONArray("credentials") ?: JSONArray()
        require(array.length() <= 500) { "Too many credentials in cloud snapshot" }
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            require(VaultOrigin.normalize(item.optString("origin")) != null) { "Cloud vault contains an invalid site origin" }
            require(item.optString("username").isNotBlank()) { "Cloud vault contains an empty username" }
            require(item.optString("password").isNotEmpty() && item.optString("password").length <= 4096) { "Cloud vault contains an invalid password entry" }
        }
    }

    fun importBrowserSnapshot(raw: String) = synchronized(BROWSER_STATE_LOCK) {
        validateBrowserSnapshot(raw)
        val previous = exportBrowserSnapshot()
        try {
            applyBrowserSnapshot(raw)
        } catch (error: Throwable) {
            runCatching { applyBrowserSnapshot(previous) }.onFailure(error::addSuppressed)
            throw error
        }
    }

    /** Restores browser state and the password vault as one rollback-protected operation. */
    fun importSnapshots(browserRaw: String, vaultRaw: String) = synchronized(BROWSER_STATE_LOCK) {
        check(vault.isUnlocked()) { "Unlock the password vault before restoring synced passwords" }
        validateBrowserSnapshot(browserRaw)
        validateVaultSnapshot(vaultRaw)
        val previousBrowser = exportBrowserSnapshot()
        val previousVault = exportVaultSnapshot()
        try {
            applyBrowserSnapshot(browserRaw)
            importVaultSnapshot(vaultRaw)
        } catch (error: Throwable) {
            runCatching { applyBrowserSnapshot(previousBrowser) }.onFailure(error::addSuppressed)
            runCatching { importVaultSnapshot(previousVault) }.onFailure(error::addSuppressed)
            throw error
        }
    }

    private fun applyBrowserSnapshot(raw: String) {
        val root = JSONObject(raw)
        require(root.getInt("version") == BROWSER_VERSION) { "Unsupported browser sync version" }
        val bookmarkItems = mutableListOf<Bookmark>()
        val bookmarkArray = root.optJSONArray("bookmarks") ?: JSONArray()
        require(bookmarkArray.length() <= 5_000) { "Too many bookmarks in cloud snapshot" }
        for (i in 0 until bookmarkArray.length()) {
            val item = bookmarkArray.getJSONObject(i); val url = item.optString("url")
            if (isHttp(url)) bookmarkItems += Bookmark(item.optString("id", UUID.randomUUID().toString()), url,
                item.optString("title", url), item.optString("folder", "Bookmarks"), item.optLong("createdAt"))
        }
        val historyItems = mutableListOf<NavigationRecord>()
        val historyArray = root.optJSONArray("history") ?: JSONArray()
        require(historyArray.length() <= 2_000) { "Too much history in cloud snapshot" }
        for (i in 0 until historyArray.length()) {
            val item = historyArray.getJSONObject(i); val url = item.optString("url")
            if (isHttp(url)) historyItems += NavigationRecord(url, item.optString("title", url),
                runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }.getOrDefault(EngineType.GECKO),
                item.optLong("visitedAt"))
        }
        val tabItems = mutableListOf<BrowserTab>()
        val tabArray = root.optJSONArray("tabs") ?: JSONArray()
        require(tabArray.length() <= 50) { "Too many tabs in cloud snapshot" }
        for (i in 0 until tabArray.length()) {
            val item = tabArray.getJSONObject(i); val url = item.optString("url")
            if (isHttp(url) || url == "nova://home") tabItems += BrowserTab(
                id = item.optString("id").ifBlank { UUID.randomUUID().toString() }, url = url,
                title = item.optString("title", "New tab"),
                engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }.getOrDefault(EngineType.GECKO),
                mode = TabMode.NORMAL, lastAccessedAt = item.optLong("lastAccessedAt"),
                groupName = item.optString("groupName").takeIf { it.isNotBlank() },
                workspace = item.optString("workspace", "Default"), engineOverride = item.optBoolean("engineOverride", false))
        }
        val prefs = root.optJSONObject("settings") ?: JSONObject()
        val home = prefs.optString("homePage", "nova://home").takeIf { it == "nova://home" || isHttp(it) } ?: "nova://home"
        // VPN routing is device-local: a snapshot from another device must never
        // silently turn this device's 1VPN route off or on.
        val localOneVpnEnabled = settings.read().oneVpnEnabled
        val nextSettings = BrowserSettings(
            homePage = home,
            homePageTheme = HomePageTheme.from(prefs.optString("homePageTheme", HomePageTheme.KALI_DRAGON.name)),
            searchProvider = runCatching { SearchProvider.valueOf(prefs.optString("searchProvider", "GOOGLE")) }.getOrDefault(SearchProvider.GOOGLE),
            darkMode = prefs.optBoolean("darkMode", true), dataSaver = prefs.optBoolean("dataSaver", false),
            trackingProtection = prefs.optBoolean("trackingProtection", true), clearCookiesOnExit = prefs.optBoolean("clearCookiesOnExit", false),
            secureDnsEnabled = prefs.optBoolean("secureDnsEnabled", false),
            secureDnsUrl = prefs.optString("secureDnsUrl", DEFAULT_SECURE_DNS_URL).takeIf { isHttps(it) } ?: DEFAULT_SECURE_DNS_URL,
            globalPrivacyControl = prefs.optBoolean("globalPrivacyControl", true),
            fingerprintingProtection = prefs.optBoolean("fingerprintingProtection", false),
            secureDnsStrict = prefs.optBoolean("secureDnsStrict", false),
            oneVpnEnabled = BrowserSyncLocalSettingsPolicy.oneVpnEnabled(localOneVpnEnabled))
        bookmarks.replaceAll(bookmarkItems)
        history.replaceAll(historyItems)
        settings.update { nextSettings }
        tabs.replaceAll(tabItems, root.optString("activeTabId").takeIf { it.isNotBlank() })
    }

    fun importVaultSnapshot(raw: String) {
        check(vault.isUnlocked()) { "Unlock the password vault before restoring synced passwords" }
        validateVaultSnapshot(raw)
        val root = JSONObject(raw)
        require(root.getInt("version") == VAULT_VERSION) { "Unsupported password vault sync version" }
        val array = root.optJSONArray("credentials") ?: JSONArray()
        require(array.length() <= 500) { "Too many credentials in cloud snapshot" }
        val items = buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                add(VaultCredential(item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    item.optString("origin"), item.optString("username"), item.optString("password"), item.optLong("createdAt")))
            }
        }
        vault.replaceAll(items)
    }

    private fun isHttp(url: String): Boolean = NavigationHistoryPolicy.normalizeUrl(url) != null
    private fun isHttpOrHome(url: String) = url == "nova://home" || isHttp(url)
    private fun isHttps(url: String): Boolean = runCatching { URI(url).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)

    private companion object {
        const val BROWSER_VERSION = 1
        const val VAULT_VERSION = 1
    }
}
