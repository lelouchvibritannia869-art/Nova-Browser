package com.nova.browser.data

import com.nova.browser.engine.BloodPolicyNative
import com.nova.browser.engine.BloodPolicyRuntime

/** HTTP response rules shared by offline snapshot capture and replay. */
object OfflineSnapshotPolicy {
    fun isSuccessfulResourceStatus(statusCode: Int): Boolean {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeOfflineSnapshotStatusAllowed(statusCode)
        }?.takeIf { it in 0..1 }
        return when (blood) {
            0 -> false
            1 -> true
            else -> statusCode in 200..299 && statusCode != 206
        }
    }

    fun shouldReturnResponseBody(method: String): Boolean {
        val isGet = method.equals("GET", ignoreCase = true)
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeOfflineSnapshotReturnsBody(isGet)
        }?.takeIf { it in 0..1 }
        return blood?.let { it == 1 } ?: isGet
    }
}
