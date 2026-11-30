package com.nova.browser.engine

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoErrorPageTest {
    @Test fun createsALocalNonHttpErrorDocument() {
        val uri = GeckoErrorPage.dataUri()
        assertTrue(uri.startsWith("data:text/html;charset=utf-8,"))
        val html = URLDecoder.decode(uri.substringAfter(','), StandardCharsets.UTF_8.name())
        assertTrue(html.contains("Unable to load this page"))
        assertTrue(html.contains("reload button"))
    }
}
