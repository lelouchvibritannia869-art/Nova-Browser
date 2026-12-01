package com.nova.browser.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URL
import java.net.HttpURLConnection

class AiRequestCancellationTest {
    private class FakeConnection(url: URL) : HttpURLConnection(url) {
        var disconnected = false
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun connect() { connected = true }
    }

    @Test fun cancelDisconnectsTheAttachedProviderConnection() {
        val token = AiRequestCancellation()
        val connection = FakeConnection(URL("https://provider.example"))
        token.attach(connection)
        assertFalse(connection.disconnected)
        token.cancel()
        assertTrue(connection.disconnected)
        assertThrows(IOException::class.java) { token.throwIfCancelled() }
    }

    @Test fun attachingAfterCancellationFailsClosed() {
        val token = AiRequestCancellation()
        token.cancel()
        val connection = FakeConnection(URL("https://provider.example"))
        assertThrows(IOException::class.java) { token.attach(connection) }
        assertTrue(connection.disconnected)
    }
}
