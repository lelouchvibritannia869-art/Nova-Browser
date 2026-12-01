package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NovaHomePageTest {
    private fun html(theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val uri = NovaHomePage.dataUri(SearchProvider.PERPLEXITY, theme)
        assertTrue(uri.startsWith("data:text/html;base64,"))
        return String(Base64.getDecoder().decode(uri.substringAfter(',')), Charsets.UTF_8)
    }

    @Test fun startPageIsLocalAndUsesSelectedSearchProvider() {
        val page = html()
        assertTrue(page.contains("NOVA"))
        assertTrue(page.contains("action=\"https://www.perplexity.ai/search\""))
        assertTrue(page.contains("name=\"q\""))
        assertTrue(page.contains("https://www.youtube.com/"))
        assertTrue(page.contains("https://github.com/"))
    }

    @Test fun primarySearchButtonUsesPurpleInEveryTheme() {
        listOf(HomePageTheme.KALI_DRAGON, HomePageTheme.MIDNIGHT, HomePageTheme.LIGHT).forEach { theme ->
            val page = html(theme)
            assertTrue("Purple primary action missing for $theme", page.contains("--primary:#7C3AED"))
            assertTrue("Search button styling missing for $theme", page.contains("background:var(--primary)"))
        }
    }

    @Test fun premiumStartPageKeepsResponsiveShortcutsAndAccessibleSearch() {
        val page = html(HomePageTheme.LIGHT)
        assertTrue(page.contains("<meta name=\"viewport\""))
        assertTrue(page.contains("@media(max-width:420px)"))
        assertTrue(page.contains("aria-label=\"Search or enter a website\""))
        assertTrue(page.contains("prefers-reduced-motion:reduce"))
        assertTrue(page.contains("Wikipedia"))
        assertTrue(page.contains("Perplexity"))
    }
}
