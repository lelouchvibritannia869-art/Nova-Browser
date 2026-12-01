package com.nova.browser.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the cross-device sync passphrase only as AES-GCM ciphertext protected by Android Keystore. */
class SyncCredentialStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(passphrase: CharArray) = synchronized(BROWSER_STATE_LOCK) {
        require(passphrase.size >= 12) { "Sync recovery passphrase must contain at least 12 characters" }
        val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(passphrase))
        val clear = ByteArray(encoded.remaining()).also(encoded::get)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(clear)
            val envelope = byteArrayOf(iv.size.toByte()) + iv + encrypted
            check(prefs.edit().putString(KEY_SECRET, Base64.encodeToString(envelope, Base64.NO_WRAP)).commit()) {
                "Could not save the encrypted sync credential"
            }
        } finally {
            clear.fill(0)
        }
    }

    fun load(): CharArray? {
        val value = prefs.getString(KEY_SECRET, null) ?: return null
        return runCatching {
            val envelope = Base64.decode(value, Base64.NO_WRAP)
            require(envelope.size > 13 && (envelope[0].toInt() and 0xff) == 12)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, envelope.copyOfRange(1, 13)))
            val clear = cipher.doFinal(envelope.copyOfRange(13, envelope.size))
            try {
                val decoded = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(clear))
                CharArray(decoded.remaining()).also(decoded::get)
            } finally {
                clear.fill(0)
            }
        }.getOrElse {
            clear()
            null
        }
    }

    fun hasCredential(): Boolean = prefs.contains(KEY_SECRET)
    fun isAutoSyncEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)
    fun setAutoSyncEnabled(enabled: Boolean) = synchronized(BROWSER_STATE_LOCK) {
        check(prefs.edit().putBoolean(KEY_ENABLED, enabled).commit()) { "Could not update automatic sync preference" }
    }

    fun clear() = synchronized(BROWSER_STATE_LOCK) {
        prefs.edit().remove(KEY_SECRET).putBoolean(KEY_ENABLED, false).commit()
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        }
        Unit
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        return generator.generateKey()
    }

    private companion object {
        const val PREFS = "nova_sync_credentials"
        const val KEY_SECRET = "encrypted_recovery_passphrase_v1"
        const val KEY_ENABLED = "automatic_browser_sync_enabled"
        const val KEY_ALIAS = "nova.sync.recovery.aes.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
