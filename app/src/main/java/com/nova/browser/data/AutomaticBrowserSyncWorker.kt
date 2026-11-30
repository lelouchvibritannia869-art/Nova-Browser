package com.nova.browser.data

import android.content.Context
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

class AutomaticBrowserSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val credentials = SyncCredentialStore(applicationContext)
        if (!credentials.isAutoSyncEnabled()) return Result.success()
        val passphrase = credentials.load() ?: return Result.failure()
        return try {
            if (SupabaseAuthRepository(applicationContext).refreshSession() == null) return Result.success()
            val codec = BrowserSyncSnapshotCodec(applicationContext)
            val localBrowser = codec.exportBrowserSnapshot()
            val sync = SupabaseSyncRepository(applicationContext)
            val remote = sync.download()
            if (remote == null) {
                val initial = RecoverableSyncCrypto.encrypt(localBrowser, EMPTY_VAULT_SNAPSHOT, passphrase)
                sync.upload(initial, null)
            } else {
                val remoteBrowser = RecoverableSyncCrypto.decryptBrowser(remote.bundle, passphrase)
                codec.validateBrowserSnapshot(remoteBrowser)
                val merged = BrowserSyncMergePolicy.merge(localBrowser, remoteBrowser)
                codec.validateBrowserSnapshot(merged)
                if (merged != remoteBrowser) {
                    val updated = RecoverableSyncCrypto.replaceBrowser(remote.bundle, merged, passphrase)
                    sync.upload(updated, remote.updatedAt)
                }
            }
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

    private companion object { const val EMPTY_VAULT_SNAPSHOT = "{\"version\":1,\"credentials\":[]}" }
}

/** Opt-in, network-constrained background browser sync. Password-vault sync remains manual. */
object BrowserSyncScheduler {
    private const val PERIODIC_NAME = "nova-automatic-browser-sync-v1"
    private const val IMMEDIATE_NAME = "nova-automatic-browser-sync-now-v1"

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun ensureScheduled(context: Context) {
        val credentials = SyncCredentialStore(context)
        if (credentials.isAutoSyncEnabled() && credentials.hasCredential()) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AutomaticBrowserSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(constraints()).build()
            )
        }
    }

    fun enable(context: Context) {
        val credentials = SyncCredentialStore(context)
        check(credentials.hasCredential()) { "Run a manual sync first to save the recovery passphrase securely" }
        credentials.setAutoSyncEnabled(true)
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AutomaticBrowserSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints()).build())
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
