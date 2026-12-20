package com.nova.browser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.nova.browser.data.BrowserSyncSignals

/** Owns the lifecycle of the broadcast that signals a completed browser sync. */
internal class BrowserSyncReceiver(
    private val context: Context,
    private val onSyncApplied: () -> Unit
) {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            onSyncApplied()
        }
    }
    private var registered = false

    fun start() {
        if (registered) return
        val filter = IntentFilter(BrowserSyncSignals.ACTION_BROWSER_SYNC_APPLIED)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }
}
