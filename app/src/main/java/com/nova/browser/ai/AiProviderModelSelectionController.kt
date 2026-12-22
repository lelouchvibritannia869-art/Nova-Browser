package com.nova.browser.ai

import android.app.AlertDialog
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.MainActivity
import com.nova.browser.engine.TabMode
import java.util.concurrent.Executor

/** Owns provider/model selection dialogs and asynchronous provider model discovery. */
internal class AiProviderModelSelectionController(
    private val host: MainActivity,
    private val tabMode: TabMode,
    private val providerSettings: AiProviderSettings,
    private val credentials: AiCredentialStore,
    private val providers: List<AiProvider>,
    private val providerSpinner: Spinner,
    private val modelInput: EditText,
    private val aiExecutor: Executor,
    private val isDialogShowing: () -> Boolean,
    private val usageStatus: () -> TextView?,
    private val onKeyRequired: (AiProvider) -> Unit,
    private val onSelectionChanged: () -> Unit
) {
    private val state = AiProviderSelectionState(providerSettings.provider())
    val selectedProvider: AiProvider get() = state.selectedProvider
    val autoModel: Boolean get() = state.autoModel

    fun currentProvider(): AiProvider =
        providers.getOrElse(providerSpinner.selectedItemPosition) { state.selectedProvider }

    fun selectProvider(provider: AiProvider) {
        state.select(provider)
        onSelectionChanged()
    }

    fun showPicker(modelButton: TextView?) {
        val choices = arrayOf("Auto · ${providerSettings.provider().label}") +
            providers.map { "${it.label} · ${it.defaultModel}" }
        AlertDialog.Builder(host).setTitle("Choose a model")
            .setItems(choices) { _, index ->
                if (index == 0) {
                    state.useAutomatic(providerSettings.provider())
                } else {
                    state.select(providers[index - 1])
                    providerSettings.save(state.selectedProvider, providerSettings.model(state.selectedProvider))
                }
                providerSpinner.setSelection(providers.indexOf(state.selectedProvider).coerceAtLeast(0))
                modelInput.setText(providerSettings.model(state.selectedProvider))
                modelButton?.text = if (state.autoModel) "Auto" else state.selectedProvider.label
                onSelectionChanged()
            }
            .setNegativeButton("Edit model ID") { _, _ ->
                val edit = EditText(host).apply {
                    setText(providerSettings.model(state.selectedProvider))
                    hint = "Provider model ID"
                    isSingleLine = true
                }
                AlertDialog.Builder(host).setTitle("${state.selectedProvider.label} model")
                    .setView(edit)
                    .setPositiveButton("Save") { _, _ ->
                        providerSettings.save(state.selectedProvider, edit.text.toString())
                        modelInput.setText(providerSettings.model(state.selectedProvider))
                        onSelectionChanged()
                    }.setNegativeButton("Cancel", null).show()
            }.show()
    }

    fun discoverModels() {
        if (tabMode == TabMode.GUEST) {
            Toast.makeText(host, "Model discovery is blocked in Guest until provider requests use its verified Tor route.", Toast.LENGTH_LONG).show()
            return
        }
        val provider = currentProvider()
        val key = credentials.getKey(provider)
        if (key == null) {
            onKeyRequired(provider)
            return
        }
        usageStatus()?.apply {
            text = "Discovering ${provider.label} models…"
            visibility = android.view.View.VISIBLE
        }
        aiExecutor.execute {
            val result = runCatching { AiProviderModelDiscovery.discover(provider, key) }
            host.runOnUiThread {
                if (!isDialogShowing()) return@runOnUiThread
                result.onSuccess { models ->
                    usageStatus()?.visibility = android.view.View.GONE
                    AlertDialog.Builder(host).setTitle("${provider.label} models")
                        .setItems(models.toTypedArray()) { _, index ->
                            val model = models[index]
                            providerSettings.save(provider, model)
                            state.select(provider)
                            providerSpinner.setSelection(providers.indexOf(provider).coerceAtLeast(0))
                            modelInput.setText(model)
                        }.setNegativeButton("Close", null).show()
                }.onFailure {
                    usageStatus()?.apply {
                        text = it.message ?: "Model discovery failed."
                        visibility = android.view.View.VISIBLE
                    }
                }
            }
        }
    }
}
