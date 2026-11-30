package com.nova.browser.ai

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

/** Provider API keys are encrypted locally; they are sent only to the provider selected by the user. */
class AiCredentialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_ai_credentials", Context.MODE_PRIVATE)

    fun saveKey(provider: AiProvider, apiKey: CharArray) {
        require(apiKey.size >= 12) { "API key looks too short" }
        val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(apiKey))
        val clear = ByteArray(encoded.remaining()).also(encoded::get)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(provider.name.toByteArray(Charsets.UTF_8))
            val envelope = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(clear)
            check(prefs.edit().putString(provider.name, Base64.encodeToString(envelope, Base64.NO_WRAP)).commit())
        } finally { clear.fill(0) }
    }

    fun getKey(provider: AiProvider): CharArray? {
        val value = prefs.getString(provider.name, null) ?: return null
        return runCatching {
            val envelope = Base64.decode(value, Base64.NO_WRAP)
            require(envelope.size > 13 && (envelope[0].toInt() and 0xff) == 12)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, envelope.copyOfRange(1, 13)))
            cipher.updateAAD(provider.name.toByteArray(Charsets.UTF_8))
            val clear = cipher.doFinal(envelope.copyOfRange(13, envelope.size))
            try {
                val decoded = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(clear))
                CharArray(decoded.remaining()).also(decoded::get)
            } finally { clear.fill(0) }
        }.getOrElse { removeKey(provider); null }
    }

    fun hasKey(provider: AiProvider): Boolean = prefs.contains(provider.name)
    fun removeKey(provider: AiProvider) { prefs.edit().remove(provider.name).apply() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "nova.ai.provider.keys.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
