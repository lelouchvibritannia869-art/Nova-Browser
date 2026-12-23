package com.nova.browser.ai

/** UI-independent provider selection state for the AI assistant. */
internal class AiProviderSelectionState(initialProvider: AiProvider) {
    var selectedProvider: AiProvider = initialProvider
        private set
    var autoModel: Boolean = true
        private set

    fun useAutomatic(provider: AiProvider) {
        selectedProvider = provider
        autoModel = true
    }

    fun select(provider: AiProvider) {
        selectedProvider = provider
        autoModel = false
    }
}
