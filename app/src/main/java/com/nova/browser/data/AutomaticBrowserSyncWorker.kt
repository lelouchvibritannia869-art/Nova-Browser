package com.nova.browser.data

import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException

object BrowserSyncSignals {
    const val ACTION_BROWSER_SYNC_APPLIED = "com.nova.browser.action.BROWSER_SYNC_APPLIED"
}

class AutomaticBrowserSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val credentials = SyncCredentialStore(applicationContext)
        if (!credentials.isAutoSyncEnabled()) return Result.success()
        val auth = SupabaseAuthRepository(applicationContext)
        val startingSession = try { auth.refreshSession() } catch (_: Exception) { return Result.retry() }
            ?: return Result.success()
        val startingUserId = startingSession.userId
        val syncState = applicationContext.getSharedPreferences("nova_browser_sync_state", Context.MODE_PRIVATE)
        val baselineKey = "last_cloud_browser_snapshot_$startingUserId"
        val passphrase = credentials.load() ?: return Result.failure()
        fun canContinue(): Boolean = !isStopped && credentials.isAutoSyncEnabled() &&
            auth.currentSession()?.userId == startingUserId
        return try {
            if (!canContinue()) return Result.success()
            val codec = BrowserSyncSnapshotCodec(applicationContext)
            val sync = SupabaseSyncRepository(applicationContext)
            val remote = sync.download(startingUserId)
            if (!canContinue()) return Result.success()
            if (remote == null) {
                val latestLocal = synchronized(BROWSER_STATE_LOCK) {
                    if (!canContinue()) return Result.success()
                    BrowserSyncMergePolicy.recordLocalDeletions(syncState.getString(baselineKey, null), codec.exportBrowserSnapshot())
                }
                codec.validateBrowserSnapshot(latestLocal)
                val initial = RecoverableSyncCrypto.encrypt(latestLocal, EMPTY_VAULT_SNAPSHOT, passphrase)
                if (!canContinue()) return Result.success()
                sync.upload(initial, null, startingUserId)
                check(syncState.edit().putString(baselineKey, latestLocal).commit())
            } else {
                val remoteBrowser = RecoverableSyncCrypto.decryptBrowser(remote.bundle, passphrase)
                codec.validateBrowserSnapshot(remoteBrowser)
                // Re-read after network I/O so edits made while downloading are included.
                val baseline = syncState.getString(baselineKey, null)
                val latestLocal = synchronized(BROWSER_STATE_LOCK) {
                    if (!canContinue()) return Result.success()
                    BrowserSyncMergePolicy.recordLocalDeletions(baseline, codec.exportBrowserSnapshot())
                }
                val merged = BrowserSyncMergePolicy.merge(latestLocal, remoteBrowser)
                codec.validateBrowserSnapshot(merged)
                if (merged != remoteBrowser) {
                    val updated = RecoverableSyncCrypto.replaceBrowser(remote.bundle, merged, passphrase)
                    if (!canContinue()) return Result.success()
                    sync.upload(updated, remote.updatedAt, startingUserId)
                }
                // All user edits and account/disable changes share this lock. Merge one
                // final time inside it so no edit can be overwritten between export/apply.
                val applied = synchronized(BROWSER_STATE_LOCK) {
                    if (!canContinue()) false else {
                        val currentLocal = BrowserSyncMergePolicy.recordLocalDeletions(baseline, codec.exportBrowserSnapshot())
                        val mergedWithLatest = BrowserSyncMergePolicy.merge(currentLocal, merged)
                        val finalMerged = BrowserSyncMergePolicy.preserveLocalDeletions(
                            baseLocalJson = latestLocal,
                            latestLocalJson = currentLocal,
                            mergedJson = mergedWithLatest
                        )
                        codec.validateBrowserSnapshot(finalMerged)
                        codec.importBrowserSnapshot(finalMerged)
                        applicationContext.sendBroadcast(Intent(BrowserSyncSignals.ACTION_BROWSER_SYNC_APPLIED).setPackage(applicationContext.packageName))
                        true
                    }
                }
                if (!applied) return Result.success()
                // Keep the snapshot known to be on the server as the baseline. If a local
                // deletion happened during upload, the next pass sees it against this baseline
                // and publishes a durable tombstone rather than resurrecting the remote item.
                check(syncState.edit().putString(baselineKey, merged).commit())
            }
            Result.success()
        } catch (_: SupabaseSyncRepository.AccountChangedException) {
            Result.success()
        } catch (_: SupabaseSyncRepository.SyncConflictException) {
            Result.retry()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: AEADBadTagException) {
            Result.failure()
        } catch (_: IllegalArgumentException) {
            Result.failure()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            passphrase.fill('\u0000')
        }
    }

    private companion object {
        const val EMPTY_VAULT_SNAPSHOT = "{\"version\":1,\"credentials\":[]}"
    }
}

/** Opt-in, network-constrained background browser sync. Password-vault sync remains manual. */
object BrowserSyncScheduler {
    private const val PERIODIC_NAME = "nova-automatic-browser-sync-v1"
    private const val IMMEDIATE_NAME = "nova-automatic-browser-sync-now-v1"
    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun ensureScheduled(context: Context) {
        val credentials = SyncCredentialStore(context)
        if (credentials.isAutoSyncEnabled() && credentials.hasCredential()) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AutomaticBrowserSyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints()).build())
        }
    }
    fun enable(context: Context) {
        val credentials = SyncCredentialStore(context)
        check(credentials.hasCredential()) { "Run a manual sync first to save the recovery passphrase securely" }
        credentials.setAutoSyncEnabled(true)
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AutomaticBrowserSyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints()).build())
        manager.enqueueUniqueWork(IMMEDIATE_NAME, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutomaticBrowserSyncWorker>().setConstraints(constraints()).build())
    }
    fun disableAndClear(context: Context) {
        SyncCredentialStore(context).clear()
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(PERIODIC_NAME)
        manager.cancelUniqueWork(IMMEDIATE_NAME)
    }
}
