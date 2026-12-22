package com.nova.browser

import android.app.AlertDialog
import android.graphics.Color
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.data.BrowserSyncScheduler
import com.nova.browser.data.RecoverableSyncCrypto
import com.nova.browser.data.SyncCredentialStore

internal fun MainActivity.showNovaAccount() {
    accountExecutor.execute {
        val result = runCatching { accountAuth.refreshSession() }
        runOnUiThread {
            if (result.isFailure) {
                Toast.makeText(this, result.exceptionOrNull()?.message ?: "Could not check Nova account", Toast.LENGTH_LONG).show()
                return@runOnUiThread
            }
            val session = result.getOrNull()
            if (session != null) {
                AlertDialog.Builder(this).setTitle("Nova account")
                    .setMessage("Signed in as ${session.email}\n\nCloud sync encrypts browser data and passwords with a recovery passphrase that you choose. The same passphrase is needed on every device.")
                    .setPositiveButton("Sync now") { _, _ -> showNovaSyncPrompt() }
                    .setNegativeButton("Sign out") { _, _ ->
                        accountExecutor.execute {
                            val signedOut = runCatching { accountAuth.signOut() }
                            BrowserSyncScheduler.disableAndClear(this)
                            runOnUiThread { Toast.makeText(this, if (signedOut.isSuccess) "Signed out" else "Local session cleared", Toast.LENGTH_SHORT).show() }
                        }
                    }.setNeutralButton(if (SyncCredentialStore(this).isAutoSyncEnabled()) "Turn off auto sync" else "Close") { _, _ ->
                        if (SyncCredentialStore(this).isAutoSyncEnabled()) {
                            BrowserSyncScheduler.disableAndClear(this)
                            Toast.makeText(this, "Automatic browser sync disabled and its local recovery key cleared", Toast.LENGTH_LONG).show()
                        }
                    }.show()
            } else showNovaEmailPrompt()
        }
    }
}

internal fun MainActivity.showNovaSyncPrompt() {
    if (!passwordVault.isUnlocked()) {
        Toast.makeText(this, "Unlock the password vault before syncing browser data and passwords", Toast.LENGTH_LONG).show()
        openPasswordVault()
        return
    }
    data class PreparedSync(
        val localBundle: com.nova.browser.data.EncryptedSyncBundle,
        val remote: com.nova.browser.data.RemoteSyncSnapshot?,
        val remoteBrowser: String?,
        val remoteVault: String?,
        val localBrowser: String,
        val passphraseForAutoSync: CharArray?,
        val userId: String
    )
    val input = EditText(this).apply {
        hint = "Recovery passphrase (12+ characters)"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine(true)
    }
    val autoSync = CheckBox(this).apply {
        text = "Enable automatic browser sync on this phone (about every 6 hours)"
        setTextColor(Color.WHITE)
        isChecked = SyncCredentialStore(this@showNovaSyncPrompt).isAutoSyncEnabled()
    }
    val syncForm = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(input)
        addView(autoSync)
        addView(TextView(this@showNovaSyncPrompt).apply {
            text = "If enabled, the recovery passphrase is stored only as Android-Keystore-protected ciphertext. Automatic sync merges bookmarks, history and normal tabs; password-vault sync remains manual."
            setTextColor(Color.LTGRAY); textSize = 12f
        })
    }
    AlertDialog.Builder(this).setTitle("Encrypt Nova sync")
        .setMessage("Create a strong passphrase on your first sync. Enter the same passphrase on every device. Nova does not upload the passphrase or plaintext data. Keep it safe: it cannot be recovered if lost.")
        .setView(syncForm)
        .setPositiveButton("Continue") { _, _ ->
            val passphrase = CharArray(input.text.length) { index -> input.text[index] }
            val autoSyncRequested = autoSync.isChecked
            input.text.clear()
            if (passphrase.size < 12) {
                passphrase.fill('\u0000')
                Toast.makeText(this, "Use at least 12 characters", Toast.LENGTH_LONG).show()
                return@setPositiveButton
            }
            accountExecutor.execute {
                val result = try {
                    runCatching {
                        val localBrowser = syncCodec.exportBrowserSnapshot()
                        val localVault = syncCodec.exportVaultSnapshot()
                        val encryptedLocal = RecoverableSyncCrypto.encrypt(localBrowser, localVault, passphrase)
                        val remote = syncRepository.download()
                        val remotePlain = remote?.let { RecoverableSyncCrypto.decrypt(it.bundle, passphrase) }
                        val userId = accountAuth.currentSession()?.userId
                            ?: throw IllegalStateException("Sign in to Nova before syncing")
                        if (!autoSyncRequested) BrowserSyncScheduler.disableAndClear(this)
                        PreparedSync(
                            encryptedLocal, remote, remotePlain?.first, remotePlain?.second,
                            localBrowser, if (autoSyncRequested) passphrase.copyOf() else null, userId
                        )
                    }
                } finally {
                    passphrase.fill('\u0000')
                }
                runOnUiThread {
                    result.onSuccess { prepared ->
                        if (prepared.remote == null) {
                            accountExecutor.execute {
                                val uploaded = runCatching { syncRepository.upload(prepared.localBundle, null) }
                                val autoSyncSetup = if (uploaded.isSuccess && autoSyncRequested) runCatching {
                                    val secret = prepared.passphraseForAutoSync ?: error("Missing recovery passphrase")
                                    SyncCredentialStore(this).save(secret)
                                    com.nova.browser.data.BrowserSyncDeletionJournal(this, prepared.userId).acknowledge(prepared.localBrowser)
                                    BrowserSyncScheduler.enable(this)
                                } else null
                                prepared.passphraseForAutoSync?.fill('\u0000')
                                runOnUiThread {
                                    val message = when {
                                        uploaded.isFailure -> uploaded.exceptionOrNull()?.message ?: "Sync upload failed"
                                        autoSyncRequested && autoSyncSetup?.isFailure == true -> "Encrypted backup uploaded, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                                        autoSyncRequested -> "Encrypted Nova backup uploaded; automatic sync enabled"
                                        else -> "Encrypted Nova backup uploaded"
                                    }
                                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                                }
                            }
                        } else {
                            showNovaSyncConflict(
                                prepared.localBundle, prepared.remote.updatedAt,
                                prepared.remoteBrowser.orEmpty(), prepared.remoteVault.orEmpty(), autoSyncRequested,
                                prepared.localBrowser, prepared.passphraseForAutoSync, prepared.userId
                            )
                        }
                    }.onFailure { error ->
                        val message = if (error is javax.crypto.AEADBadTagException) {
                            "That recovery passphrase did not unlock the cloud backup. Check it and try again."
                        } else error.message ?: "Could not prepare encrypted sync"
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.showNovaSyncConflict(
    localBundle: com.nova.browser.data.EncryptedSyncBundle,
    remoteUpdatedAt: String,
    remoteBrowser: String,
    remoteVault: String,
    autoSyncRequested: Boolean,
    localBrowserSnapshot: String,
    autoSyncPassphrase: CharArray?,
    userId: String
) {
    val dialog = AlertDialog.Builder(this).setTitle("Cloud backup already exists")
        .setMessage("Choose which copy to keep. Upload replaces the cloud snapshot with this phone. Restore replaces this phone's bookmarks, history, settings, normal tabs and password vault with the cloud copy. No automatic merge is attempted.")
        .setPositiveButton("Upload this phone") { _, _ ->
            val passphraseForUpload = autoSyncPassphrase?.copyOf()
            accountExecutor.execute {
                val result = runCatching { syncRepository.upload(localBundle, remoteUpdatedAt) }
                val autoSyncSetup = if (result.isSuccess && autoSyncRequested) runCatching {
                    val secret = passphraseForUpload ?: error("Missing recovery passphrase")
                    SyncCredentialStore(this).save(secret)
                    com.nova.browser.data.BrowserSyncDeletionJournal(this, userId).acknowledge(localBrowserSnapshot)
                    BrowserSyncScheduler.enable(this)
                } else null
                passphraseForUpload?.fill('\u0000')
                runOnUiThread {
                    val message = when {
                        result.isFailure -> result.exceptionOrNull()?.message ?: "Sync conflict; download again"
                        autoSyncRequested && autoSyncSetup?.isFailure == true -> "Backup updated, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                        autoSyncRequested -> "Encrypted Nova backup updated; automatic sync enabled"
                        else -> "Encrypted Nova backup updated"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
        .setNegativeButton("Restore cloud copy") { _, _ ->
            val passphraseForRestore = autoSyncPassphrase?.copyOf()
            val restored = runCatching {
                syncCodec.validateBrowserSnapshot(remoteBrowser)
                syncCodec.validateVaultSnapshot(remoteVault)
                syncCodec.importSnapshots(remoteBrowser, remoteVault)
            }
            val autoSyncSetup = if (restored.isSuccess && autoSyncRequested) runCatching {
                val secret = passphraseForRestore ?: error("Missing recovery passphrase")
                SyncCredentialStore(this).save(secret)
                com.nova.browser.data.BrowserSyncDeletionJournal(this, userId).acknowledge(remoteBrowser)
                BrowserSyncScheduler.enable(this)
            } else null
            passphraseForRestore?.fill('\u0000')
            restored.onSuccess {
                val message = when {
                    !autoSyncRequested -> "Cloud data restored"
                    autoSyncSetup?.isFailure == true -> "Cloud data restored, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                    else -> "Cloud data restored; automatic sync enabled"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                recreate()
            }.onFailure { error ->
                Toast.makeText(this, error.message ?: "Could not restore cloud data", Toast.LENGTH_LONG).show()
            }
        }.setNeutralButton("Cancel", null).create()
    dialog.setOnDismissListener { autoSyncPassphrase?.fill('\u0000') }
    dialog.show()
}

internal fun MainActivity.showNovaEmailPrompt() {
    val input = EditText(this).apply {
        hint = "Email address"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        setSingleLine(true)
    }
    AlertDialog.Builder(this).setTitle("Sign in to Nova")
        .setMessage("Nova will send a six-digit verification code to your email.")
        .setView(input)
        .setPositiveButton("Send code") { _, _ ->
            val email = input.text.toString().trim()
            accountExecutor.execute {
                val sent = runCatching { accountAuth.requestEmailCode(email) }
                runOnUiThread {
                    if (sent.isSuccess) showNovaCodePrompt(email)
                    else Toast.makeText(this, sent.exceptionOrNull()?.message ?: "Could not send the code", Toast.LENGTH_LONG).show()
                }
            }
        }.setNegativeButton("Cancel", null).show()
}

internal fun MainActivity.showNovaCodePrompt(email: String) {
    val input = EditText(this).apply {
        hint = "Six-digit code"
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
    }
    AlertDialog.Builder(this).setTitle("Verify email")
        .setMessage("Enter the code sent to $email")
        .setView(input)
        .setPositiveButton("Verify") { _, _ ->
            val code = input.text.toString()
            accountExecutor.execute {
                val verified = runCatching { accountAuth.verifyEmailCode(email, code) }
                runOnUiThread {
                    if (verified.isSuccess) Toast.makeText(this, "Signed in as ${verified.getOrNull()?.email}", Toast.LENGTH_LONG).show()
                    else Toast.makeText(this, verified.exceptionOrNull()?.message ?: "Verification failed", Toast.LENGTH_LONG).show()
                }
            }
        }.setNegativeButton("Cancel", null).show()
}
