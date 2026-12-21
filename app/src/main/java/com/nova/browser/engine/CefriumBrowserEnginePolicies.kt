package com.nova.browser.engine

import java.net.URI
import java.net.URLConnection
import java.util.Locale

/** Pure URL and content-type decisions used by Cefrium's navigation and offline archive paths. */
internal object CefriumBrowserEnginePolicies {
    fun mimeTypeForUrl(url: String, isMainFrame: Boolean): String {
        if (isMainFrame) return "text/html"
        val path = url.substringBefore('?').substringBefore('#')
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (extension) {
            "css" -> "text/css"
            "js", "mjs" -> "application/javascript"
            "json", "map" -> "application/json"
            "svg" -> "image/svg+xml"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "html", "htm" -> "text/html"
            else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
        }
    }

    fun isHttpUrl(value: String): Boolean = runCatching {
        URI(value).let {
            it.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && !it.host.isNullOrBlank()
        }
    }.getOrDefault(false)

    fun toDnsTemplate(endpoint: String): String {
        val value = endpoint.trim()
        return when {
            value.contains("{?dns}") || value.contains("{dns}") -> value
            value.contains("?") -> "$value&dns={dns}"
            else -> "$value{?dns}"
        }
    }
}