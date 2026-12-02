package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NovaHomePageTest {
    private fun html(provider: SearchProvider, theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val uri = NovaHomePage.dataUri(provider, theme)
        assertTrue(uri.startsWith("data:text/html;base64,"))
        return String(Base64.getDecoder().decode(uri.substringAfter(',')), Charsets.UTF_8)
    }

    @Test fun startPageIsLocalAndUsesSelectedSearchProvider() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("Nova"))
        assertTrue(page.contains("action=\"https://www.perplexity.ai/search\""))
        assertTrue(page.contains("name=\"q\""))
        assertTrue(page.contains("https://www.youtube.com/"))
        assertTrue(page.contains("https://github.com/"))
    }

    @Test fun startPageHasChromeStyleSearchAndQuickAccess() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("Search or enter a website"))
        assertTrue(page.contains("Quick access"))
        assertTrue(page.contains("Wikipedia"))
        assertTrue(page.contains("Perplexity"))
        assertTrue(page.contains("--accent:#A855F7"))
        assertTrue(page.contains("prefers-reduced-motion"))
    }

    @Test fun searchMovesToTopAndShowsLiveRecommendationsWithoutGoButton() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("search-suggestions"))
        assertTrue(page.contains("window.requestAnimationFrame"))
        assertTrue(page.contains("latest news"))
        assertTrue(page.contains("input.addEventListener"))
        assertTrue(!page.contains("<button type="))
    }

    @Test fun searchBarOffersVoiceSearchAndGoogleLensActions() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("voice-search"))
        assertTrue(page.contains("Voice search"))
        assertTrue(page.contains("lens-search"))
        assertTrue(page.contains("2.6"))
        assertTrue(page.contains("#A855F7"))
        assertTrue(page.contains("<circle"))
        assertTrue(page.contains("https://lens.google.com/upload"))
        assertTrue(page.contains("id=\"voice-search\""))
        assertTrue(page.contains("id=\"lens-search\""))
        assertTrue(page.contains("class=\"search-action lens-action\""))
        assertTrue(page.contains("width:calc(100% + 20px)"))
        assertTrue(page.contains("lens-blue"))
        assertTrue(page.contains("lens-red"))
        assertTrue(page.contains("lens-yellow"))
        assertTrue(page.contains("lens-green"))
        assertTrue(page.contains("SpeechRecognition"))
        assertTrue(page.contains("Google Lens"))
    }

    @Test fun startPageKeepsThemePalettesAndProviderLabel() {
        val dark = html(SearchProvider.PERPLEXITY, HomePageTheme.MIDNIGHT)
        val light = html(SearchProvider.PERPLEXITY, HomePageTheme.LIGHT)
        assertTrue(dark.contains("--bg:#101827"))
        assertTrue(light.contains("--bg:#f5f6f8"))
        assertTrue(dark.contains("Searching with <strong>Perplexity</strong>"))
    }
}
