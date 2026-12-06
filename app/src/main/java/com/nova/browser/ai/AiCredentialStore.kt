package com.nova.browser.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Provider API keys are encrypted locally; they are sent only to the provider selected by the user. */
class AiCredentialStore(context: Context) {
    private val appContext = context.applicationContext
    private val storageFile = File(appContext.noBackupFilesDir, "nova-ai-provider-keys.enc")
    private val lockFile = File(appContext.noBackupFilesDir, "nova-ai-provider-keys.lock")
    private val legacyPrefs = appContext.getSharedPreferences("nova_ai_credentials", Context.MODE_PRIVATE)

    fun saveKey(provider: AiProvider, apiKey: CharArray) {
        require(apiKey.size >= 12) { "API key looks too short" }
        val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(apiKey))
        val clear = ByteArray(encoded.remaining()).also(encoded::get)
        try {
            withStoreLock {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key())
                cipher.updateAAD(provider.name.toByteArray(Charsets.UTF_8))
                val envelope = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(clear)
                val entries = readEntries()
                entries[provider.name] = Base64.encodeToString(envelope, Base64.NO_WRAP)
                writeEntries(entries)
            }
        } finally {
            clear.fill(0)
        }
    }

    fun getKey(provider: AiProvider): CharArray? {
        val value = withStoreLock { readEntries()[provider.name] } ?: return null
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
            } finally {
                clear.fill(0)
            }
        }.getOrElse { null }
    }

    fun hasKey(provider: AiProvider): Boolean = runCatching {
        withStoreLock { readEntries().containsKey(provider.name) }
    }.getOrDefault(false)

    fun removeKey(provider: AiProvider) {
        withStoreLock {
            val entries = readEntries()
            if (entries.remove(provider.name) != null) writeEntries(entries)
        }
    }

    /** A JVM lock plus an OS file lock serializes instances in one process and across Android processes. */
    private fun <T> withStoreLock(block: () -> T): T = synchronized(PROCESS_LOCK) {
        check(lockFile.parentFile?.let { it.mkdirs() || it.isDirectory } == true) { "Could not create the private credential directory." }
        java.io.RandomAccessFile(lockFile, "rw").use { lock ->
            lock.channel.lock().use { block() }
        }
    }

    private fun readEntries(): MutableMap<String, String> {
        if (storageFile.isFile) {
            return runCatching {
                val json = JSONObject(storageFile.readText(Charsets.UTF_8))
                val entries = linkedMapOf<String, String>()
                val keys = json.keys()
                while (keys.hasNext()) {
                    val name = keys.next()
                    json.optString(name, null)?.takeIf { it.isNotBlank() }?.let { entries[name] = it }
                }
                entries
            }.getOrDefault(linkedMapOf())
        }

        // Migrate the earlier encrypted SharedPreferences file once, under the same cross-process lock.
        val migrated = linkedMapOf<String, String>()
        AiProvider.values().forEach { provider ->
            legacyPrefs.getString(provider.name, null)?.let { migrated[provider.name] = it }
        }
        if (migrated.isNotEmpty()) {
            writeEntries(migrated)
            check(legacyPrefs.edit().clear().commit()) { "Could not finish credential migration." }
        }
        return migrated
    }

    private fun writeEntries(entries: Map<String, String>) {
        val parent = storageFile.parentFile ?: error("Credential storage directory is unavailable.")
        check(parent.mkdirs() || parent.isDirectory) { "Could not create the private credential directory." }
        val temporary = File(parent, "${storageFile.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                val json = JSONObject().apply { entries.forEach { (name, value) -> put(name, value) } }
                output.write(json.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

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
        val PROCESS_LOCK = Any()
        const val KEY_ALIAS = "nova.ai.provider.keys.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
