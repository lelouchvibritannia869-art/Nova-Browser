package com.nova.browser.ai

import android.widget.Button
import android.widget.Toast
import com.nova.browser.MainActivity

/** Owns the assistant's explicit cancel-task control and its UI feedback. */
internal class AiAssistantTaskControls(
    private val host: MainActivity,
    private val taskState: AiAssistantTaskState,
    private val cancelChatRequest: () -> Unit
) {
    fun bindCancelButton(button: Button) {
        button.setOnClickListener {
            if (taskState.activeAgentRuntime != null) taskState.cancelActiveAgent()
            else cancelChatRequest()
            Toast.makeText(host, "Cancelling the AI request…", Toast.LENGTH_SHORT).show()
        }
    }
}
