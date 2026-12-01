package com.nova.browser.data

import android.content.Context
import java.security.MessageDigest

/** Stores only SHA-256 item-key fingerprints for the last acknowledged cloud snapshot. */
internal class BrowserSyncDeletionJournal(context: Context, userId: String) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val key = KEY_PREFIX + fingerprint(userId)

    fun deletedSinceAcknowledged(latestLocalJson: String): BrowserSyncDeletionSet =
        BrowserSyncMergePolicy.findDeletedSinceAcknowledged(prefs.getString(key, null), latestLocalJson)

    fun acknowledge(cloudSnapshotJson: String) {
        val fingerprints = BrowserSyncMergePolicy.fingerprintSnapshot(cloudSnapshotJson)
        check(prefs.edit().putString(key, fingerprints).commit()) {
            "Could not save the acknowledged browser sync baseline"
        }
    }

    private fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }

    private companion object {
        const val PREFS = "nova_sync_deletion_journal"
        const val KEY_PREFIX = "acknowledged_fingerprints_"
    }
}
