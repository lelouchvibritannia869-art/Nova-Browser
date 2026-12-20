package com.nova.browser.ai

import org.json.JSONArray
import org.json.JSONObject

/** Strict parser for model-generated plans. Unknown actions and malformed values fail closed. */
internal object BrowserAgentPlanParser {
    const val MAX_STEPS = 12
    private const val MAX_ARGUMENTS = 12
    private const val MAX_ARGUMENT_KEY_LENGTH = 64
    private const val MAX_ARGUMENT_VALUE_LENGTH = 2_048
    private const val MAX_DESCRIPTION_LENGTH = 240

    fun parse(raw: String): BrowserAgentPlan {
        val jsonText = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        require(jsonText.isNotEmpty()) { "The AI planner returned an empty plan." }
        val root = JSONObject(jsonText)
        val summary = root.optString("summary", "").trim().take(300)
        require(summary.isNotEmpty()) { "The AI planner did not provide a task summary." }
        val clarification = root.optString("clarification", "").trim().take(500).takeIf { it.isNotEmpty() }
        val rawSteps = root.optJSONArray("steps") ?: JSONArray()
        require(rawSteps.length() <= MAX_STEPS) { "The plan contains too many actions." }

        val steps = (0 until rawSteps.length()).map { index ->
            val item = rawSteps.optJSONObject(index)
                ?: throw IllegalArgumentException("Plan action $index is invalid.")
            val actionName = item.optString("action", "").trim()
            val actionType = runCatching { BrowserAgentActionType.valueOf(actionName) }
                .getOrElse { throw IllegalArgumentException("The plan contains an unsupported action.") }
            val description = item.optString("description", "").trim().take(MAX_DESCRIPTION_LENGTH)
            require(description.isNotEmpty()) { "Every plan action needs a description." }

            val rawArguments = if (item.has("arguments")) {
                item.opt("arguments") as? JSONObject
                    ?: throw IllegalArgumentException("Plan arguments must be an object.")
            } else JSONObject()
            require(rawArguments.length() <= MAX_ARGUMENTS) { "A plan action contains too many arguments." }
            val arguments = linkedMapOf<String, String>()
            val keys = rawArguments.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                require(key.isNotBlank() && key.length <= MAX_ARGUMENT_KEY_LENGTH) { "A plan argument name is invalid." }
                val value = rawArguments.opt(key)
                require(value != null && value !== JSONObject.NULL && value !is JSONObject && value !is JSONArray) {
                    "Plan arguments must be simple values."
                }
                val text = value.toString()
                require(text.length <= MAX_ARGUMENT_VALUE_LENGTH) { "A plan argument is too large." }
                arguments[key] = text
            }
            BrowserAgentAction(type = actionType, description = description, arguments = arguments)
        }
        require(steps.isNotEmpty() || clarification != null) {
            "The AI planner returned no actions and no clarification request."
        }
        require(steps.dropLast(1).none { it.type == BrowserAgentActionType.SELECT_TAB || it.type == BrowserAgentActionType.DOWNLOAD_FILE }) {
            "Tab selection and downloads must be the final task action."
        }
        require(clarification == null || steps.isEmpty()) {
            "A clarification request cannot be mixed with executable actions."
        }
        return BrowserAgentPlan(summary, steps, clarification)
    }
}
