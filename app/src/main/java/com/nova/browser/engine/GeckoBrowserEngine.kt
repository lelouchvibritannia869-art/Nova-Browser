package com.nova.browser.engine

import android.content.Context
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

class GeckoBrowserEngine(context: Context) : BrowserEngine {
    private val runtime = GeckoRuntime.getDefault(context.applicationContext)
    private val session = GeckoSession()
    override val view = GeckoView(context)
    override val type = EngineType.GECKO

    private var lastUrl: String? = null
    var onExternalResponse: ((WebResponse) -> Unit)? = null
    var onPageError: ((String?) -> Unit)? = null
    var onPageStarted: ((String) -> Unit)? = null
    var onFilePrompt: ((FilePrompt) -> GeckoResult<PromptResponse>?)? = null
    var onCrashRecovered: (() -> Unit)? = null

    init {
        session.open(runtime)
        view.setSession(session)
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val handler = onExternalResponse
                if (handler != null) handler(response) else response.body?.close()
            }

            override fun onCrash(session: GeckoSession) {
                runCatching {
                    session.open(runtime)
                    view.setSession(session)
                    lastUrl?.let { session.loadUri(it) }
                    onCrashRecovered?.invoke()
                }.onFailure { onPageError?.invoke(lastUrl) }
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                lastUrl = url
                onPageStarted?.invoke(url)
            }
        }
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String>? {
                onPageError?.invoke(uri)
                return GeckoResult.fromValue("about:blank")
            }
        }
        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onFilePrompt(
                session: GeckoSession,
                prompt: FilePrompt
            ): GeckoResult<PromptResponse>? {
                return onFilePrompt?.invoke(prompt)
                    ?: GeckoResult.fromValue(prompt.dismiss())
            }
        }
    }

    override fun loadUrl(url: String) {
        lastUrl = url
        session.loadUri(url)
    }

    override fun goBack() = session.goBack()
    override fun goForward() = session.goForward()
    override fun reload() = session.reload()

    fun setDesktopMode(enabled: Boolean) {
        session.settings.setUserAgentMode(
            if (enabled) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        )
        session.settings.setViewportMode(
            if (enabled) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
            else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        )
        session.reload()
    }

    override fun close() {
        view.releaseSession()
        session.close()
    }
}
