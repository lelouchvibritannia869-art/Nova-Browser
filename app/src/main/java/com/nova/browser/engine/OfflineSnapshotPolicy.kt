package com.nova.browser.engine

/** HTTP semantics shared by offline capture and replay. */
object OfflineSnapshotPolicy {
    fun isSuccessfulResourceStatus(statusCode: Int): Boolean = statusCode in 200..299 && statusCode != 206
    fun shouldReturnResponseBody(method: String): Boolean = !method.equals("HEAD", ignoreCase = true)
}
