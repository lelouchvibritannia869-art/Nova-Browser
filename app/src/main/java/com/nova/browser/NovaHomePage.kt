package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import java.util.Base64

/** A self-contained Nova start page rendered locally by the active browser session. */
object NovaHomePage {
    fun dataUri(provider: SearchProvider, theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val action = provider.template.substringBefore("?q=")
        val safeAction = escapeHtml(action)
        val safeProvider = escapeHtml(provider.label)
        val palette = when (theme) {
            HomePageTheme.KALI_DRAGON -> "--bg:#101114;--fg:#f5f5f7;--muted:#a6a8b0;--panel:#1d1f25;--border:#343640;--mark:rgba(124,58,237,.13);--tile:#202229"
            HomePageTheme.MIDNIGHT -> "--bg:#101827;--fg:#f2f6ff;--muted:#aab8ce;--panel:#1b2940;--border:#35445d;--mark:rgba(124,58,237,.18);--tile:#202e46"
            HomePageTheme.LIGHT -> "--bg:#f5f6f8;--fg:#202124;--muted:#68707d;--panel:#fff;--border:#e1e4e9;--mark:rgba(124,58,237,.09);--tile:#fff"
        }
        val mark = if (theme == HomePageTheme.KALI_DRAGON) "<div class=\"dragon\" aria-hidden=\"true\">🐉</div>" else ""
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#101114"><title>Nova</title>
<style>
:root{$palette;--accent:#7C3AED;--accent-hover:#6D28D9}*{box-sizing:border-box}
body{position:relative;overflow-x:hidden;margin:0;min-height:100vh;min-height:100svh;background:radial-gradient(ellipse at 50% 22%,var(--mark),transparent 58%),var(--bg);color:var(--fg);font:16px/1.45 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
main{position:relative;z-index:1;width:min(680px,100%);margin:0 auto;padding:clamp(54px,12vh,112px) 22px 42px;text-align:center}
.brand{display:flex;align-items:center;justify-content:center;gap:12px;margin-bottom:9px}.brand-mark{display:grid;place-items:center;width:42px;height:42px;border-radius:15px;background:linear-gradient(145deg,#8B5CF6,#6D28D9);color:#fff;font-size:24px;font-weight:800;box-shadow:0 7px 22px rgba(124,58,237,.25)}
.logo{font-size:clamp(34px,9vw,48px);font-weight:780;letter-spacing:-.055em}.tagline{color:var(--muted);margin:0 0 30px;font-size:14px}
.search{display:flex;align-items:center;gap:10px;width:100%;max-width:620px;margin:0 auto;padding:7px 8px 7px 17px;border:1px solid var(--border);border-radius:999px;background:var(--panel);box-shadow:0 5px 24px rgba(0,0,0,.08);transition:border-color .18s,box-shadow .18s}
.search:focus-within{border-color:var(--accent);box-shadow:0 0 0 3px rgba(124,58,237,.15)}.search-icon{color:var(--muted);font-size:21px;line-height:1}
input{min-width:0;flex:1;border:0;outline:0;background:transparent;color:var(--fg);padding:10px 0;font:inherit;font-size:16px}input::placeholder{color:var(--muted);opacity:1}
.search button{flex:none;border:0;border-radius:999px;background:var(--accent);color:#fff;padding:11px 21px;font:650 14px system-ui,sans-serif;cursor:pointer;transition:background .18s,transform .18s}.search button:active{transform:scale(.97)}.search button:hover{background:var(--accent-hover)}
.provider{margin:13px 0 34px;color:var(--muted);font-size:12px}.provider strong{color:var(--fg);font-weight:600}
.section-title{max-width:560px;margin:0 auto 14px;text-align:left;color:var(--muted);font-size:12px;font-weight:650;letter-spacing:.08em;text-transform:uppercase}
.shortcuts{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;max-width:560px;margin:0 auto}.shortcut{display:flex;min-width:0;flex-direction:column;align-items:center;gap:9px;padding:15px 6px 13px;border:1px solid transparent;border-radius:18px;color:var(--fg);text-decoration:none;transition:background .18s,border-color .18s,transform .18s}.shortcut:hover,.shortcut:focus-visible{background:var(--tile);border-color:var(--border);outline:none}.shortcut:active{transform:scale(.97)}
.shortcut-icon{display:grid;place-items:center;width:48px;height:48px;border:1px solid var(--border);border-radius:16px;background:var(--tile);font-size:19px;font-weight:750}.shortcut-name{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px;font-weight:550}
.footer{margin:44px 0 0;color:var(--muted);font-size:11px}.dragon{position:fixed;right:3vw;bottom:2vh;font-size:clamp(90px,23vw,220px);opacity:.08;filter:grayscale(1);pointer-events:none;z-index:0}
@media(max-width:380px){main{padding-left:15px;padding-right:15px}.shortcuts{gap:4px}.shortcut{padding-left:2px;padding-right:2px}.shortcut-icon{width:44px;height:44px}}
@media(prefers-reduced-motion:reduce){*,*::before,*::after{transition:none!important;scroll-behavior:auto!important}}
</style></head>
<body>$mark<main>
<header><div class="brand"><span class="brand-mark" aria-hidden="true">N</span><div class="logo">Nova</div></div><p class="tagline">A faster place to start browsing</p></header>
<form class="search" action="$safeAction" method="get" role="search"><span class="search-icon" aria-hidden="true">⌕</span><input name="q" type="search" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="Search or enter a website" aria-label="Search the web"><button type="submit">Search</button></form>
<p class="provider">Searching with <strong>$safeProvider</strong></p>
<h2 class="section-title">Quick access</h2>
<nav class="shortcuts" aria-label="Quick access websites">
<a class="shortcut" href="https://www.youtube.com/"><span class="shortcut-icon">▶</span><span class="shortcut-name">YouTube</span></a>
<a class="shortcut" href="https://www.wikipedia.org/"><span class="shortcut-icon">W</span><span class="shortcut-name">Wikipedia</span></a>
<a class="shortcut" href="https://github.com/"><span class="shortcut-icon">GH</span><span class="shortcut-name">GitHub</span></a>
<a class="shortcut" href="https://www.perplexity.ai/"><span class="shortcut-icon">P</span><span class="shortcut-name">Perplexity</span></a>
</nav><p class="footer">Your web, your way.</p></main></body></html>"""
        encoded = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        return "data:text/html;base64,$encoded"
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
