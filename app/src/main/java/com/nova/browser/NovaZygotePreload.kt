package com.nova.browser

import android.app.ZygotePreload
import android.content.pm.ApplicationInfo

/**
 * GeckoView and Cefrium both request an Application Zygote preload class.
 * Android permits one application-level class, so dispatch both vendor preload
 * hooks from the single class named in the merged manifest.
 */
@Suppress("unused")
class NovaZygotePreload : ZygotePreload {
    override fun doPreload(appInfo: ApplicationInfo) {
        org.mozilla.gecko.process.ZygotePreload().doPreload(appInfo)
        org.chromium.content_public.app.ZygotePreload().doPreload(appInfo)
    }
}
