package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultOriginTest {
    @Test fun canonicalizesHostAndRemovesDefaultPortAndPath() {
        assertEquals("https://example.com", VaultOrigin.normalize("HTTPS://Example.COM:443/login?next=1"))
        assertNull(VaultOrigin.normalize("http://Example.com:80/path"))
    }

    @Test fun legacyHttpOriginsAreCanonicalizedOnlyForRestore() {
        assertEquals("http://example.com", VaultOrigin.normalizeForRestore("HTTP://Example.COM:80/login"))
        assertEquals("http://example.com:8080", VaultOrigin.normalizeForRestore("http://Example.COM:8080/login"))
        assertNull(VaultOrigin.normalize("http://example.com/login"))
    }

    @Test fun rejectsHttpOriginsEvenWhenTheHostIsValid() {
        assertNull(VaultOrigin.normalize("http://example.com/login"))
        assertNull(VaultOrigin.normalize("HTTP://example.com:8080/login"))
    }

    @Test fun preservesNonDefaultPort() {
        assertEquals("https://example.com:8443", VaultOrigin.normalize("https://EXAMPLE.com:8443/sign-in"))
    }

    @Test fun convertsInternationalizedDomainToAscii() {
        assertEquals("https://xn--bcher-kva.example", VaultOrigin.normalize("https://bücher.example/login"))
    }

    @Test fun rejectsUnsafeOrMalformedOrigins() {
        assertNull(VaultOrigin.normalize("javascript:alert(1)"))
        assertNull(VaultOrigin.normalize("file:///etc/passwd"))
        assertNull(VaultOrigin.normalize("https://user:secret@example.com"))
        assertNull(VaultOrigin.normalize("https://"))
        assertNull(VaultOrigin.normalize("https://example.com:70000"))
    }
}
