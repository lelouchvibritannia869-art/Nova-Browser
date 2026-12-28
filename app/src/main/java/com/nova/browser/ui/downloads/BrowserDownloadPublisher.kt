package com.nova.browser.ui.downloads

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import com.nova.browser.data.DownloadRepository
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.util.concurrent.Executor

/** Publishes browser downloads into the user's Downloads/Nova collection. */
internal class BrowserDownloadPublisher(
    private val activity: Activity,
    private val downloads: DownloadRepository,
    private val executor: Executor
) {
    private val contentResolver get() = activity.contentResolver
    private fun runOnUiThread(action: () -> Unit) = activity.runOnUiThread { action() }

    fun saveCefriumDownload(sourceUrl: String, title: String, sourcePath: String) {
        executor.execute {
            val source = File(sourcePath)
            if (!source.isFile) {
                runOnUiThread { Toast.makeText(activity, "Cefrium download file was not found", Toast.LENGTH_LONG).show() }
                return@execute
            }
            val fileName = title.ifBlank { source.name }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .take(120).ifBlank { "nova-download" }
            val mime = java.net.URLConnection.guessContentTypeFromName(fileName) ?: "application/octet-stream"
            var destination: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                destination = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Unable to create Downloads entry")
                val output = contentResolver.openOutputStream(destination!!) ?: error("Unable to open Downloads entry")
                source.inputStream().use { input -> output.use { input.copyTo(it) } }
                contentResolver.update(destination!!, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                downloads.recordCompleted(sourceUrl, fileName, destination.toString())
                source.delete()
                runOnUiThread { Toast.makeText(activity, "Saved to Downloads/Nova", Toast.LENGTH_LONG).show() }
            } catch (error: Exception) {
                destination?.let { runCatching { contentResolver.delete(it, null, null) } }
                runOnUiThread {
                    Toast.makeText(activity, "Downloaded, but could not publish to Downloads: " + (error.message ?: "storage error"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun saveExternalResponse(response: WebResponse) {
        val sourceUrl = response.uri
        val headers = response.headers
        val disposition = headers.entries.firstOrNull { it.key.equals("Content-Disposition", true) }?.value.orEmpty()
        val suggested = disposition.substringAfter("filename=", "").substringBefore(';').trim().trim('"')
            .ifBlank { sourceUrl.substringAfterLast('/').substringBefore('?').ifBlank { "nova-download" } }
        val fileName = suggested.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { "nova-download" }
        val mime = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val body = response.body
        confirmDownload(fileName, onApprove = {
            val stream = body ?: run {
                downloads.enqueue(sourceUrl, fileName)
                return@confirmDownload
            }
            executor.execute {
            var destination: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                destination = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Unable to create Downloads entry")
                val output = contentResolver.openOutputStream(destination!!) ?: error("Unable to open Downloads entry")
                output.use { outputStream -> stream.copyTo(outputStream) }
                contentResolver.update(destination!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                downloads.recordCompleted(sourceUrl, fileName, destination.toString())
                runOnUiThread { Toast.makeText(activity, "Saved to Downloads/Nova", Toast.LENGTH_LONG).show() }
            } catch (error: Exception) {
                destination?.let { runCatching { contentResolver.delete(it, null, null) } }
                runOnUiThread { Toast.makeText(activity, "Download failed: ${error.message ?: "storage error"}", Toast.LENGTH_LONG).show() }
            } finally {
                runCatching { stream.close() }
            }
        }
        }, onCancel = { runCatching { body?.close() } })
    }

    private fun confirmDownload(fileName: String, onApprove: () -> Unit, onCancel: () -> Unit) {
        runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) {
                onCancel()
            } else {
                AlertDialog.Builder(activity)
                    .setTitle("Download file?")
                    .setMessage("Save $fileName to Downloads/Nova?")
                    .setPositiveButton("Download") { _, _ -> onApprove() }
                    .setNegativeButton("Cancel") { _, _ -> onCancel() }
                    .setOnCancelListener { onCancel() }
                    .show()
            }
        }
    }

}
