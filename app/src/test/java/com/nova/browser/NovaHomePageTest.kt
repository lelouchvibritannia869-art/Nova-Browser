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
        assertTrue(page.contains("Search or enter address"))
        assertTrue(page.contains("Quick access"))
        assertTrue(page.contains("Wikipedia"))
        assertTrue(page.contains("Perplexity"))
        assertTrue(page.contains("--accent:#9B86C8"))
        assertTrue(page.contains("prefers-reduced-motion"))
    }

    @Test fun searchMovesToTopAndShowsLiveRecommendationsWithoutGoButton() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("search-suggestions"))
        assertTrue(page.contains(".search-wrap{position:relative"))
        assertTrue(page.contains("position:absolute"))
        assertTrue(page.contains("latest news"))
        assertTrue(page.contains("input.addEventListener"))
        assertTrue(!page.contains("type=\"submit\""))
    }

    @Test fun searchBarOffersVoiceSearchAndGoogleLensActions() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("voice-search"))
        assertTrue(page.contains("Voice search"))
        assertTrue(page.contains("lens-search"))
        assertTrue(page.contains("2.6"))
        assertTrue(page.contains("#9B86C8"))
        assertTrue(page.contains("<circle"))
        assertTrue(page.contains("https://lens.google.com/upload"))
        assertTrue(page.contains("id=\"voice-search\""))
        assertTrue(page.contains("id=\"lens-search\""))
        assertTrue(page.contains("class=\"search-action\""))
        assertTrue(page.contains("width:36px"))
        assertTrue(page.contains("SpeechRecognition"))
        assertTrue(page.contains("Google Lens"))
    }

    @Test fun startPageKeepsThemePalettesAndProviderLabel() {
        val dark = html(SearchProvider.PERPLEXITY, HomePageTheme.MIDNIGHT)
        val light = html(SearchProvider.PERPLEXITY, HomePageTheme.LIGHT)
        assertTrue(dark.contains("--bg:#17151D"))
        assertTrue(light.contains("--bg:#F5F4F8"))
        assertTrue(dark.contains("action=\"https://www.perplexity.ai/search\""))
    }
    @Test fun offline2048UsesNativeValidatedNetworkStateAndConnectionEvents() {
        val offlinePage = String(Base64.getDecoder().decode(
            NovaHomePage.dataUri(SearchProvider.PERPLEXITY, offlineAtLoad = true).substringAfter(',')
        ), Charsets.UTF_8)
        assertTrue(offlinePage.contains("nativeOffline=true"))
        assertTrue(offlinePage.contains("window.__novaSetNativeOnline=function(online)"))
        assertTrue(offlinePage.contains("nativeOffline=!online"))
    }

    @Test fun offline2048OnlyAppearsWhenTheBrowserIsOffline() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("id=\"offline-game\""))
        assertTrue(page.contains("navigator.onLine===false"))
        assertTrue(page.contains("window.addEventListener('offline',updateConnectionUi)"))
        assertTrue(page.contains("window.addEventListener('online',updateConnectionUi)"))
        assertTrue(page.contains("body.offline .offline-game{display:block}"))
        assertTrue(page.contains("body.offline #online-home-content{display:none}"))
        assertTrue(page.contains("Play till you wait for the website to load"))
    }

    @Test fun offline2048UsesUniformNovaPurpleAndSwipeInput() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("background:#A77BE0"))
        assertTrue(page.contains("touch-action:none"))
        assertTrue(page.contains("pointerdown"))
        assertTrue(page.contains("pointerup"))
        assertTrue(page.contains("id=\"game-board\""))
        assertTrue(page.contains("id=\"new-game\""))
        assertTrue(page.contains("Nova2048Engine.create()"))
        assertTrue(page.contains("nova2048best:"))
        assertTrue(!page.contains("localStorage.getItem('nova-2048-best')"))
    }

    @Test fun gameOverAnimationKeepsBoardFixedAndMovesNewGameBelowMessage() {
        val page = html(SearchProvider.PERPLEXITY)
        assertTrue(page.contains("Game Over!"))
        assertTrue(page.contains("game-actions.ended .game-over"))
        assertTrue(page.contains("game-actions.ended .new-game{transform:translateY(57px)}"))
        assertTrue(page.contains(".game-actions.ended{height:104px}"))
        assertTrue(page.contains("aspect-ratio:1"))
        assertTrue(page.contains("translateY(57px)"))
    }

}
