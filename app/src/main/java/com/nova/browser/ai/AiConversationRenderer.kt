package com.nova.browser.ai

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nova.browser.MainActivity

/** Renders the AI conversation transcript and empty-state suggestions. */
internal class AiConversationRenderer(
    private val host: MainActivity,
    private val transcript: LinearLayout,
    private val transcriptScroll: ScrollView,
    private val messageInput: EditText,
    private val messages: () -> List<AiMessage>,
    private val providerLabel: () -> String,
    private val providerModel: () -> String,
    private val darkMode: () -> Boolean,
    private val colors: () -> IntArray,
    private val createLabel: (String, Float, Int, Boolean) -> TextView,
    private val rounded: (Int, Int, Int) -> GradientDrawable
) {
    fun render() {
        transcript.removeAllViews()
        val currentMessages = messages()
        if (currentMessages.isEmpty()) {
            val welcome = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(host.dp(8), host.dp(30), host.dp(8), host.dp(24))
            }
            welcome.addView(createLabel("✦", 36f, colors()[6], true).apply { gravity = Gravity.CENTER })
            welcome.addView(createLabel("What can I help with?", 23f, colors()[3], true).apply {
                gravity = Gravity.CENTER
                setPadding(0, host.dp(8), 0, host.dp(4))
            })
            welcome.addView(createLabel("Ask anything, explore ideas, or build something.", 13f, colors()[4], false).apply { gravity = Gravity.CENTER })
            transcript.addView(welcome)
            val suggestions = listOf(
                "Brainstorm ideas" to "Explore possibilities",
                "Write something" to "Draft and improve text",
                "Write code" to "Build and debug projects",
                "Learn something" to "Understand new topics"
            )
            suggestions.chunked(2).forEach { pair ->
                val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEach { (title, subtitle) ->
                    val card = LinearLayout(host).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12))
                        background = rounded(colors()[1], 14, colors()[5])
                        addView(createLabel("✧  $title", 13f, colors()[3], true))
                        addView(createLabel(subtitle, 11f, colors()[4], false).apply { setPadding(0, host.dp(5), 0, 0) })
                        setOnClickListener {
                            messageInput.setText(title)
                            messageInput.setSelection(messageInput.text.length)
                            messageInput.requestFocus()
                        }
                    }
                    row.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(host.dp(3), host.dp(4), host.dp(3), host.dp(4))
                    })
                }
                transcript.addView(row)
            }
        } else {
            currentMessages.forEach { message ->
                val userMessage = message.role == "user"
                val bubble = TextView(host).apply {
                    text = message.content
                    textSize = 14f
                    setTextColor(colors()[3])
                    setPadding(host.dp(13), host.dp(10), host.dp(13), host.dp(10))
                    background = rounded(
                        if (userMessage) if (darkMode()) Color.rgb(59, 44, 89) else Color.rgb(233, 221, 251) else colors()[1],
                        16,
                        if (userMessage) 0 else colors()[5]
                    )
                }
                val line = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = if (userMessage) Gravity.END else Gravity.START
                    setPadding(0, host.dp(5), 0, host.dp(5))
                }
                if (!userMessage) {
                    line.addView(createLabel("Nova · ${providerLabel()} · ${providerModel()}", 11f, colors()[4], true)
                        .apply { setPadding(host.dp(3), 0, 0, host.dp(4)) })
                }
                line.addView(bubble, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { width = (host.resources.displayMetrics.widthPixels * 0.78f).toInt() })
                transcript.addView(line)
            }
        }
        transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
    }
}
