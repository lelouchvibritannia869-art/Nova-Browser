package com.nova.browser.data

import android.content.Context

/** Composition root for MainActivity's persistent browser data repositories. */
internal class BrowserDataRepositories(context: Context) {
    val history = NavigationHistoryRepository(context)
    val bookmarks = BookmarkRepository(context)
    val readingList = ReadingListRepository(context)
    val settings = BrowserSettingsRepository(context)
    val downloads = DownloadRepository(context)
    val passwordVault = PasswordVaultRepository(context)
    val accountAuth = SupabaseAuthRepository(context)
    val syncRepository = SupabaseSyncRepository(context)
    val syncCodec = BrowserSyncSnapshotCodec(context)
    val tabRepository by lazy { TabRepository(context) }
}
