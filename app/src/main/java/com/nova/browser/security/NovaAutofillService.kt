package com.nova.browser.security

import android.app.assist.AssistStructure
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.nova.browser.data.PasswordVaultRepository
import java.net.URI

/** Offers matching vault entries only during the short, explicitly unlocked vault window. */
class NovaAutofillService : AutofillService() {
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onSuccess(null)
            return
        }
        val structure = request.fillContexts.lastOrNull()?.structure
        val origin = structure?.webDomain?.let(::normalizeOrigin)
        if (structure == null || origin == null) {
            callback.onSuccess(null)
            return
        }
        val vault = PasswordVaultRepository(this)
        if (!vault.isUnlocked()) {
            callback.onSuccess(null)
            return
        }
        val credentials = runCatching { vault.all().filter { it.origin == origin } }.getOrDefault(emptyList())
        if (credentials.isEmpty()) {
            callback.onSuccess(null)
            return
        }

        val fields = findCredentialFields(structure)
        if (fields.usernameId == null && fields.passwordId == null) {
            callback.onSuccess(null)
            return
        }

        val response = FillResponse.Builder()
        credentials.take(10).forEach { credential ->
            val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "Nova · ${credential.username}")
            }
            val dataset = Dataset.Builder(presentation)
            fields.usernameId?.let { id ->
                dataset.setValue(id, AutofillValue.forText(credential.username), presentation)
            }
            fields.passwordId?.let { id ->
                dataset.setValue(id, AutofillValue.forText(credential.password), presentation)
            }
            response.addDataset(dataset.build())
        }
        callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Saving is explicit in Nova's vault UI; never persist credentials from a page
        // without a separate user confirmation.
        callback.onSuccess()
    }

    private data class CredentialFields(val usernameId: AutofillId?, val passwordId: AutofillId?)

    private fun findCredentialFields(structure: AssistStructure): CredentialFields {
        var username: AutofillId? = null
        var password: AutofillId? = null
        fun visit(node: AssistStructure.ViewNode) {
            val hints = node.autofillHints.orEmpty().toSet()
            if (username == null && hints.any {
                it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS
            }) username = node.autofillId
            if (password == null && hints.any {
                it == View.AUTOFILL_HINT_PASSWORD || it == View.AUTOFILL_HINT_NEW_PASSWORD
            }) password = node.autofillId
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }
        for (window in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(window).rootViewNode)
        return CredentialFields(username, password)
    }

    private fun normalizeOrigin(domain: String): String? = runCatching {
        val uri = URI(if (domain.contains("://")) domain else "https://$domain")
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) null
        else "${uri.scheme.lowercase()}://${uri.host.lowercase()}${if (uri.port == -1) "" else ":${uri.port}"}"
    }.getOrNull()
}
