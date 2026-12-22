package com.nova.browser

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.ai.AiCredentialStore
import com.nova.browser.ai.AiImageGenerator
import com.nova.browser.ai.AiProvider
import com.nova.browser.ai.AiRequestCancellation
import com.nova.browser.data.NewsFeedRepository
import com.nova.browser.engine.TabMode
import java.net.URLEncoder

internal fun MainActivity.showReaderView() {
    if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) {
        Toast.makeText(this, "Open a webpage before using Reader view", Toast.LENGTH_SHORT).show()
        return
    }
    val sourceTabId = tabManager.activeTabId
    val dialogContent = TextView(this).apply {
        text = "Extracting readable page text…"
        textSize = 16f
        setTextColor(Color.WHITE)
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }
    val scroll = ScrollView(this).apply { addView(dialogContent) }
    val dialog = AlertDialog.Builder(this).setTitle("Reader view")
        .setView(scroll).setPositiveButton("Close", null).create()
    dialog.show()
    browser.extractPageText { extracted -> runOnUiThread {
        if (isFinishing || isDestroyed || tabManager.activeTabId != sourceTabId || !dialog.isShowing) return@runOnUiThread
        val clean = extracted?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        dialogContent.text = if (clean.isBlank()) {
            "Readable text is unavailable for this page or engine session. Try reloading the page and opening Reader view again."
        } else clean
    } }
}

internal fun MainActivity.confirmTranslateCurrentPage() {
    if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) return
    AlertDialog.Builder(this).setTitle("Translate this page?")
        .setMessage("Nova will open Google Translate with this page address. Google may fetch the page and receive its URL. Continue only if you are comfortable sharing it.")
        .setPositiveButton("Continue") { _, _ ->
            val target = "https://translate.google.com/translate?sl=auto&tl=en&u=" +
                java.net.URLEncoder.encode(currentUrl, "UTF-8")
            navigate(target)
        }.setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.shareCurrentPage() {
    val tab = tabManager.active() ?: return
    if (currentUrl == NOVA_HOME_URL || !(currentUrl.startsWith("https://") || currentUrl.startsWith("http://"))) {
        Toast.makeText(this, "Open a web page before sending it with Nova Flow", Toast.LENGTH_SHORT).show()
        return
    }
    val noteInput = EditText(this).apply { hint = "Add an optional note (not saved by Nova)"; minLines = 1; maxLines = 3 }
    val send = {
        val payload = runCatching { NovaFlowSharePolicy.payload(tab.title, currentUrl, noteInput.text.toString()) }
        payload.onSuccess { text ->
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, tab.title.take(160).ifBlank { "Shared from Nova" })
                putExtra(Intent.EXTRA_TEXT, text)
            }
            runCatching { startActivity(Intent.createChooser(intent, "Nova Flow · Send to another device")) }
                .onFailure { Toast.makeText(this, "No sharing app is available", Toast.LENGTH_SHORT).show() }
        }.onFailure { Toast.makeText(this, it.message ?: "Could not prepare the link", Toast.LENGTH_SHORT).show() }
    }
    val builder = AlertDialog.Builder(this).setTitle("Nova Flow")
        .setMessage("Send this page to another device or app using Android's sharing panel. Choose Quick Share or another trusted destination. Nova does not keep a Flow history; the link and optional note leave this device only after you choose a destination.")
        .setView(noteInput).setPositiveButton("Continue") { _, _ -> send() }.setNegativeButton("Cancel", null)
    if (tab.mode == TabMode.GUEST) {
        builder.setMessage("This sends the page link outside the Guest/Tor route. Continue only if you intend to share it. Nova does not keep a Flow history.")
    }
    builder.show()
}

internal fun MainActivity.showAiImageGenerator() {
    val tab = tabManager.active() ?: return
    if (tab.mode == TabMode.GUEST || settings.read().oneVpnEnabled) {
        Toast.makeText(this, "AI image requests use a direct OpenAI connection and are disabled on Guest/Tor and 1VPN routes.", Toast.LENGTH_LONG).show()
        return
    }
    val promptInput = EditText(this).apply {
        hint = "Describe the image you want Nova to create"
        minLines = 3; maxLines = 6
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
    }
    AlertDialog.Builder(this).setTitle("Nova AI image generation")
        .setMessage("Uses your saved ChatGPT/OpenAI API key and the gpt-image-1 model. Image prompts are sent directly to OpenAI and are not saved in Nova chat history. Provider charges may apply.")
        .setView(promptInput)
        .setPositiveButton("Generate") { _, _ ->
            val prompt = promptInput.text.toString().trim().take(4_000)
            if (prompt.isBlank()) { Toast.makeText(this, "Describe the image first", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
            val credentials = AiCredentialStore(this)
            val key = credentials.getKey(AiProvider.CHATGPT)
            if (key == null) { showAiKeyPrompt(AiProvider.CHATGPT); return@setPositiveButton }
            activeAiImageRequest?.cancel()
            val cancellation = AiRequestCancellation()
            activeAiImageRequest = cancellation
            status.text = "Nova · Generating image…"
            try {
                aiImageExecutor.execute {
                    val result = runCatching { AiImageGenerator.generate(key, prompt, cancellation) }
                    key.fill('\u0000')
                    runOnUiThread {
                        if (activeAiImageRequest === cancellation) activeAiImageRequest = null
                        if (!cancellation.isCancelled && !isFinishing && !isDestroyed) {
                            result.onSuccess { bytes ->
                                runCatching { saveGeneratedImage(bytes) }
                                    .onFailure { Toast.makeText(this, it.message ?: "Could not save the generated image", Toast.LENGTH_LONG).show() }
                            }.onFailure { Toast.makeText(this, it.message ?: "Image generation failed", Toast.LENGTH_LONG).show() }
                        }
                        status.text = "Nova · Ready"
                    }
                }
            } catch (error: Exception) {
                key.fill('\u0000'); activeAiImageRequest = null
                Toast.makeText(this, error.message ?: "Could not start image generation", Toast.LENGTH_LONG).show()
            }
        }.setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.saveGeneratedImage(bytes: ByteArray) {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Nova-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Nova")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IllegalStateException("Android could not create the image file")
    try {
        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw IllegalStateException("Android could not write the image file")
        contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        Toast.makeText(this, "Image saved to Pictures/Nova", Toast.LENGTH_LONG).show()
        val viewIntent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(viewIntent, "Open generated image")) }
    } catch (error: Exception) {
        contentResolver.delete(uri, null, null)
        throw error
    }
}

internal fun MainActivity.showNewsFeed() {
    val tab = tabManager.active() ?: return
    if (tab.mode == TabMode.GUEST || settings.read().oneVpnEnabled) {
        Toast.makeText(this, "News feeds use a direct connection and are disabled on Guest/Tor and 1VPN routes.", Toast.LENGTH_LONG).show()
        return
    }
    val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
    val feedSpinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@showNewsFeed, android.R.layout.simple_spinner_dropdown_item, NewsFeedRepository.Feed.values().map { it.label })
    }
    val refresh = Button(this).apply { text = "Refresh feed"; isAllCaps = false }
    val message = TextView(this).apply { text = "News is loaded only when you open or refresh this panel. Headlines are provided by Google News RSS."; setTextColor(Color.LTGRAY); textSize = 12f }
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(this).apply { addView(list) }
    panel.addView(feedSpinner); panel.addView(refresh); panel.addView(message)
    panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
    val dialog = AlertDialog.Builder(this).setTitle("Nova · News & sports").setView(panel).setNegativeButton("Close", null).create()
    fun loadFeed() {
        val feed = NewsFeedRepository.Feed.values().getOrElse(feedSpinner.selectedItemPosition) { NewsFeedRepository.Feed.INDIA }
        refresh.isEnabled = false; message.text = "Loading ${feed.label}…"; list.removeAllViews()
        newsExecutor.execute {
            val result = runCatching { NewsFeedRepository.fetch(feed) }
            runOnUiThread {
                if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                refresh.isEnabled = true
                result.onSuccess { stories ->
                    message.text = if (stories.isEmpty()) "No headlines were returned. Try refreshing later." else "${stories.size} headlines · Tap one to open it"
                    stories.forEach { story ->
                        val item = TextView(this).apply {
                            text = "${story.title}\n${story.source.ifBlank { "News source" }} · ${story.published}"
                            textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(8), dp(12), dp(8), dp(12))
                            setOnClickListener { navigate(story.url); dialog.dismiss() }
                        }
                        list.addView(item)
                        val divider = View(this).apply { setBackgroundColor(Color.DKGRAY) }
                        list.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
                    }
                }.onFailure { message.text = "Could not load this feed: ${it.message ?: "network error"}" }
            }
        }
    }
    refresh.setOnClickListener { loadFeed() }
    var skipInitialFeedSelection = true
    feedSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (skipInitialFeedSelection) skipInitialFeedSelection = false else loadFeed()
        }
    }
    dialog.show()
    loadFeed()
}
