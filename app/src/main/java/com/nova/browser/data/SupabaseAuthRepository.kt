package com.nova.browser.data

import com.nova.browser.BuildConfig

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Supabase email OTP client. Only the public publishable key is embedded in the APK. */
data class NovaAccountSession(
    val userId: String,
    val email: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSeconds: Long
)

class SupabaseAuthRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_account_session", Context.MODE_PRIVATE)

    fun requestEmailCode(email: String) {
        val normalized = email.trim().lowercase()
        require(normalized.length <= 320 && EMAIL.matches(normalized)) { "Enter a valid email address" }
        post("auth/v1/otp", JSONObject().put("email", normalized).put("create_user", true))
    }

    fun verifyEmailCode(email: String, code: String): NovaAccountSession {
        val normalized = email.trim().lowercase()
        require(EMAIL.matches(normalized)) { "Enter a valid email address" }
        val cleanCode = code.trim()
        require(cleanCode.matches(Regex("[0-9]{6}"))) { "Enter the six-digit email code" }
        val response = post("auth/v1/verify", JSONObject()
            .put("type", "email").put("email", normalized).put("token", cleanCode))
        val user = response.optJSONObject("user") ?: error("Supabase did not return an account")
        val session = NovaAccountSession(
            userId = user.optString("id"),
            email = user.optString("email", normalized),
            accessToken = response.optString("access_token"),
            refreshToken = response.optString("refresh_token"),
            expiresAtEpochSeconds = response.optLong("expires_at", System.currentTimeMillis() / 1000L + response.optLong("expires_in", 3600L))
        )
        require(session.userId.isNotBlank() && session.accessToken.isNotBlank() && session.refreshToken.isNotBlank()) {
            "Supabase returned an incomplete sign-in session"
        }
        store(session)
        return session
    }

    fun currentSession(): NovaAccountSession? = synchronized(BROWSER_STATE_LOCK) { readSession() }

    /** Refreshes shortly before expiry and persists the rotated refresh token. */
    fun refreshSession(): NovaAccountSession? {
        val current = currentSession() ?: return null
        if (current.expiresAtEpochSeconds > System.currentTimeMillis() / 1000L + 60L) return current
        return try {
            val response = post("auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", current.refreshToken))
            val user = response.optJSONObject("user")
            val next = current.copy(
                userId = user?.optString("id")?.takeIf { it.isNotBlank() } ?: current.userId,
                email = user?.optString("email")?.takeIf { it.isNotBlank() } ?: current.email,
                accessToken = response.optString("access_token").ifBlank { current.accessToken },
                refreshToken = response.optString("refresh_token").ifBlank { current.refreshToken },
                expiresAtEpochSeconds = response.optLong("expires_at", System.currentTimeMillis() / 1000L + response.optLong("expires_in", 3600L))
            )
            synchronized(BROWSER_STATE_LOCK) {
                val latest = readSession()
                if (latest?.refreshToken == current.refreshToken) {
                    store(next)
                    next
                } else latest
            }
        } catch (error: Exception) {
            if (error is SupabaseHttpException && error.statusCode in 400..401) {
                synchronized(BROWSER_STATE_LOCK) {
                    if (readSession()?.refreshToken == current.refreshToken) clearSession()
                }
            }
            throw error
        }
    }

    fun signOut() {
        val current = synchronized(BROWSER_STATE_LOCK) {
            readSession().also { clearSession() }
        }
        // The server logout may take several seconds; browser-state reads and edits must not wait for it.
        current?.let { post("auth/v1/logout", JSONObject(), it.accessToken) }
    }

    private fun post(path: String, payload: JSONObject, bearer: String? = null): JSONObject {
        val connection = (URL("${BuildConfig.SUPABASE_URL.trimEnd('/')}/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw SupabaseHttpException(status, body.take(400))
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun store(session: NovaAccountSession) = synchronized(BROWSER_STATE_LOCK) {
        val json = JSONObject().put("userId", session.userId).put("email", session.email)
            .put("accessToken", session.accessToken).put("refreshToken", session.refreshToken)
            .put("expiresAt", session.expiresAtEpochSeconds).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val envelope = byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(json)
        check(prefs.edit().putString(KEY_SESSION, Base64.encodeToString(envelope, Base64.NO_WRAP)).commit()) {
            "Unable to persist the encrypted account session"
        }
    }

    private fun readSession(): NovaAccountSession? {
        val encoded = prefs.getString(KEY_SESSION, null) ?: return null
        return runCatching {
            val envelope = Base64.decode(encoded, Base64.NO_WRAP)
            val ivSize = envelope.first().toInt() and 0xff
            require(ivSize == 12 && envelope.size > ivSize + 1)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, envelope.copyOfRange(1, ivSize + 1)))
            val json = JSONObject(String(cipher.doFinal(envelope.copyOfRange(ivSize + 1, envelope.size)), Charsets.UTF_8))
            NovaAccountSession(json.getString("userId"), json.getString("email"), json.getString("accessToken"),
                json.getString("refreshToken"), json.getLong("expiresAt"))
        }.getOrElse {
            clearSession()
            null
        }
    }

    private fun clearSession() = synchronized(BROWSER_STATE_LOCK) { prefs.edit().remove(KEY_SESSION).commit() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        return generator.generateKey()
    }

    class SupabaseHttpException(val statusCode: Int, detail: String) : IOException("Account request failed ($statusCode): $detail")

    private companion object {
        const val KEY_SESSION = "encrypted_session_v1"
        const val KEY_ALIAS = "nova.supabase.session.aes.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val EMAIL = Regex("^[A-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?(?:\\.[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?)+$", RegexOption.IGNORE_CASE)
    }
}
