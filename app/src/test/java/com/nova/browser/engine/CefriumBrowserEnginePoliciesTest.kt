package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumBrowserEnginePoliciesTest {
    @Test
    fun mainFrameAlwaysUsesHtmlMimeType() {
        assertEquals("text/html", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/app.js", true))
    }

    @Test
    fun mapsCommonOfflineResourceTypes() {
        assertEquals("text/css", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/site.css?v=2", false))
        assertEquals("application/javascript", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/app.mjs#bundle", false))
        assertEquals("application/json", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/data.map", false))
        assertEquals("image/svg+xml", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/icon.svg", false))
        assertEquals("application/wasm", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/module.wasm", false))
    }

    @Test
    fun unknownResourceTypeUsesSafeBinaryFallback() {
        assertEquals("application/octet-stream", CefriumBrowserEnginePolicies.mimeTypeForUrl("https://example.com/blob.unknownext", false))
    }

    @Test
    fun acceptsOnlyHttpUrlsWithHosts() {
        assertTrue(CefriumBrowserEnginePolicies.isHttpUrl("https://example.com/path"))
        assertTrue(CefriumBrowserEnginePolicies.isHttpUrl("http://127.0.0.1:8080/"))
        assertFalse(CefriumBrowserEnginePolicies.isHttpUrl("file:///tmp/page.html"))
        assertFalse(CefriumBrowserEnginePolicies.isHttpUrl("javascript:alert(1)"))
        assertFalse(CefriumBrowserEnginePolicies.isHttpUrl("https:///missing-host"))
        assertFalse(CefriumBrowserEnginePolicies.isHttpUrl("not a url"))
    }

    @Test
    fun preservesOrBuildsDnsTemplates() {
        assertEquals("https://dns.example/dns-query{?dns}", CefriumBrowserEnginePolicies.toDnsTemplate(" https://dns.example/dns-query{?dns} "))
        assertEquals("https://dns.example/dns-query/{dns}", CefriumBrowserEnginePolicies.toDnsTemplate("https://dns.example/dns-query/{dns}"))
        assertEquals("https://dns.example/resolve?format=json&dns={dns}", CefriumBrowserEnginePolicies.toDnsTemplate("https://dns.example/resolve?format=json"))
        assertEquals("https://dns.example/dns-query{?dns}", CefriumBrowserEnginePolicies.toDnsTemplate("https://dns.example/dns-query"))
    }
}
