package com.nova.browser.ai

/** Builds the user-facing confirmation summary for a browser-agent action. */
object BrowserAgentConfirmationFormatter {
    fun format(action: BrowserAgentAction, currentPageUrl: String): String = buildString {
        append("Current page: ").append(currentPageUrl.take(1_200)).append("\n")
        append("Action: ").append(action.type.name).append("\n")
        append(action.description.take(500))
        action.arguments.toSortedMap().forEach { (key, value) ->
            append("\n").append(key).append(": ").append(value.take(2_000))
        }
        if (action.type == BrowserAgentActionType.CLICK) {
            append("\n\nImportant: this click may run website code, including submitting data or changing your account. Review the exact target before allowing it.")
        }
        if (action.type == BrowserAgentActionType.SUBMIT_FORM) {
            append("\n\nImportant: submitting this form sends its entered values to the website and may create an account change, order, or other side effect. Review the form before allowing it.")
        }
        if (action.type == BrowserAgentActionType.DOWNLOAD_FILE) {
            append("\n\nImportant: Android Download Manager performs a direct GET request and may follow HTTP redirects. Verify the source and destination before allowing this download.")
        }
    }
}
