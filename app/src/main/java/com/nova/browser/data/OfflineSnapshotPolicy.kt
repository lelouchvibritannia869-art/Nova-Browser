package com.nova.browser.data

/** HTTP response rules shared by offline snapshot capture and replay. */
object OfflineSnapshotPolicy {
    fun isSuccessfulResourceStatus(statusCode: Int): Boolean = statusCode in 200..299 && statusCode != 206
    fun shouldReturnResponseBody(method: String): Boolean = method.equals("GET", ignoreCase = true)
}
