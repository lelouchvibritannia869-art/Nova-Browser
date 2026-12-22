package com.nova.browser

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import com.nova.browser.data.PasswordGenerator
import com.nova.browser.data.VaultCredential

internal fun MainActivity.openPasswordVault() {
    val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    if (!keyguard.isDeviceSecure) {
        AlertDialog.Builder(this)
            .setTitle("Secure your password vault")
            .setMessage("Set a screen lock on this device before storing passwords in Nova.")
            .setPositiveButton("Open security settings") { _, _ ->
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
            }
            .setNegativeButton("Cancel", null)
            .show()
        return
    }
    val confirmation = runCatching {
        keyguard.createConfirmDeviceCredentialIntent("Unlock Nova password vault", "Confirm your device screen lock")
    }.getOrNull()
    if (confirmation == null) {
        Toast.makeText(this, "Device authentication is unavailable", Toast.LENGTH_LONG).show()
        return
    }
    vaultAuthLauncher.launch(confirmation)
}

internal fun MainActivity.showPasswordVaultContents() {
    passwordVault.unlock()
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(4))
    }
    val list = ListView(this)
    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val add = Button(this).apply {
        text = "Save login"
        isAllCaps = false
    }
    val autofill = Button(this).apply {
        text = "Enable autofill"
        isAllCaps = false
        setOnClickListener {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                    Uri.parse("package:$packageName")))
            }.onFailure {
                Toast.makeText(this@showPasswordVaultContents, "Autofill settings are unavailable", Toast.LENGTH_LONG).show()
            }
        }
    }
    actions.addView(add, LinearLayout.LayoutParams(0, dp(44), 1f))
    actions.addView(autofill, LinearLayout.LayoutParams(0, dp(44), 1f))
    box.addView(actions)
    box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)))
    var rows = emptyList<VaultCredential>()
    fun refresh() {
        rows = runCatching { passwordVault.all() }.getOrElse {
            Toast.makeText(this, "Vault could not be opened: ${it.message}", Toast.LENGTH_LONG).show()
            emptyList()
        }
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1,
            rows.map { "${it.origin}\n${it.username}" })
    }
    val dialog = AlertDialog.Builder(this).setTitle("Password vault")
        .setView(box).setPositiveButton("Lock now", null).create()
    vaultDialog = dialog
    add.setOnClickListener { showSaveCredentialDialog(::refresh) }
    list.setOnItemClickListener { _, _, position, _ -> showVaultCredentialActions(rows[position], ::refresh) }
    dialog.setOnDismissListener { if (vaultDialog === dialog) vaultDialog = null }
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        passwordVault.lock()
        dialog.dismiss()
    }
    refresh()
}

internal fun MainActivity.showSaveCredentialDialog(onSaved: () -> Unit) {
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }
    val currentOrigin = com.nova.browser.data.VaultOrigin.normalize(currentUrl).orEmpty()
    val origin = EditText(this).apply { hint = "Website (https://example.com)"; setText(currentOrigin); isSingleLine = true }
    val username = EditText(this).apply { hint = "Username or email"; isSingleLine = true }
    val password = EditText(this).apply {
        hint = "Password"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        isSingleLine = true
    }
    val generate = Button(this).apply {
        text = "Generate strong password"
        isAllCaps = false
        setOnClickListener {
            password.setText(PasswordGenerator.generate())
            password.setSelection(password.text.length)
        }
    }
    box.addView(origin); box.addView(username); box.addView(password); box.addView(generate)
    AlertDialog.Builder(this).setTitle("Save login").setView(box)
        .setPositiveButton("Save") { _, _ ->
            runCatching { passwordVault.save(origin.text.toString(), username.text.toString(), password.text.toString()) }
                .onSuccess { Toast.makeText(this, "Login saved in encrypted vault", Toast.LENGTH_SHORT).show(); onSaved() }
                .onFailure { Toast.makeText(this, it.message ?: "Could not save login", Toast.LENGTH_LONG).show() }
        }
        .setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.showVaultCredentialActions(credential: VaultCredential, onChanged: () -> Unit) {
    AlertDialog.Builder(this).setTitle(credential.origin)
        .setItems(arrayOf("Copy username", "Copy password", "Delete login")) { _, which ->
            when (which) {
                0 -> copyVaultValue("Nova username", credential.username)
                1 -> copyVaultValue("Nova password", credential.password)
                2 -> AlertDialog.Builder(this).setMessage("Delete this saved login?")
                    .setPositiveButton("Delete") { _, _ ->
                        runCatching { passwordVault.remove(credential.id) }
                            .onSuccess { onChanged() }
                            .onFailure { Toast.makeText(this, "Could not delete login", Toast.LENGTH_LONG).show() }
                    }.setNegativeButton("Cancel", null).show()
            }
        }.show()
}

internal fun MainActivity.copyVaultValue(label: String, value: String) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(this, "$label copied. Clear your clipboard when finished.", Toast.LENGTH_LONG).show()
}
