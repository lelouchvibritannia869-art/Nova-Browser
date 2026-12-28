package com.nova.browser.engine

import android.app.Activity
import android.app.AlertDialog
import android.os.Environment
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumDownloadClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Owns Cefrium download callbacks and keeps file handling out of the browser engine adapter. */
internal class CefriumDownloadCoordinator(
    private val activity: Activity,
    private val networkRoute: BrowserNetworkRoute,
    private val isShuttingDown: () -> Boolean,
    private val onCompleted: (String, String, String) -> Unit,
    private val onFailed: (String) -> Unit
) {
    private val completedDownloadIds = ConcurrentHashMap.newKeySet<Int>()

    fun attach(browser: CefriumBrowser) {
        browser.setDownloadClient(object : CefriumDownloadClient {
            override fun onBeforeDownload(
                browser: CefriumBrowser,
                item: CefriumBrowser.DownloadItem,
                callback: CefriumBrowser.BeforeDownloadCallback
            ) {
                if (!CefriumDownloadPolicy.isAllowed(networkRoute, isShuttingDown())) {
                    callback.cancel()
                    return
                }

                val base = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir
                val directory = File(base, "Nova").apply { mkdirs() }
                val safeName = CefriumDownloadPolicy.sanitizeFileName(item.suggestedName)
                val destination = File(directory, "${System.currentTimeMillis()}_$safeName").absolutePath
                val decided = java.util.concurrent.atomic.AtomicBoolean(false)
                val cancel = { if (decided.compareAndSet(false, true)) callback.cancel() }
                val allow = {
                    if (decided.compareAndSet(false, true)) {
                        if (isShuttingDown()) callback.cancel() else callback.allow(destination)
                    }
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed || isShuttingDown()) {
                        cancel()
                    } else {
                        AlertDialog.Builder(activity)
                            .setTitle("Download file?")
                            .setMessage("Save $safeName to Downloads/Nova?")
                            .setPositiveButton("Download") { _, _ -> allow() }
                            .setNegativeButton("Cancel") { _, _ -> cancel() }
                            .setOnCancelListener { cancel() }
                            .show()
                    }
                }
            }

            override fun onDownloadUpdated(browser: CefriumBrowser, item: CefriumBrowser.DownloadItem) {
                if (isShuttingDown()) return
                if (item.isComplete && completedDownloadIds.add(item.id)) {
                    val path = item.fullPath
                    if (!path.isNullOrBlank()) onCompleted(item.url.orEmpty(), item.suggestedName.orEmpty(), path)
                    else onFailed(item.url.orEmpty())
                } else if (item.isInterrupted || item.isCanceled) {
                    onFailed(item.url.orEmpty())
                }
            }
        })
    }
}

/** Pure download decisions shared by the coordinator and JVM tests. */
internal object CefriumDownloadPolicy {
    private const val DEFAULT_FILE_NAME = "nova-download"

    fun isAllowed(networkRoute: BrowserNetworkRoute, isShuttingDown: Boolean): Boolean =
        !isShuttingDown && networkRoute != BrowserNetworkRoute.TOR

    fun sanitizeFileName(suggestedName: String?): String =
        suggestedName.orEmpty()
            .ifBlank { DEFAULT_FILE_NAME }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(110)
            .ifBlank { DEFAULT_FILE_NAME }
}
