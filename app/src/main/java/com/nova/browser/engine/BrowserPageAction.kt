package com.nova.browser.engine

/** Native allow-list for actions that may be performed inside a loaded webpage. */
enum class BrowserPageActionType { CLICK, TYPE_TEXT, SCROLL, SUBMIT_FORM }

data class BrowserPageAction(
    val type: BrowserPageActionType,
    val selector: String? = null,
    val targetText: String? = null,
    val text: String? = null,
    val direction: String? = null,
    val pixels: Int = 500
)

data class BrowserPageActionResult(
    val succeeded: Boolean,
    val message: String,
    val details: Map<String, String> = emptyMap()
)

object BrowserPageActionValidator {
    fun validate(action: BrowserPageAction): String? {
        fun validSelector(value: String?) = !value.isNullOrBlank() && value.length <= 200
        return when (action.type) {
            BrowserPageActionType.CLICK -> when {
                validSelector(action.selector) == ( !action.targetText.isNullOrBlank() && action.targetText.length <= 160) ->
                    "Provide exactly one CSS selector or visible target text."
                !action.selector.isNullOrBlank() && action.selector.length > 200 -> "The selector is too long."
                !action.targetText.isNullOrBlank() && action.targetText.length > 160 -> "The target text is too long."
                else -> null
            }
            BrowserPageActionType.TYPE_TEXT -> when {
                !validSelector(action.selector) -> "Typing requires a valid CSS selector."
                action.text == null || action.text.length > 2_000 -> "Text must contain no more than 2,000 characters."
                else -> null
            }
            BrowserPageActionType.SCROLL -> when {
                action.direction !in setOf("up", "down") -> "Scroll direction must be up or down."
                action.pixels !in 100..1_200 -> "Scroll distance must be between 100 and 1,200 pixels."
                else -> null
            }
            BrowserPageActionType.SUBMIT_FORM ->
                if (!validSelector(action.selector)) "Submitting a form requires a valid form selector." else null
        }
    }
}
