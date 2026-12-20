package com.nova.browser.data

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PasswordVaultRepositoryInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("nova_password_vault", Context.MODE_PRIVATE)
    private val alias = "nova.password.vault.aes.v1"

    @Before fun clearBefore() { prefs.edit().clear().commit(); removeKey() }
    @After fun clearAfter() { prefs.edit().clear().commit(); removeKey() }

    @Test fun encryptsAtRestAndRequiresUnlock() {
        val repository = PasswordVaultRepository(context)
        assertThrows(IllegalStateException::class.java) { repository.all() }
        repository.unlock()
        val saved = repository.save("https://example.com/login", "vault-user-plain", "vault-password-plain")
        assertEquals("https://example.com", saved.origin)
        val ciphertext = prefs.getString("encrypted_vault_v1", null)
        assertNotNull(ciphertext)
        assertFalse(ciphertext!!.contains("vault-user-plain"))
        assertFalse(ciphertext.contains("vault-password-plain"))
        repository.lock()
        assertThrows(IllegalStateException::class.java) { repository.all() }
        repository.unlock()
        assertEquals(saved, PasswordVaultRepository(context).all().single())
    }

    @Test fun rejectsHttpAndDetectsCiphertextTampering() {
        val repository = PasswordVaultRepository(context)
        repository.unlock()
        assertThrows(IllegalArgumentException::class.java) {
            repository.save("http://example.com", "user", "password")
        }
        repository.save("https://example.com", "user", "test-password")
        val bytes = Base64.decode(prefs.getString("encrypted_vault_v1", null)!!, Base64.NO_WRAP)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        prefs.edit().putString("encrypted_vault_v1", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        assertThrows(Exception::class.java) { repository.all() }
    }

    private fun removeKey() {
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        }
    }
}
