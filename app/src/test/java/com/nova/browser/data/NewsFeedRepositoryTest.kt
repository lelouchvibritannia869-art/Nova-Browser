package com.nova.browser.data

import org.junit.Assert.assertTrue
import org.junit.Test

class NewsFeedRepositoryTest {
    @Test fun feedUrlsUseHttpsAndIndiaLocale() {
        NewsFeedRepository.Feed.values().forEach { feed ->
            val url = NewsFeedRepository.feedUrl(feed)
            assertTrue(url.startsWith("https://news.google.com/rss/search?"))
            assertTrue(url.contains("hl=${feed.locale}"))
            assertTrue(url.contains("gl=IN"))
            assertTrue(url.contains("ceid=IN:en"))
        }
    }
    @Test fun sportsFeedsAreDistinctFromGeneralHeadlines() {
        assertTrue(NewsFeedRepository.Feed.SPORTS.query.contains("sports"))
        assertTrue(NewsFeedRepository.Feed.CRICKET.query.contains("cricket"))
        assertTrue(NewsFeedRepository.feedUrl(NewsFeedRepository.Feed.SPORTS) != NewsFeedRepository.feedUrl(NewsFeedRepository.Feed.INDIA))
    }
}
