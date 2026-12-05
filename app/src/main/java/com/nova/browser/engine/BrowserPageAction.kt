package com.nova.browser.engine
enum class BrowserPageActionType { CLICK, TYPE_TEXT, SCROLL, SUBMIT_FORM }
data class BrowserPageAction(
    val type: BrowserPageActionType, val selector: String? = null, val targetText: String? = null,
    val fieldLabel: String? = null, val text: String? = null, val direction: String? = null, val pixels: Int = 500
)
data class BrowserPageActionResult(val succeeded: Boolean, val message: String, val details: Map<String, String> = emptyMap())
object BrowserPageActionValidator {
    fun validate(action: BrowserPageAction): String? {
        fun present(value: String?) = !value.isNullOrBlank()
        return when (action.type) {
            BrowserPageActionType.CLICK -> {
                val selector = present(action.selector); val label = present(action.targetText)
                when {
                    selector == label -> "Provide exactly one CSS selector or visible target text."
                    selector && action.selector!!.length > 200 -> "The selector is too long."
                    label && action.targetText!!.length > 160 -> "The target text is too long."
                    else -> null
                }
            }
            BrowserPageActionType.TYPE_TEXT -> {
                val selector = present(action.selector); val label = present(action.fieldLabel)
                when {
                    selector == label -> "Provide exactly one CSS selector or visible field label."
                    selector && action.selector!!.length > 200 -> "The selector is too long."
                    label && action.fieldLabel!!.length > 160 -> "The field label is too long."
                    action.text == null || action.text.length > 2_000 -> "Text must contain no more than 2,000 characters."
                    else -> null
                }
            }
            BrowserPageActionType.SCROLL -> when {
                action.direction !in setOf("up", "down") -> "Scroll direction must be up or down."
                action.pixels !in 100..1_200 -> "Scroll distance must be between 100 and 1,200 pixels."
                else -> null
            }
            BrowserPageActionType.SUBMIT_FORM ->
                if (!present(action.selector) || action.selector!!.length > 200) "Submitting a form requires a valid form selector." else null
        }
    }
}
