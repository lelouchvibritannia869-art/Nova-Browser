package com.nova.browser.engine
enum class BrowserPageActionType { CLICK, TYPE_TEXT, SCROLL, SCROLL_TO_ELEMENT, SUBMIT_FORM }
data class BrowserPageAction(
    val type: BrowserPageActionType, val selector: String? = null, val targetText: String? = null,
    val fieldLabel: String? = null, val text: String? = null, val direction: String? = null, val pixels: Int = 500
) {
    fun normalized(): BrowserPageAction = copy(selector = selector?.takeIf { it.isNotBlank() })
}
data class BrowserPageActionResult(val succeeded: Boolean, val message: String, val details: Map<String, String> = emptyMap())
object BrowserPageActionValidator {
    fun validate(action: BrowserPageAction): String? {
        val normalizedAction = action.normalized()
        fun present(value: String?) = !value.isNullOrBlank()
        return when (normalizedAction.type) {
            BrowserPageActionType.CLICK -> {
                val selector = present(normalizedAction.selector); val label = present(normalizedAction.targetText)
                when {
                    selector == label -> "Provide exactly one CSS selector or visible target text."
                    selector && normalizedAction.selector!!.length > 200 -> "The selector is too long."
                    label && normalizedAction.targetText!!.length > 160 -> "The target text is too long."
                    else -> null
                }
            }
            BrowserPageActionType.TYPE_TEXT -> {
                val selector = present(normalizedAction.selector); val label = present(normalizedAction.fieldLabel)
                when {
                    selector == label -> "Provide exactly one CSS selector or visible field label."
                    selector && normalizedAction.selector!!.length > 200 -> "The selector is too long."
                    label && normalizedAction.fieldLabel!!.length > 160 -> "The field label is too long."
                    normalizedAction.text == null || normalizedAction.text.length > 2_000 -> "Text must contain no more than 2,000 characters."
                    else -> null
                }
            }
            BrowserPageActionType.SCROLL -> when {
                normalizedAction.direction !in setOf("up", "down", "top", "bottom") -> "Scroll direction must be up, down, top or bottom."
                normalizedAction.pixels !in 100..1_200 -> "Scroll distance must be between 100 and 1,200 pixels."
                else -> null
            }
            BrowserPageActionType.SCROLL_TO_ELEMENT -> {
                val selector = present(normalizedAction.selector); val label = present(normalizedAction.targetText)
                when {
                    selector == label -> "Provide exactly one CSS selector or visible target text."
                    selector && normalizedAction.selector!!.length > 200 -> "The selector is too long."
                    label && normalizedAction.targetText!!.length > 160 -> "The target text is too long."
                    else -> null
                }
            }
            BrowserPageActionType.SUBMIT_FORM ->
                if (!present(normalizedAction.selector) || normalizedAction.selector!!.length > 200) "Submitting a form requires a valid form selector." else null
        }
    }
}
