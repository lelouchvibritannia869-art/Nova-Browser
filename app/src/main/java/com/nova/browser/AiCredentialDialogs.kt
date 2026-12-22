package com.nova.browser

import android.app.AlertDialog
import android.widget.EditText
import android.widget.Toast
import com.nova.browser.ai.AiCredentialStore
import com.nova.browser.ai.AiProvider

/**
 * Activity-scoped UI for managing provider credentials.
 *
 * Credential persistence remains in [AiCredentialStore]; this file only owns
 * the dialogs so MainActivity does not need to carry their presentation code.
 */
internal fun MainActivity.showAiKeyManager() {
    val providers = AiProvider.values()
    AlertDialog.Builder(this).setTitle("Choose AI provider")
        .setItems(providers.map { it.label }.toTypedArray()) { _, index -> showAiKeyPrompt(providers[index]) }
        .setNegativeButton("Close", null).show()
}

internal fun MainActivity.showAiKeyPrompt(provider: AiProvider) {
    val input = EditText(this).apply {
        hint = "Paste \${provider.label} API key"
        isSingleLine = true
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    val store = AiCredentialStore(this)
    val exists = store.hasKey(provider)
    fun persistSecret(secret: CharArray) {
        try {
            runCatching { store.saveKey(provider, secret) }
                .onSuccess { Toast.makeText(this, "\${provider.label} key saved securely. It will be checked on your next request.", Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this, it.message ?: "Could not save API key", Toast.LENGTH_LONG).show() }
        } finally {
            secret.fill('\u0000')
        }
    }
    AlertDialog.Builder(this).setTitle("\${provider.label} API key")
        .setMessage(
            "Nova encrypts this key with Android Keystore on this device and sends it only to \${provider.label}. " +
                if (exists) "Your current key stays active unless you confirm replacement." else "Nova does not upload it to Nova servers."
        )
        .setView(input)
        .setPositiveButton(if (exists) "Replace key" else "Save key") { _, _ ->
            val secret = input.text.toString().trim().toCharArray()
            input.text.clear()
            if (exists) {
                AlertDialog.Builder(this)
                    .setTitle("Replace \${provider.label} key?")
                    .setMessage("The existing encrypted key will remain active unless you confirm. The new key is never displayed again.")
                    .setPositiveButton("Replace") { _, _ -> persistSecret(secret) }
                    .setNegativeButton("Keep current key") { _, _ -> secret.fill('\u0000') }
                    .setOnCancelListener { secret.fill('\u0000') }
                    .show()
            } else {
                persistSecret(secret)
            }
        }
        .setNeutralButton(if (exists) "Remove key" else "Cancel") { _, _ ->
            if (exists) {
                store.removeKey(provider)
                Toast.makeText(this, "\${provider.label} key removed", Toast.LENGTH_SHORT).show()
            }
        }
        .setNegativeButton("Close", null).show()
}
