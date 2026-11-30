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
        val passphrase = credentials.load() ?: return Result.failure()
        fun canContinue(): Boolean = !isStopped && credentials.isAutoSyncEnabled() &&
            auth.currentSession()?.userId == startingUserId
        return try {
            if (!canContinue()) return Result.success()
            val codec = BrowserSyncSnapshotCodec(applicationContext)
            val localBrowser = codec.exportBrowserSnapshot()
            if (!canContinue()) return Result.success()
            val sync = SupabaseSyncRepository(applicationContext)
            val remote = sync.download(startingUserId)
            if (!canContinue()) return Result.success()
            if (remote == null) {
                val initial = RecoverableSyncCrypto.encrypt(localBrowser, EMPTY_VAULT_SNAPSHOT, passphrase)
                if (!canContinue()) return Result.success()
                sync.upload(initial, null, startingUserId)
            } else {
                val remoteBrowser = RecoverableSyncCrypto.decryptBrowser(remote.bundle, passphrase)
                codec.validateBrowserSnapshot(remoteBrowser)
                val merged = BrowserSyncMergePolicy.merge(localBrowser, remoteBrowser)
                codec.validateBrowserSnapshot(merged)
                if (merged != remoteBrowser) {
                    val updated = RecoverableSyncCrypto.replaceBrowser(remote.bundle, merged, passphrase)
                    if (!canContinue()) return Result.success()
                    sync.upload(updated, remote.updatedAt, startingUserId)
                }
                if (!canContinue()) return Result.success()
                // Apply the union locally as well as remotely. Vault records remain manual-only.
                codec.importBrowserSnapshot(merged)
                applicationContext.sendBroadcast(Intent(BrowserSyncSignals.ACTION_BROWSER_SYNC_APPLIED).setPackage(applicationContext.packageName))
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
