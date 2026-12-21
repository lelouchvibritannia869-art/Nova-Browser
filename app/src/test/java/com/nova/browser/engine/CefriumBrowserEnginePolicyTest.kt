package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumBrowserEnginePolicyTest {
    @Test fun mainFrameAlwaysUsesHtmlMimeType() {
        assertEquals("text/html", CefriumBrowserEnginePolicy.mimeTypeForUrl("https://example.com/file.json", true))
    }

    @Test fun knownResourceExtensionsMapToExpectedMimeTypes() {
        assertEquals("text/css", CefriumBrowserEnginePolicy.mimeTypeForUrl("https://example.com/site.css?v=2", false))
        assertEquals("application/javascript", CefriumBrowserEnginePolicy.mimeTypeForUrl("https://example.com/app.mjs#top", false))
        assertEquals("application/wasm", CefriumBrowserEnginePolicy.mimeTypeForUrl("https://example.com/module.wasm", false))
    }

    @Test fun httpValidationRequiresHttpSchemeAndHost() {
        assertTrue(CefriumBrowserEnginePolicy.isHttpUrl("https://example.com/path"))
        assertTrue(CefriumBrowserEnginePolicy.isHttpUrl("HTTP://example.com"))
        assertFalse(CefriumBrowserEnginePolicy.isHttpUrl("file:///tmp/page.html"))
        assertFalse(CefriumBrowserEnginePolicy.isHttpUrl("https:///missing-host"))
    }

    @Test fun dnsTemplatePreservesExistingPlaceholderAndAddsMissingPlaceholder() {
        assertEquals("https://dns.example/dns-query{?dns}", CefriumBrowserEnginePolicy.toDnsTemplate("https://dns.example/dns-query"))
        assertEquals("https://dns.example/dns-query?token=x&dns={dns}", CefriumBrowserEnginePolicy.toDnsTemplate("https://dns.example/dns-query?token=x"))
        assertEquals("https://dns.example/dns-query?dns={dns}", CefriumBrowserEnginePolicy.toDnsTemplate("https://dns.example/dns-query?dns={dns}"))
    }
}
