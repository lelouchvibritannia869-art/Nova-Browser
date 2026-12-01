package com.nova.browser.data

import com.nova.browser.BuildConfig

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Supabase transport for encrypted bundles; plaintext never crosses this repository boundary. */
data class RemoteSyncSnapshot(val bundle: EncryptedSyncBundle, val updatedAt: String)

class SupabaseSyncRepository(context: Context) {
    private val auth = SupabaseAuthRepository(context)

    fun download(expectedUserId: String? = null): RemoteSyncSnapshot? {
        val session = auth.refreshSession() ?: throw IllegalStateException("Sign in to Nova before syncing")
        if (expectedUserId != null && session.userId != expectedUserId) throw AccountChangedException()
        val response = request("GET", "rest/v1/nova_sync_state?select=snapshot,updated_at&limit=1", null, session.accessToken)
        val rows = JSONArray(response)
        if (rows.length() == 0) return null
        val row = rows.getJSONObject(0)
        return RemoteSyncSnapshot(EncryptedSyncBundle.fromJson(row.getJSONObject("snapshot")), row.getString("updated_at"))
    }

    /** expectedUpdatedAt must be the timestamp returned by download(), or null for first upload. */
    fun upload(bundle: EncryptedSyncBundle, expectedUpdatedAt: String?, expectedUserId: String? = null): String {
        val session = auth.refreshSession() ?: throw IllegalStateException("Sign in to Nova before syncing")
        if (expectedUserId != null && session.userId != expectedUserId) throw AccountChangedException()
        val body = JSONObject().put("p_bundle", bundle.toJson())
            .put("p_expected_updated_at", expectedUpdatedAt?.let { it as Any } ?: JSONObject.NULL)
        val response = request("POST", "rest/v1/rpc/nova_upload_sync_bundle", body, session.accessToken)
        return JSONObject(response).getString("updated_at")
    }

    private fun request(method: String, path: String, body: JSONObject?, accessToken: String): String {
        val connection = (URL("${BuildConfig.SUPABASE_URL.trimEnd('/')}/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "return=representation")
            }
        }
        try {
            body?.let { connection.outputStream.use { output -> output.write(it.toString().toByteArray(Charsets.UTF_8)) } }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                if (response.contains("CLOUD_SYNC_CONFLICT")) throw SyncConflictException()
                throw IOException("Cloud sync request failed ($status): ${response.take(300)}")
            }
            return response
        } finally { connection.disconnect() }
    }

    class SyncConflictException : IOException("Cloud data changed on another device. Download and compare before retrying.")
    class AccountChangedException : IOException("The signed-in Nova account changed during automatic sync")
}
