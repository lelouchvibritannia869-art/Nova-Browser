package com.nova.browser.ai

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/** Converts selected images and PDF pages into bounded AI image attachments. */
internal class AiAttachmentProcessor(
    private val contentResolver: ContentResolver,
    private val onError: (String) -> Unit
) {
    fun prepare(uris: List<Uri>): List<AiAttachment> {
        val output = mutableListOf<AiAttachment>()
        uris.take(8).forEach { uri -> runCatching {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.take(80)?.ifBlank { null } ?: "Attachment"
            val mime = contentResolver.getType(uri).orEmpty()
            if (mime == "application/pdf") {
                val fd = contentResolver.openFileDescriptor(uri, "r") ?: error("Could not open PDF.")
                fd.use { descriptor ->
                    require(descriptor.statSize < 0 || descriptor.statSize <= 20L * 1024 * 1024) { "PDF exceeds 20 MB." }
                    PdfRenderer(descriptor).use { pdf ->
                    for (index in 0 until minOf(pdf.pageCount, 8 - output.size)) pdf.openPage(index).use { page ->
                        val scale = minOf(1.5f, 1400f / maxOf(page.width, page.height).toFloat())
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); output += encodeAiBitmap(bitmap, "$name · page ${index + 1}")
                    }
                } }
            } else if (mime.startsWith("image/")) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image." }
                val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1800)
                val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: error("Could not read image.")
                output += encodeAiBitmap(bitmap, name)
            }
        }.onFailure { error -> onError(error.message ?: "Attachment failed") } }
        return output.take(8)
    }
    internal fun encodeAiBitmap(source: Bitmap, name: String): AiAttachment {
        val factor = minOf(1f, 1400f / maxOf(source.width, source.height).toFloat())
        val width = (source.width * factor).toInt().coerceAtLeast(1)
        val height = (source.height * factor).toInt().coerceAtLeast(1)
        val opaque = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val bytes = ByteArrayOutputStream().use { stream -> check(opaque.compress(Bitmap.CompressFormat.JPEG, 78, stream)); stream.toByteArray() }
        opaque.recycle()
        source.recycle()
        require(bytes.size <= 4 * 1024 * 1024) { "Compressed attachment exceeds 4 MB." }
        return AiAttachment("image/jpeg", Base64.encodeToString(bytes, Base64.NO_WRAP), name.take(100))
    }


}
