package com.nova.browser.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Small RSS reader. Requests are made only after the user opens the feed. */
object NewsFeedRepository {
    enum class Feed(val label: String, val query: String, val locale: String) {
        INDIA("India news", "India when:1d", "en-IN"),
        WORLD("World news", "world news when:1d", "en-IN"),
        SPORTS("Sports", "sports India when:1d", "en-IN"),
        CRICKET("Cricket", "cricket when:1d", "en-IN")
    }

    data class Story(val title: String, val url: String, val source: String, val published: String)

    fun feedUrl(feed: Feed): String = "https://news.google.com/rss/search?q=${URLEncoder.encode(feed.query, "UTF-8")}&hl=${feed.locale}&gl=IN&ceid=IN:en"

    fun fetch(feed: Feed, limit: Int = 20): List<Story> {
        val connection = URL(feedUrl(feed)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "NovaBrowser/1.0 (RSS reader)")
            connection.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml")
            if (connection.responseCode !in 200..299) throw java.io.IOException("News feed returned HTTP ${connection.responseCode}")
            val parser = Xml.newPullParser()
            parser.setInput(connection.inputStream, "UTF-8")
            val stories = mutableListOf<Story>()
            var inItem = false
            var tag = ""
            var title = ""
            var link = ""
            var source = ""
            var published = ""
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT && stories.size < limit.coerceIn(1, 40)) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name
                        if (tag == "item") { inItem = true; title = ""; link = ""; source = ""; published = "" }
                    }
                    XmlPullParser.TEXT -> if (inItem) when (tag) {
                        "title" -> title += parser.text
                        "link" -> link += parser.text
                        "source" -> source += parser.text
                        "pubDate" -> published += parser.text
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "item" && inItem) {
                        if (title.isNotBlank() && link.startsWith("https://")) stories += Story(title.trim(), link.trim(), source.trim(), published.trim())
                        inItem = false
                    } else if (parser.name == tag) tag = ""
                }
                event = parser.next()
            }
            return stories
        } finally { connection.disconnect() }
    }
}
