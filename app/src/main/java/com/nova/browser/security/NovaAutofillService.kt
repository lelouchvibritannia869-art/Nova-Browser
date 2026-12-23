package com.nova.browser.security

import android.app.assist.AssistStructure
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.nova.browser.AutofillPageContext
import com.nova.browser.data.PasswordVaultRepository

/** Offers matching vault entries and saves credentials only after Android's explicit save callback. */
class NovaAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        if (cancellationSignal.isCanceled) { callback.onSuccess(null); return }
        val structure = request.fillContexts.lastOrNull()?.structure
        // webDomain is set by the requesting app, so trust it only when that app is Nova itself.
        if (structure?.activityComponent?.packageName != packageName) { callback.onSuccess(null); return }
        val domain = structure?.let { if (it.windowNodeCount > 0) it.getWindowNodeAt(0).rootViewNode.webDomain else null }
        // AssistStructure.webDomain contains a hostname, not a scheme; resolve it against the active browser origin.
        val origin = domain?.let { AutofillPageContext.resolve(this, it) }
        if (structure == null || origin == null) { callback.onSuccess(null); return }
        val vault = PasswordVaultRepository(this)
        if (!vault.isUnlocked()) { callback.onSuccess(null); return }
        val credentials = runCatching { vault.all().filter { it.origin == origin } }.getOrDefault(emptyList())
        val fields = findCredentialFields(structure)
        if (fields.usernameId == null && fields.passwordId == null) { callback.onSuccess(null); return }

        val response = FillResponse.Builder()
        credentials.take(10).forEach { credential ->
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "Nova · ${credential.username}")
            }
            val dataset = Dataset.Builder(presentation)
            fields.usernameId?.let { dataset.setValue(it, AutofillValue.forText(credential.username), presentation) }
            fields.passwordId?.let { dataset.setValue(it, AutofillValue.forText(credential.password), presentation) }
            response.addDataset(dataset.build())
        }
        val saveIds = listOfNotNull(fields.usernameId, fields.passwordId).toTypedArray()
        if (fields.passwordId != null && saveIds.isNotEmpty()) {
            val dataTypes = SaveInfo.SAVE_DATA_TYPE_PASSWORD or
                (if (fields.usernameId != null) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0)
            response.setSaveInfo(SaveInfo.Builder(dataTypes, saveIds).build())
        }
        callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null || structure.windowNodeCount == 0) {
            callback.onFailure("Nova could not read the login form")
            return
        }
        if (structure.activityComponent.packageName != packageName) {
            callback.onFailure("Nova only saves credentials from its own tabs")
            return
        }
        val domain = structure.getWindowNodeAt(0).rootViewNode.webDomain
        val origin = domain?.let { AutofillPageContext.resolve(this, it) }
        if (origin == null) {
            callback.onFailure("Nova only saves credentials from the active HTTPS Normal tab")
            return
        }
        val fields = findCredentialFields(structure)
        val values = findCredentialValues(structure, fields)
        val username = values.username?.trim().orEmpty()
        val password = values.password.orEmpty()
        if (username.isBlank() || password.isBlank()) {
            callback.onFailure("Nova could not identify both username and password fields")
            return
        }
        val vault = PasswordVaultRepository(this)
        if (!vault.isUnlocked()) {
            callback.onFailure("Unlock the Nova password vault before saving this login")
            return
        }
        runCatching { vault.save(origin, username, password) }
            .onSuccess { callback.onSuccess() }
            .onFailure { callback.onFailure("Nova could not save this login securely") }
    }

    private data class CredentialFields(val usernameId: AutofillId?, val passwordId: AutofillId?)
    private data class CredentialValues(val username: String?, val password: String?)

    private fun findCredentialFields(structure: AssistStructure): CredentialFields {
        var username: AutofillId? = null
        var password: AutofillId? = null
        fun visit(node: AssistStructure.ViewNode) {
            val hints = node.autofillHints.orEmpty().toSet()
            if (username == null && hints.any { it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS }) username = node.autofillId
            if (password == null && hints.any { it == View.AUTOFILL_HINT_PASSWORD || it == "newPassword" }) password = node.autofillId
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }
        for (window in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(window).rootViewNode)
        return CredentialFields(username, password)
    }

    private fun findCredentialValues(structure: AssistStructure, fields: CredentialFields): CredentialValues {
        var username: String? = null
        var password: String? = null
        fun visit(node: AssistStructure.ViewNode) {
            val value = node.autofillValue?.takeIf { it.isText }?.textValue?.toString()
            if (fields.usernameId != null && node.autofillId == fields.usernameId) username = value
            if (fields.passwordId != null && node.autofillId == fields.passwordId) password = value
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }
        for (window in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(window).rootViewNode)
        return CredentialValues(username, password)
    }
}
