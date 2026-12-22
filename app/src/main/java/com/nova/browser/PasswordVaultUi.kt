package com.nova.browser

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import com.nova.browser.data.PasswordGenerator
import com.nova.browser.data.PasswordVaultRepository
import com.nova.browser.data.VaultCredential
import com.nova.browser.data.VaultOrigin

/** Owns password-vault presentation; device authentication remains in MainActivity. */
internal class PasswordVaultUi(
    private val host: MainActivity,
    private val repository: PasswordVaultRepository,
    private val currentUrl: () -> String
) {
    fun showContents() {
        repository.unlock()
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(4))
        }
        val list = ListView(host)
        val actions = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val add = Button(host).apply { text = "Save login"; isAllCaps = false }
        val autofill = Button(host).apply {
            text = "Enable autofill"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    host.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                        Uri.parse("package:${host.packageName}")))
                }.onFailure {
                    Toast.makeText(host, "Autofill settings are unavailable", Toast.LENGTH_LONG).show()
                }
            }
        }
        actions.addView(add, LinearLayout.LayoutParams(0, host.dp(44), 1f))
        actions.addView(autofill, LinearLayout.LayoutParams(0, host.dp(44), 1f))
        box.addView(actions)
        box.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, host.dp(340)))
        var rows = emptyList<VaultCredential>()
        fun refresh() {
            rows = runCatching { repository.all() }.getOrElse {
                Toast.makeText(host, "Vault could not be opened: ${it.message}", Toast.LENGTH_LONG).show()
                emptyList()
            }
            list.adapter = ArrayAdapter(host, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { "${it.origin}\n${it.username}" })
        }
        val dialog = AlertDialog.Builder(host).setTitle("Password vault")
            .setView(box).setPositiveButton("Lock now", null).create()
        add.setOnClickListener { showSaveCredentialDialog(::refresh) }
        list.setOnItemClickListener { _, _, position, _ -> rows.getOrNull(position)?.let { showCredentialActions(it, ::refresh) } }
        dialog.setOnDismissListener { }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            repository.lock()
            dialog.dismiss()
        }
        refresh()
    }

    private fun showSaveCredentialDialog(onSaved: () -> Unit) {
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(20), host.dp(8), host.dp(20), 0)
        }
        val origin = EditText(host).apply {
            hint = "Website (https://example.com)"
            setText(VaultOrigin.normalize(currentUrl()).orEmpty())
            isSingleLine = true
        }
        val username = EditText(host).apply { hint = "Username or email"; isSingleLine = true }
        val password = EditText(host).apply {
            hint = "Password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val generate = Button(host).apply {
            text = "Generate strong password"
            isAllCaps = false
            setOnClickListener { password.setText(PasswordGenerator.generate()); password.setSelection(password.text.length) }
        }
        box.addView(origin); box.addView(username); box.addView(password); box.addView(generate)
        AlertDialog.Builder(host).setTitle("Save login").setView(box)
            .setPositiveButton("Save") { _, _ ->
                runCatching { repository.save(origin.text.toString(), username.text.toString(), password.text.toString()) }
                    .onSuccess { Toast.makeText(host, "Login saved in encrypted vault", Toast.LENGTH_SHORT).show(); onSaved() }
                    .onFailure { Toast.makeText(host, it.message ?: "Could not save login", Toast.LENGTH_LONG).show() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showCredentialActions(credential: VaultCredential, onChanged: () -> Unit) {
        AlertDialog.Builder(host).setTitle(credential.origin)
            .setItems(arrayOf("Copy username", "Copy password", "Delete login")) { _, which ->
                when (which) {
                    0 -> copyValue("Nova username", credential.username)
                    1 -> copyValue("Nova password", credential.password)
                    2 -> AlertDialog.Builder(host).setMessage("Delete this saved login?")
                        .setPositiveButton("Delete") { _, _ ->
                            runCatching { repository.remove(credential.id) }
                                .onSuccess { onChanged() }
                                .onFailure { Toast.makeText(host, "Could not delete login", Toast.LENGTH_LONG).show() }
                        }.setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun copyValue(label: String, value: String) {
        val clipboard = host.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(host, "$label copied. Clear your clipboard when finished.", Toast.LENGTH_LONG).show()
    }
}
