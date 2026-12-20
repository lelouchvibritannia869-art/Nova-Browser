package com.nova.browser.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM encrypted private file storage; the key never leaves Android Keystore. */
internal class AiEncryptedStore(context: Context, private val name: String, private val alias: String) {
    private val dir = File(context.applicationContext.noBackupFilesDir, "nova-ai-private")
    private val file = File(dir, name)
    @Synchronized fun read(): ByteArray? = runCatching {
        if (!file.isFile || file.length() !in 29..MAX_BYTES.toLong()) return null
        val bytes = file.readBytes(); val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.doFinal(bytes.copyOfRange(12, bytes.size))
    }.getOrNull()
    @Synchronized fun write(data: ByteArray) {
        require(data.size <= MAX_BYTES); check(dir.mkdirs() || dir.isDirectory)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key())
        val temp = File(dir, "$name.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { it.write(cipher.iv + cipher.doFinal(data)); it.fd.sync() }
            try { java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
            catch (_: Exception) { java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        } finally { temp.delete() }
    }
    /** Deletes the encryption key as well as ciphertext so cleared data cannot be recovered. */
    @Synchronized fun clear() {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        if (file.exists()) check(file.delete()) { "Could not delete encrypted AI data." }
    }
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()); generateKey()
        }
    }
    private companion object { const val MAX_BYTES = 256 * 1024 }
}
