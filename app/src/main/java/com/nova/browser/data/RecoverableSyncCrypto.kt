package com.nova.browser.data

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Cross-device encryption: the recovery passphrase wraps a random data key; no device-only key is required. */
data class EncryptedSyncField(val iv: String, val ciphertext: String)

data class EncryptedSyncBundle(
    val format: String,
    val kdf: String,
    val iterations: Int,
    val salt: String,
    val wrappedKey: EncryptedSyncField,
    val browser: EncryptedSyncField,
    val vault: EncryptedSyncField
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("format", format)
        .put("crypto", org.json.JSONObject().put("kdf", kdf).put("iterations", iterations).put("salt", salt)
            .put("wrapped_key", wrappedKey.toJson()))
        .put("browser", browser.toJson())
        .put("vault", vault.toJson())

    private fun EncryptedSyncField.toJson() = org.json.JSONObject().put("iv", iv).put("ciphertext", ciphertext)

    companion object {
        fun fromJson(json: org.json.JSONObject): EncryptedSyncBundle {
            val crypto = json.getJSONObject("crypto")
            fun field(value: org.json.JSONObject) = EncryptedSyncField(value.getString("iv"), value.getString("ciphertext"))
            return EncryptedSyncBundle(
                format = json.getString("format"), kdf = crypto.getString("kdf"),
                iterations = crypto.getInt("iterations"), salt = crypto.getString("salt"),
                wrappedKey = field(crypto.getJSONObject("wrapped_key")),
                browser = field(json.getJSONObject("browser")), vault = field(json.getJSONObject("vault"))
            )
        }
    }
}

object RecoverableSyncCrypto {
    const val FORMAT = "nova-encrypted-sync-bundle-v1"
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 210_000
    private const val KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128
    private const val MAX_PAYLOAD_BYTES = 25 * 1024 * 1024
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encrypt(browserJson: String, vaultJson: String, passphrase: CharArray): EncryptedSyncBundle {
        require(passphrase.size >= 12) { "Sync recovery passphrase must contain at least 12 characters" }
        val browser = browserJson.toByteArray(Charsets.UTF_8)
        val vault = vaultJson.toByteArray(Charsets.UTF_8)
        require(browser.isNotEmpty() && browser.size <= MAX_PAYLOAD_BYTES) { "Browser sync payload is empty or too large" }
        require(vault.size <= MAX_PAYLOAD_BYTES) { "Vault sync payload is too large" }
        val salt = ByteArray(16).also(random::nextBytes)
        val dataKey = ByteArray(KEY_BYTES).also(random::nextBytes)
        try {
            val wrappingKey = deriveKey(passphrase, salt, ITERATIONS)
            try {
                val wrapped = encryptField(wrappingKey, dataKey, "nova-sync-wrapped-key-v1")
                return EncryptedSyncBundle(
                    FORMAT, KDF, ITERATIONS, encoder.encodeToString(salt), wrapped,
                    encryptField(dataKey, browser, "nova-sync-browser-v1"),
                    encryptField(dataKey, vault, "nova-sync-vault-v1")
                )
            } finally {
                wrappingKey.fill(0)
            }
        } finally {
            dataKey.fill(0)
            browser.fill(0)
            vault.fill(0)
        }
    }

    fun decrypt(bundle: EncryptedSyncBundle, passphrase: CharArray): Pair<String, String> {
        require(bundle.format == FORMAT && bundle.kdf == KDF) { "Unsupported sync bundle format" }
        require(bundle.iterations in 150_000..500_000) { "Unsafe sync key-derivation parameters" }
        require(passphrase.size >= 12) { "Sync recovery passphrase is invalid" }
        val salt = decode(bundle.salt, 16, 16)
        val wrappingKey = deriveKey(passphrase, salt, bundle.iterations)
        val dataKey = try { decryptField(wrappingKey, bundle.wrappedKey, "nova-sync-wrapped-key-v1") }
            finally { wrappingKey.fill(0) }
        require(dataKey.size == KEY_BYTES) { "Invalid wrapped sync key" }
        val browserBytes = decryptField(dataKey, bundle.browser, "nova-sync-browser-v1")
        try {
            val vaultBytes = decryptField(dataKey, bundle.vault, "nova-sync-vault-v1")
            try {
                require(browserBytes.isNotEmpty() && browserBytes.size <= MAX_PAYLOAD_BYTES && vaultBytes.size <= MAX_PAYLOAD_BYTES) {
                    "Invalid sync payload size"
                }
                return String(browserBytes, Charsets.UTF_8) to String(vaultBytes, Charsets.UTF_8)
            } finally {
                vaultBytes.fill(0)
            }
        } finally {
            browserBytes.fill(0)
            dataKey.fill(0)
        }
    }

    /** Decrypts only browser data; the separately encrypted password-vault payload is never opened. */
    fun decryptBrowser(bundle: EncryptedSyncBundle, passphrase: CharArray): String {
        val dataKey = unwrapDataKey(bundle, passphrase)
        val bytes = try { decryptField(dataKey, bundle.browser, "nova-sync-browser-v1") }
            finally { dataKey.fill(0) }
        return try {
            require(bytes.isNotEmpty() && bytes.size <= MAX_PAYLOAD_BYTES) { "Invalid browser sync payload size" }
            String(bytes, Charsets.UTF_8)
        } finally { bytes.fill(0) }
    }

    /** Re-encrypts the browser snapshot while retaining the remote vault ciphertext unchanged. */
    fun replaceBrowser(bundle: EncryptedSyncBundle, browserJson: String, passphrase: CharArray): EncryptedSyncBundle {
        val bytes = browserJson.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= MAX_PAYLOAD_BYTES) { "Browser sync payload is empty or too large" }
        val dataKey = unwrapDataKey(bundle, passphrase)
        return try { bundle.copy(browser = encryptField(dataKey, bytes, "nova-sync-browser-v1")) }
            finally { dataKey.fill(0); bytes.fill(0) }
    }

    private fun unwrapDataKey(bundle: EncryptedSyncBundle, passphrase: CharArray): ByteArray {
        require(bundle.format == FORMAT && bundle.kdf == KDF) { "Unsupported sync bundle format" }
        require(bundle.iterations in 150_000..500_000) { "Unsafe sync key-derivation parameters" }
        require(passphrase.size >= 12) { "Sync recovery passphrase is invalid" }
        val salt = decode(bundle.salt, 16, 16)
        val wrappingKey = deriveKey(passphrase, salt, bundle.iterations)
        val dataKey = try { decryptField(wrappingKey, bundle.wrappedKey, "nova-sync-wrapped-key-v1") }
            finally { wrappingKey.fill(0) }
        require(dataKey.size == KEY_BYTES) { dataKey.fill(0); "Invalid wrapped sync key" }
        return dataKey
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BYTES * 8)
        return try { SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    private fun encryptField(key: ByteArray, clear: ByteArray, aad: String): EncryptedSyncField {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return EncryptedSyncField(encoder.encodeToString(iv), encoder.encodeToString(cipher.doFinal(clear)))
    }

    private fun decryptField(key: ByteArray, field: EncryptedSyncField, aad: String): ByteArray {
        val iv = decode(field.iv, 12, 12)
        val ciphertext = decode(field.ciphertext, 16, MAX_PAYLOAD_BYTES + 64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    private fun decode(value: String, min: Int, max: Int): ByteArray {
        val bytes = decoder.decode(value)
        require(bytes.size in min..max) { "Malformed encrypted sync field" }
        return bytes
    }
}
