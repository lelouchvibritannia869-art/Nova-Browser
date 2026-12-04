package com.nova.browser

import android.content.Context
import androidx.appcompat.app.AlertDialog

/** Text-only Settings navigation. Every entry maps to a real MainActivity action. */
internal class NovaSettingsHub(
    private val context: Context,
    private val onAction: (String) -> Unit
) {
    private data class Entry(val title: String, val action: String)
    private data class Category(
        val title: String,
        val description: String,
        val entries: List<Entry>
    )

    private val categories = listOf(
        Category("General", "Basic browser actions and Android defaults.", listOf(
            Entry("Open Nova home page", "home"),
            Entry("Default browser", "default_browser")
        )),
        Category("Appearance", "Change the look of Nova's start page.", listOf(
            Entry("New tab appearance", "appearance")
        )),
        Category("Search", "Choose the provider used by the address and search bar.", listOf(
            Entry("Search engine", "search")
        )),
        Category("Privacy & Security", "Browser privacy, protection, DNS and connection controls.", listOf(
            Entry("Privacy & connection controls", "protection"),
            Entry("Site privacy controls", "site_privacy")
        )),
        Category("Passwords & Autofill", "Manage the encrypted password vault.", listOf(
            Entry("Password vault", "vault")
        )),
        Category("Tabs & Downloads", "Manage open tabs, groups and downloaded files.", listOf(
            Entry("Tabs and groups", "tabs"),
            Entry("Downloads", "downloads")
        )),
        Category("Languages & AI", "Open the existing Nova AI Assistant and provider key manager.", listOf(
            Entry("AI Assistant", "ai"),
            Entry("API key configuration", "api_keys")
        )),
        Category("Account & Data", "Manage account sync and locally stored browsing data.", listOf(
            Entry("Nova account & sync", "account"),
            Entry("Browsing history", "history"),
            Entry("Bookmarks", "bookmarks"),
            Entry("Offline pages", "offline")
        )),
        Category("About", "App information.", listOf(
            Entry("About Nova", "about")
        ))
    )

    fun show() {
        AlertDialog.Builder(context)
            .setTitle("Nova settings")
            .setMessage("Choose a category. Each item opens its own controls or existing Nova screen.")
            .setItems(categories.map { it.title }.toTypedArray()) { _, index ->
                categories.getOrNull(index)?.let(::showCategory)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCategory(category: Category) {
        AlertDialog.Builder(context)
            .setTitle(category.title)
            .setMessage(category.description)
            .setItems(category.entries.map { it.title }.toTypedArray()) { _, index ->
                category.entries.getOrNull(index)?.let { onAction(it.action) }
            }
            .setNegativeButton("Back") { _, _ -> show() }
            .show()
    }
}
