package com.nova.browser

import android.content.Context
import com.nova.browser.data.VaultOrigin
import com.nova.browser.engine.TabMode
import java.net.URI

/** Android Autofill exposes a hostname but not its scheme; require the active HTTPS Normal-tab origin. */
internal object AutofillPageContextPolicy {
    const val MAX_CONTEXT_AGE_MS = 5 * 60 * 1000L

    fun trustedOrigin(activeUrl: String?, mode: TabMode, webDomain: String?,
                     recordedAtMillis: Long, nowMillis: Long): String? {
        if (mode != TabMode.NORMAL || recordedAtMillis <= 0L || nowMillis < recordedAtMillis ||
            nowMillis - recordedAtMillis > MAX_CONTEXT_AGE_MS) return null
        val activeOrigin = VaultOrigin.normalize(activeUrl ?: return null) ?: return null
        val domain = webDomain?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val requestedOrigin = VaultOrigin.normalize("https://$domain") ?: return null
        val activeUri = URI(activeOrigin)
        val requestedUri = URI(requestedOrigin)
        if (!(activeUri.host ?: return null).equals(requestedUri.host ?: return null, true)) return null
        val activePort = activeUri.port.takeIf { it >= 0 } ?: 443
        val requestedPort = requestedUri.port.takeIf { it >= 0 } ?: 443
        if (activePort != requestedPort) return null
        return activeOrigin
    }
}

object AutofillPageContext {
    private const val PREFS = "nova_autofill_page_context"
    private const val ORIGIN = "active_https_origin"
    private const val UPDATED = "updated_at"
    private const val THROTTLE_MS = 30_000L

    fun update(context: Context, url: String, mode: TabMode, allow: Boolean = true) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val origin = if (allow && mode == TabMode.NORMAL) VaultOrigin.normalize(url) else null
        if (origin == null) { clear(context); return }
        val now = System.currentTimeMillis()
        if (prefs.getString(ORIGIN, null) == origin && now - prefs.getLong(UPDATED, 0L) < THROTTLE_MS) return
        prefs.edit().putString(ORIGIN, origin).putLong(UPDATED, now).apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(ORIGIN).remove(UPDATED).apply()
    }

    fun resolve(context: Context, webDomain: String, nowMillis: Long = System.currentTimeMillis()): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AutofillPageContextPolicy.trustedOrigin(
            prefs.getString(ORIGIN, null), TabMode.NORMAL, webDomain, prefs.getLong(UPDATED, 0L), nowMillis
        )
    }
}
