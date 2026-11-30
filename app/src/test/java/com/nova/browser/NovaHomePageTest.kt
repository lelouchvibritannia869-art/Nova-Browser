package com.nova.browser

import com.nova.browser.data.SearchProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NovaHomePageTest {
    @Test fun startPageIsLocalAndUsesSelectedSearchProvider() {
        val uri = NovaHomePage.dataUri(SearchProvider.PERPLEXITY)
        assertTrue(uri.startsWith("data:text/html;base64,"))
        val html = String(Base64.getDecoder().decode(uri.substringAfter(',')), Charsets.UTF_8)
        assertTrue(html.contains("NOVA"))
        assertTrue(html.contains("action=\"https://www.perplexity.ai/search\""))
        assertTrue(html.contains("name=\"q\""))
        assertTrue(html.contains("https://www.youtube.com/"))
        assertTrue(html.contains("https://github.com/"))
    }
}
