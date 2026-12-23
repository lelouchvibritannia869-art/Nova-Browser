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
import org.junit.Assert.assertTrue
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

    @Test fun updatingCredentialPreservesIdentityAndDoesNotDuplicate() {
        val repository = PasswordVaultRepository(context)
        repository.unlock()

        val original = repository.save("https://example.com/login", " user ", "first-password")
        val updated = repository.save("https://example.com/account", "user", "second-password")

        assertEquals(original.id, updated.id)
        assertEquals(original.createdAt, updated.createdAt)
        assertEquals("second-password", updated.password)
        assertEquals(listOf(updated), repository.all())
    }

    @Test fun restoreFiltersUnsafeEntriesAndDeduplicatesCanonicalOrigins() {
        val repository = PasswordVaultRepository(context)
        repository.unlock()

        repository.replaceAll(
            listOf(
                VaultCredential("first", "https://example.com/login", " user ", "first-password", 10L),
                VaultCredential("duplicate", "https://example.com/settings", "user", "second-password", 20L),
                VaultCredential("unsafe", "https://user:secret@example.com", "other", "password", 30L),
                VaultCredential("blank-user", "https://other.example", "  ", "password", 40L),
                VaultCredential("blank-password", "https://third.example", "user", "", 50L)
            )
        )

        val restored = repository.all()
        assertEquals(1, restored.size)
        assertEquals("first", restored.single().id)
        assertEquals("https://example.com", restored.single().origin)
        assertEquals("user", restored.single().username)
    }

    @Test fun removeDeletesOnlyTheRequestedCredential() {
        val repository = PasswordVaultRepository(context)
        repository.unlock()
        val first = repository.save("https://one.example", "one", "first-password")
        val second = repository.save("https://two.example", "two", "second-password")

        repository.remove(first.id)

        assertEquals(listOf(second), repository.all())
    }

    @Test fun vaultMutationsRequireUnlock() {
        val repository = PasswordVaultRepository(context)

        assertThrows(IllegalStateException::class.java) {
            repository.save("https://example.com", "user", "password")
        }
        assertThrows(IllegalStateException::class.java) {
            repository.replaceAll(emptyList())
        }
        assertThrows(IllegalStateException::class.java) {
            repository.remove("missing")
        }
    }

    private fun removeKey() {
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        }
    }
}