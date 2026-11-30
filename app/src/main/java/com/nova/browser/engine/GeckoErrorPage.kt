package com.nova.browser.engine

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** A small local error document returned to GeckoView for failed navigations. */
object GeckoErrorPage {
    fun dataUri(): String {
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Unable to load page</title>
<style>
:root { color-scheme: light dark; font-family: system-ui, sans-serif; }
body { margin: 0; min-height: 100vh; display: grid; place-items: center; background: Canvas; color: CanvasText; }
main { max-width: 34rem; padding: 2rem; }
h1 { font-size: 1.35rem; }
p { line-height: 1.55; opacity: .82; }
</style>
</head>
<body><main><h1>Unable to load this page</h1><p>Nova could not load this address. Check your connection, then use the browser's reload button to try again.</p></main></body>
</html>"""
        val encoded = URLEncoder.encode(html, StandardCharsets.UTF_8.name()).replace("+", "%20")
        return "data:text/html;charset=utf-8,$encoded"
    }
}
