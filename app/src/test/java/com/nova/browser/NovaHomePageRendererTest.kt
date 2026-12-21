package com.nova.browser

import com.nova.browser.data.HomePageTheme
import com.nova.browser.data.SearchProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NovaHomePageRendererTest {
    @Test
    fun rendersConfiguredProviderThemeOfflineStateAndBestScore() {
        val html = decode(
            NovaHomePageRenderer.render(
                provider = SearchProvider.PERPLEXITY,
                theme = HomePageTheme.LIGHT,
                bestScore = 2048,
                offlineAtLoad = true
            )
        )

        assertTrue(html.contains("action=\"https://www.perplexity.ai/search\""))
        assertTrue(html.contains("<meta name=\"theme-color\" content=\"#F5F4F8\">"))
        assertTrue(html.contains("best=2048"))
        assertTrue(html.contains("nativeOffline=true"))
        assertTrue(html.contains("aria-label=\"Offline 2048 game\""))
    }

    @Test
    fun defaultRenderKeepsGoogleAndNovaDarkPalette() {
        val html = decode(NovaHomePageRenderer.render(SearchProvider.GOOGLE))

        assertTrue(html.contains("action=\"https://www.google.com/search\""))
        assertTrue(html.contains("content=\"#17151D\""))
        assertTrue(html.contains("nativeOffline=false"))
    }

    private fun decode(dataUri: String): String {
        assertTrue(dataUri.startsWith("data:text/html;base64,"))
        val encoded = dataUri.substringAfter("data:text/html;base64,")
        return String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
    }
}
