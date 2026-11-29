package com.nova.browser

import com.nova.browser.data.SearchProvider
import java.util.Base64

/** A self-contained Nova start page rendered locally by the active Gecko session. */
object NovaHomePage {
    fun dataUri(provider: SearchProvider): String {
        val action = provider.template.substringBefore("?q=")
        val safeAction = action.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="theme-color" content="#101010"><title>Nova</title>
<style>
*{box-sizing:border-box}body{margin:0;min-height:100vh;background:#101010;color:#f5f5f5;font:16px system-ui,sans-serif;display:grid;place-items:center}
main{width:min(720px,92vw);text-align:center;padding:34px 18px}.logo{font-size:clamp(56px,15vw,92px);font-weight:850;letter-spacing:.12em;color:#fff}
.tagline{color:#aaa;margin:0 0 30px}.search{display:flex;gap:8px;width:100%;max-width:640px;margin:auto}
input{min-width:0;flex:1;border:1px solid #444;border-radius:13px;background:#242424;color:#fff;padding:15px;font:inherit;outline:none}
input:focus{border-color:#888}button{border:0;border-radius:12px;background:#dedede;color:#111;padding:0 20px;font:600 15px system-ui}
.shortcuts{display:flex;flex-wrap:wrap;justify-content:center;gap:12px;margin-top:34px}.shortcuts a{min-width:88px;text-decoration:none;color:#eee;background:#222;border:1px solid #333;border-radius:12px;padding:13px 15px}
.shortcuts a:active{background:#333}.hint{color:#777;font-size:12px;margin-top:26px}
</style></head>
<body><main><div class="logo">NOVA</div><p class="tagline">One browser. Every device.</p>
<form class="search" action="$safeAction" method="get"><input name="q" type="search" autocomplete="off" placeholder="Search the web or enter an address" aria-label="Search the web"><button type="submit">Search</button></form>
<nav class="shortcuts" aria-label="Quick links">
<a href="https://www.youtube.com/">YouTube</a><a href="https://www.wikipedia.org/">Wikipedia</a><a href="https://github.com/">GitHub</a><a href="https://www.perplexity.ai/">Perplexity</a>
</nav><p class="hint">Search provider: ${provider.label}</p></main></body></html>"""
        val encoded = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        return "data:text/html;base64,$encoded"
    }
}
