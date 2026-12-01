package com.nova.browser

/** Text payload for the Android Sharesheet; Nova does not retain a Flow history. */
object NovaFlowSharePolicy {
    fun payload(title: String, url: String, note: String = ""): String {
        val safeUrl = url.trim().takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: throw IllegalArgumentException("Only web links can be shared")
        val safeTitle = title.trim().take(240)
        val safeNote = note.trim().take(500)
        return buildString {
            if (safeTitle.isNotBlank()) append(safeTitle).append('\\n')
            append(safeUrl)
            if (safeNote.isNotBlank()) append("\\n\\n").append(safeNote)
        }
    }
}
