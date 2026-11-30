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
}
