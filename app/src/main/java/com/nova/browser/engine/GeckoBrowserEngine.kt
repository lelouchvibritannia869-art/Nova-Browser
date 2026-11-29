package com.nova.browser.engine

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

class GeckoBrowserEngine(context: Context) : BrowserEngine {
    private val runtime = GeckoRuntime.getDefault(context.applicationContext)
    private val session = GeckoSession()
    override val view = GeckoView(context)
    override val type = EngineType.GECKO

    init {
        session.open(runtime)
        view.setSession(session)
    }

    override fun loadUrl(url: String) = session.loadUri(url)
    override fun goBack() = session.goBack()
    override fun goForward() = session.goForward()
    override fun reload() = session.reload()
    override fun close() {
        view.releaseSession()
        session.close()
    }
}
