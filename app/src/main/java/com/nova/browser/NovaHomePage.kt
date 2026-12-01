package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import java.util.Base64

/** A self-contained Nova start page rendered locally by the active browser engine. */
object NovaHomePage {
    private const val PRIMARY_PURPLE = "#7C3AED"

    fun dataUri(provider: SearchProvider, theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val action = provider.template.substringBefore("?q=")
        val safeAction = action.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val palette = when (theme) {
            HomePageTheme.KALI_DRAGON -> "--bg:#09090d;--fg:#f7f5fb;--muted:#a7a2b3;--panel:#17151f;--panel-raised:#201d2b;--border:#302b3d;--mark:rgba(124,58,237,.16)"
            HomePageTheme.MIDNIGHT -> "--bg:#101321;--fg:#f4f5ff;--muted:#a8aec4;--panel:#191e31;--panel-raised:#222941;--border:#343d58;--mark:rgba(124,58,237,.20)"
            HomePageTheme.LIGHT -> "--bg:#f6f5fa;--fg:#211d2b;--muted:#716b7d;--panel:#ffffff;--panel-raised:#f0edf7;--border:#e4dfed;--mark:rgba(124,58,237,.10)"
        }
        val themeColor = if (theme == HomePageTheme.LIGHT) "#F6F5FA" else "#09090D"
        val mark = if (theme == HomePageTheme.KALI_DRAGON) "<div class=\"dragon\" aria-hidden=\"true\">🐉</div>" else ""
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="$themeColor"><meta name="color-scheme" content="light dark"><title>Nova</title>
<style>
:root{$palette;--primary:$PRIMARY_PURPLE;--primary-pressed:#6D28D9;--primary-soft:rgba(124,58,237,.14);--shadow:0 24px 70px rgba(0,0,0,.18)}
*{box-sizing:border-box}
body{position:relative;isolation:isolate;margin:0;min-height:100vh;min-height:100svh;overflow-x:hidden;background:radial-gradient(ellipse at 50% 22%,var(--mark),transparent 58%),var(--bg);color:var(--fg);font:16px/1.5 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;display:flex;align-items:center;justify-content:center;padding:32px 18px}
body:before{content:"";position:fixed;inset:0;z-index:-1;pointer-events:none;background:radial-gradient(circle at 8% 82%,rgba(124,58,237,.07),transparent 28%),radial-gradient(circle at 92% 12%,rgba(124,58,237,.06),transparent 24%)}
main{position:relative;z-index:1;width:min(660px,100%);text-align:center;margin:auto;padding:22px 0 18px}
.brand{display:inline-flex;align-items:center;justify-content:center;gap:12px;margin-bottom:8px}
.brand-mark{display:grid;place-items:center;width:42px;height:42px;border-radius:14px;background:linear-gradient(145deg,#9B6BFF,#6D28D9);box-shadow:0 8px 24px rgba(124,58,237,.30);color:#fff;font-size:22px;font-weight:800}
.logo{font-size:clamp(42px,11vw,62px);font-weight:850;letter-spacing:.14em;line-height:1;color:var(--fg)}
.tagline{color:var(--muted);margin:12px 0 30px;font-size:14px;letter-spacing:.015em}
.search-shell{width:100%;max-width:620px;margin:0 auto;padding:7px;border:1px solid var(--border);border-radius:21px;background:var(--panel);box-shadow:var(--shadow);transition:border-color .18s,box-shadow .18s}
.search-shell:focus-within{border-color:rgba(124,58,237,.72);box-shadow:0 0 0 4px var(--primary-soft),var(--shadow)}
.search{display:flex;align-items:center;gap:8px;width:100%;margin:0}
input{min-width:0;flex:1;height:52px;border:0;border-radius:15px;background:transparent;color:var(--fg);padding:0 15px;font:inherit;outline:none}
input::placeholder{color:var(--muted);opacity:.9}
button{flex:0 0 auto;min-width:100px;height:48px;border:0;border-radius:15px;background:var(--primary);color:#fff;padding:0 20px;font:650 14px system-ui,-apple-system,sans-serif;letter-spacing:.01em;box-shadow:0 5px 14px rgba(124,58,237,.24);cursor:pointer;transition:background .16s,transform .16s,box-shadow .16s}
button:hover{background:#8B5CF6;box-shadow:0 7px 18px rgba(124,58,237,.32)}button:active{background:var(--primary-pressed);transform:scale(.98)}button:focus-visible,a:focus-visible{outline:3px solid #A78BFA;outline-offset:3px}
.section-label{margin:34px 0 13px;color:var(--muted);font-size:11px;font-weight:700;letter-spacing:.13em;text-transform:uppercase}
.shortcuts{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px;width:100%;max-width:560px;margin:0 auto}
.shortcuts a{display:flex;min-width:0;min-height:82px;flex-direction:column;align-items:center;justify-content:center;gap:8px;text-decoration:none;color:var(--fg);background:var(--panel);border:1px solid var(--border);border-radius:17px;padding:12px 8px;font-size:12px;font-weight:600;transition:background .16s,border-color .16s,transform .16s}
.shortcuts a:hover{background:var(--panel-raised);border-color:rgba(124,58,237,.55);transform:translateY(-2px)}
.shortcut-icon{display:grid;place-items:center;width:32px;height:32px;border-radius:11px;background:var(--primary-soft);color:#A78BFA;font-size:13px;font-weight:800}
.provider{display:inline-flex;align-items:center;gap:7px;margin-top:27px;padding:8px 12px;border:1px solid var(--border);border-radius:999px;background:var(--panel);color:var(--muted);font-size:11px}
.provider-dot{width:6px;height:6px;border-radius:50%;background:var(--primary);box-shadow:0 0 0 3px var(--primary-soft)}
.footer{margin:18px 0 0;color:var(--muted);font-size:11px;opacity:.78}
.dragon{position:fixed;right:3vw;bottom:1vh;z-index:-1;font-size:clamp(100px,24vw,230px);opacity:.075;filter:grayscale(1);pointer-events:none;user-select:none}
@media(max-width:420px){body{padding:24px 16px}.tagline{margin-bottom:25px}.search-shell{border-radius:18px;padding:6px}.search{gap:4px}input{height:48px;padding:0 10px;font-size:14px}button{min-width:82px;height:44px;padding:0 13px}.shortcuts{gap:8px}.shortcuts a{min-height:76px;border-radius:14px;font-size:11px}.section-label{margin-top:28px}}
@media(prefers-reduced-motion:reduce){*,*:before,*:after{scroll-behavior:auto!important;transition:none!important}}
</style></head>
<body>$mark<main>
<div class="brand"><span class="brand-mark" aria-hidden="true">N</span><span class="logo">NOVA</span></div>
<p class="tagline">A calmer way to explore the web.</p>
<div class="search-shell"><form class="search" action="$safeAction" method="get"><input name="q" type="search" autocomplete="off" autocapitalize="none" spellcheck="false" placeholder="Search or enter a website" aria-label="Search or enter a website"><button type="submit">Search&nbsp; ↗</button></form></div>
<p class="section-label">Quick access</p>
<nav class="shortcuts" aria-label="Quick links">
<a href="https://www.youtube.com/"><span class="shortcut-icon">YT</span><span>YouTube</span></a>
<a href="https://www.wikipedia.org/"><span class="shortcut-icon">W</span><span>Wikipedia</span></a>
<a href="https://github.com/"><span class="shortcut-icon">GH</span><span>GitHub</span></a>
<a href="https://www.perplexity.ai/"><span class="shortcut-icon">P</span><span>Perplexity</span></a>
</nav>
<div class="provider"><span class="provider-dot" aria-hidden="true"></span>Search with ${provider.label}</div>
<p class="footer">Your browser. Your space. Your choice.</p>
</main></body></html>"""
        val encoded = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        return "data:text/html;base64,$encoded"
    }
}
