package com.nova.browser.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Credentials are encrypted as one authenticated vault blob with a non-exportable Keystore key. */
data class VaultCredential(
    val id: String,
    val origin: String,
    val username: String,
    val password: String,
    val createdAt: Long = System.currentTimeMillis()
)

class PasswordVaultRepository(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    fun unlock() {
        preferences.edit().putLong(KEY_UNLOCKED_UNTIL, System.currentTimeMillis() + UNLOCK_WINDOW_MS).commit()
    }
    fun lock() { preferences.edit().remove(KEY_UNLOCKED_UNTIL).commit() }
    fun isUnlocked(): Boolean = System.currentTimeMillis() < preferences.getLong(KEY_UNLOCKED_UNTIL, 0L)

    @Synchronized
    fun all(): List<VaultCredential> {
        requireUnlocked()
        val encoded = preferences.getString(KEY_BLOB, null) ?: return emptyList()
        val envelope = JSONObject(String(decrypt(Base64.decode(encoded, Base64.NO_WRAP)), Charsets.UTF_8))
        val items = envelope.optJSONArray("credentials") ?: JSONArray()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(VaultCredential(
                    id = item.optString("id"), origin = item.optString("origin"),
                    username = item.optString("username"), password = item.optString("password"),
                    createdAt = item.optLong("createdAt")
                ))
            }
        }
    }

    @Synchronized
    fun replaceAll(credentials: List<VaultCredential>) {
        requireUnlocked()
        val clean = credentials.asSequence().mapNotNull { item ->
            val origin = VaultOrigin.normalizeForRestore(item.origin) ?: return@mapNotNull null
            val username = item.username.trim().take(320)
            if (username.isBlank() || item.password.isEmpty() || item.password.length > 4096) return@mapNotNull null
            item.copy(id = item.id.take(80).ifBlank { java.util.UUID.randomUUID().toString() },
                origin = origin, username = username)
        }.distinctBy { it.origin to it.username }.take(MAX_CREDENTIALS).toList()
        write(clean)
    }

    @Synchronized
    fun save(origin: String, username: String, password: String): VaultCredential {
        requireUnlocked()
        val normalizedOrigin = VaultOrigin.normalize(origin)
            ?: throw IllegalArgumentException("Enter a valid HTTPS site without embedded credentials")
        val cleanUser = username.trim().take(320)
        require(cleanUser.isNotEmpty()) { "Username is required" }
        require(password.isNotEmpty() && password.length <= 4096) { "Password is required" }
        // Read/decrypt the vault once so an update uses one consistent snapshot.
        val existingCredentials = all()
        val existing = existingCredentials.firstOrNull { it.origin == normalizedOrigin && it.username == cleanUser }
        val credential = VaultCredential(existing?.id ?: java.util.UUID.randomUUID().toString(), normalizedOrigin,
            cleanUser, password, existing?.createdAt ?: System.currentTimeMillis())
        write(existingCredentials.filterNot { it.id == credential.id } + credential)
        return credential
    }

    @Synchronized
    fun remove(id: String) {
        requireUnlocked()
        write(all().filterNot { it.id == id })
    }

    private fun write(credentials: List<VaultCredential>) {
        val array = JSONArray()
        credentials.take(MAX_CREDENTIALS).forEach { item ->
            array.put(JSONObject().put("id", item.id).put("origin", item.origin)
                .put("username", item.username).put("password", item.password).put("createdAt", item.createdAt))
        }
        val payload = JSONObject().put("version", FORMAT_VERSION).put("credentials", array).toString()
            .toByteArray(Charsets.UTF_8)
        preferences.edit().putString(KEY_BLOB, Base64.encodeToString(encrypt(payload), Base64.NO_WRAP)).commit()
    }

    private fun encrypt(plainText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plainText)
    }

    private fun decrypt(envelope: ByteArray): ByteArray {
        require(envelope.isNotEmpty()) { "Vault data is empty" }
        val ivSize = envelope[0].toInt() and 0xff
        require(ivSize == GCM_IV_BYTES && envelope.size > 1 + ivSize) { "Vault data is invalid" }
        val iv = envelope.copyOfRange(1, 1 + ivSize)
        val ciphertext = envelope.copyOfRange(1 + ivSize, envelope.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    private fun requireUnlocked() { check(isUnlocked()) { "Unlock the password vault first" } }

    private companion object {
        const val PREFERENCES = "nova_password_vault"
        const val KEY_BLOB = "encrypted_vault_v1"
        const val KEY_UNLOCKED_UNTIL = "unlocked_until"
        const val UNLOCK_WINDOW_MS = 5 * 60 * 1000L
        const val KEY_ALIAS = "nova.password.vault.aes.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val FORMAT_VERSION = 1
        const val MAX_CREDENTIALS = 500
    }
}

object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{}"

    fun generate(length: Int = 20): String {
        require(length in 12..64) { "Password length must be between 12 and 64" }
        val random = SecureRandom()
        val required = listOf(LOWER, UPPER, DIGITS, SYMBOLS)
        val all = required.joinToString("")
        val result = ArrayList<Char>(length)
        required.forEach { alphabet -> result += alphabet[random.nextInt(alphabet.length)] }
        while (result.size < length) result += all[random.nextInt(all.length)]
        for (index in result.lastIndex downTo 1) {
            val swap = random.nextInt(index + 1)
            val temp = result[index]; result[index] = result[swap]; result[swap] = temp
        }
        return result.joinToString("")
    }
}