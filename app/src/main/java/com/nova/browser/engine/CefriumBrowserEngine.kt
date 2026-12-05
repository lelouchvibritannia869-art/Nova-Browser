package com.nova.browser.engine

import android.app.Activity
import android.content.Intent
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ValueCallback
import com.cefrium.Cefrium
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumDownloadClient
import com.cefrium.CefriumResourceInterceptor
import com.cefrium.CefriumContentRequest
import com.cefrium.CefriumContentResponse
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumSecureDnsMode
import com.cefrium.CefriumProfile
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.OfflineCapturedResource
import com.nova.browser.data.OfflineSnapshotRecord
import com.nova.browser.data.OfflineSnapshotPolicy
import com.nova.browser.data.OfflineSnapshotRepository
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLConnection
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private object CefriumProxyFailureRegistry {
    private val callbacks = java.util.IdentityHashMap<CefriumBrowser, (Int, Boolean) -> Unit>()

    fun register(browser: CefriumBrowser, callback: (Int, Boolean) -> Unit) {
        synchronized(callbacks) { callbacks[browser] = callback }
    }

    fun unregister(browser: CefriumBrowser) {
        synchronized(callbacks) { callbacks.remove(browser) }
    }

    fun dispatch(browser: CefriumBrowser, error: Int, mainFrame: Boolean) {
        val callback = synchronized(callbacks) { callbacks[browser] }
        callback?.invoke(error, mainFrame)
    }
}

@Suppress("DEPRECATION")
class CefriumBrowserEngine(
    activity: Activity,
    val networkRoute: BrowserNetworkRoute = BrowserNetworkRoute.DIRECT
) : BrowserEngine {
    private val browser: CefriumBrowser
    private val profile: CefriumProfile
    @Volatile private var activeVpnHost: String? = null
    @Volatile private var activeVpnGeneration: Long = 0L
    @Volatile private var protectedRouteFailed = false
    private val vpnEngineId = UUID.randomUUID().toString()
    var onProxyFailure: ((Int) -> Unit)? = null
    private val browserContext = activity.applicationContext
    override val view: View get() = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    override var onInternalNavigation: ((String) -> Boolean)? = null
    var onExternalDownloadCompleted: ((String, String, String) -> Unit)? = null
    var onDownloadFailed: ((String) -> Unit)? = null
    var onMediaPlaybackChanged: ((Boolean) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val offlineSnapshots = OfflineSnapshotRepository(activity.applicationContext)
    @Volatile private var dataSaverEnabled = false
    @Volatile private var offlineSnapshotId: String? = null
    @Volatile private var currentPageUrl = ""
    private val currentPageBytes = AtomicLong(0L)
    private val currentPageBlockedRequests = AtomicInteger(0)
    private val resourceOwners = ConcurrentHashMap<String, String>()
    @Volatile private var captureState: CaptureState? = null
