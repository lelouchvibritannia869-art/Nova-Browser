package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecoverableSyncCryptoTest {
    @Test fun encryptsAndDecryptsOnAnotherDeviceCompatibleEnvelope() {
        val browser = "{\"bookmarks\":[{\"url\":\"https://example.com\"}]}"
        val vault = "{\"credentials\":[]}"
        val bundle = RecoverableSyncCrypto.encrypt(browser, vault, "correct-horse-battery".toCharArray())
        assertEquals(RecoverableSyncCrypto.FORMAT, bundle.format)
        val (restoredBrowser, restoredVault) = RecoverableSyncCrypto.decrypt(bundle, "correct-horse-battery".toCharArray())
        assertEquals(browser, restoredBrowser)
        assertEquals(vault, restoredVault)
    }

    @Test fun wrongPassphraseCannotDecryptBundle() {
        val bundle = RecoverableSyncCrypto.encrypt("{\"tabs\":[]}", "{}", "correct-horse-battery".toCharArray())
        assertThrows(Exception::class.java) {
            RecoverableSyncCrypto.decrypt(bundle, "different-passphrase".toCharArray())
        }
    }

    @Test fun eachEncryptionUsesFreshSaltAndCiphertext() {
        val one = RecoverableSyncCrypto.encrypt("{}", "{}", "correct-horse-battery".toCharArray())
        val two = RecoverableSyncCrypto.encrypt("{}", "{}", "correct-horse-battery".toCharArray())
        assertNotEquals(one.salt, two.salt)
        assertNotEquals(one.browser.ciphertext, two.browser.ciphertext)
    }
    @Test fun browserOnlyUpdatePreservesEncryptedVaultPayload() {
        val originalBrowser = "{\"bookmarks\":[],\"history\":[]}"
        val originalVault = "{\"version\":1,\"credentials\":[{\"username\":\"user\"}]}"
        val passphrase = "correct-horse-battery".toCharArray()
        val original = RecoverableSyncCrypto.encrypt(originalBrowser, originalVault, passphrase)
        val changedBrowser = "{\"bookmarks\":[{\"url\":\"https://nova.example\"}]}"
        val updated = RecoverableSyncCrypto.replaceBrowser(original, changedBrowser, passphrase)
        assertEquals(original.wrappedKey, updated.wrappedKey)
        assertEquals(original.vault, updated.vault)
        assertEquals(changedBrowser, RecoverableSyncCrypto.decryptBrowser(updated, passphrase))
        val (restoredBrowser, restoredVault) = RecoverableSyncCrypto.decrypt(updated, passphrase)
        assertEquals(changedBrowser, restoredBrowser)
        assertEquals(originalVault, restoredVault)
    }

    @Test fun browserOnlyUpdateRejectsWrongPassphrase() {
        val bundle = RecoverableSyncCrypto.encrypt("{}", "{}", "correct-horse-battery".toCharArray())
        assertThrows(Exception::class.java) {
            RecoverableSyncCrypto.replaceBrowser(bundle, "{\"history\":[]}", "different-passphrase".toCharArray())
        }
    }

}
