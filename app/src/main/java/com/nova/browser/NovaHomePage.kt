package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import java.util.Base64

/** A self-contained Nova start page rendered locally by the active Gecko session. */
object NovaHomePage {
    fun dataUri(provider: SearchProvider, theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val action = provider.template.substringBefore("?q=")
        val safeAction = action.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val palette = when (theme) {
            HomePageTheme.KALI_DRAGON -> "--bg:#090909;--fg:#f5f5f5;--muted:#aaa;--panel:#191919;--border:#353535;--accent:#d6d6d6;--mark:rgba(125,0,0,.18)"
            HomePageTheme.MIDNIGHT -> "--bg:#101827;--fg:#f2f6ff;--muted:#aab8ce;--panel:#1b2940;--border:#35445d;--accent:#a9c8ff;--mark:rgba(58,104,180,.16)"
            HomePageTheme.LIGHT -> "--bg:#f4f5f7;--fg:#17191d;--muted:#5c626d;--panel:#fff;--border:#d7dbe1;--accent:#222;--mark:rgba(40,50,70,.07)"
        }
        val mark = if (theme == HomePageTheme.KALI_DRAGON) "<div class=\"dragon\" aria-hidden=\"true\">🐉</div>" else ""
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="theme-color" content="#090909"><title>Nova</title>
<style>
:root{$palette}*{box-sizing:border-box}body{position:relative;overflow:hidden;margin:0;min-height:100vh;background:radial-gradient(ellipse at 50% 30%,var(--mark),transparent 65%),var(--bg);color:var(--fg);font:16px system-ui,sans-serif;display:grid;place-items:center}
main{position:relative;z-index:1;width:min(720px,92vw);text-align:center;padding:34px 18px}.logo{font-size:clamp(56px,15vw,92px);font-weight:850;letter-spacing:.12em;color:var(--fg)}
.tagline{color:var(--muted);margin:0 0 30px}.search{display:flex;gap:8px;width:100%;max-width:640px;margin:auto}
input{min-width:0;flex:1;border:1px solid var(--border);border-radius:13px;background:var(--panel);color:var(--fg);padding:15px;font:inherit;outline:none}
input:focus{border-color:var(--accent)}button{border:0;border-radius:12px;background:var(--accent);color:var(--bg);padding:0 20px;font:600 15px system-ui}
.shortcuts{display:flex;flex-wrap:wrap;justify-content:center;gap:12px;margin-top:34px}.shortcuts a{min-width:88px;text-decoration:none;color:var(--fg);background:var(--panel);border:1px solid var(--border);border-radius:12px;padding:13px 15px}
.shortcuts a:active{filter:brightness(1.15)}.hint{color:var(--muted);font-size:12px;margin-top:26px}.dragon{position:fixed;right:4vw;bottom:2vh;font-size:clamp(80px,22vw,220px);opacity:.12;filter:grayscale(1);pointer-events:none}
</style></head>
<body>$mark<main><div class="logo">NOVA</div><p class="tagline">One browser. Every device.</p>
<form class="search" action="$safeAction" method="get"><input name="q" type="search" autocomplete="off" placeholder="Search the web" aria-label="Search the web"><button type="submit">Search</button></form>
<nav class="shortcuts" aria-label="Quick links">
<a href="https://www.youtube.com/">YouTube</a><a href="https://www.wikipedia.org/">Wikipedia</a><a href="https://github.com/">GitHub</a><a href="https://www.perplexity.ai/">Perplexity</a>
</nav><p class="hint">Search provider: ${provider.label}</p></main></body></html>"""
        val encoded = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        return "data:text/html;base64,$encoded"
    }
}
