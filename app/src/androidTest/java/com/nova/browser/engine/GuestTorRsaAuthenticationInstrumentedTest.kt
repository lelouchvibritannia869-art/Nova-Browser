package com.nova.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GuestTorRsaAuthenticationInstrumentedTest {
    @Test
    fun androidCryptoProvidersCompleteRsaAndAesGcmBootstrap() {
        val relay = GuestTorRsaRelayAuthenticator()
        val client = GuestTorRsaClientSession()
        try {
            val credentials = client.authenticate(relay)
            assertTrue(credentials.username.matches(Regex("[0-9a-f]{64}")))
            assertTrue(credentials.password.matches(Regex("[0-9a-f]{64}")))
        } finally {
            client.close()
            relay.close()
        }
    }
}
