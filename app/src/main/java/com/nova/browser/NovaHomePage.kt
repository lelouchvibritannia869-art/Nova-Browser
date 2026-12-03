package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import java.util.Base64

/** A self-contained Nova start page rendered locally by the active browser session. */
object NovaHomePage {
    fun dataUri(provider: SearchProvider, theme: HomePageTheme = HomePageTheme.KALI_DRAGON): String {
        val action = escapeHtml(provider.template.substringBefore("?q="))
        val safeProvider = escapeHtml(provider.label)
        val light = theme == HomePageTheme.LIGHT
        val palette = if (light) {
            "--bg:#F5F4F8;--fg:#40384A;--muted:#827B89;--panel:#FFFFFF;--border:#EAE6EF;--tile:#FFFFFF;--card:#FFFFFF"
        } else {
            "--bg:#17151D;--fg:#E7E1EF;--muted:#B8B1C2;--panel:#24212C;--border:#383342;--tile:#FFFFFF;--card:#24212C"
        }
        val html = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="${if (light) "#F5F4F8" else "#17151D"}"><title>Nova</title>
<style>
:root{$palette;--accent:#9B86C8;--accent-soft:#B9A8D8;--word-start:#D0C2EB;--word-end:#8972B8}*{box-sizing:border-box}
html,body{margin:0;min-height:100%;background:var(--bg);color:var(--fg);font:16px/1.45 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
body{min-height:100vh;min-height:100svh;overflow-x:hidden}
main{width:min(680px,100%);margin:0 auto;padding:12px 20px 36px}
.topbar{height:40px;display:flex;align-items:center;justify-content:space-between;position:relative;margin-bottom:24px}
.topbar-right{display:flex;align-items:center;gap:0}
.top-control{width:32px;height:32px;display:grid;place-items:center;padding:0;border:0;border-radius:9px;background:transparent;color:var(--accent-soft);cursor:pointer}
.top-control:active{background:rgba(155,134,200,.13)}.top-control svg{width:21px;height:21px;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.tab-control{position:relative}.tab-count{position:absolute;inset:0;display:grid;place-items:center;padding-top:1px;font-size:10px;font-weight:700;color:var(--accent-soft)}
.brand{width:100%;display:flex;justify-content:center;align-items:center;margin:0 0 17px;text-align:center;line-height:1}
.logo{font-size:clamp(58px,16vw,76px);font-weight:780;letter-spacing:-.075em;background:linear-gradient(135deg,var(--word-start),var(--word-end));-webkit-background-clip:text;background-clip:text;color:transparent;white-space:nowrap}
.logo small{font-size:.76em;font-weight:520;letter-spacing:-.065em}
.search{display:flex;align-items:center;gap:9px;width:100%;min-height:56px;margin:0 auto 25px;padding:7px 12px;border:1px solid var(--border);border-radius:999px;background:var(--panel);box-shadow:0 4px 18px rgba(0,0,0,.07);transition:border-color .18s,box-shadow .18s}
.search:focus-within{border-color:var(--accent);box-shadow:0 0 0 3px rgba(155,134,200,.16),0 6px 22px rgba(0,0,0,.12)}
.search-icon{display:grid;place-items:center;flex:none;width:24px;color:var(--accent);font-size:21px}
input{min-width:0;flex:1;border:0;outline:0;background:transparent;color:var(--fg);padding:9px 0;font:inherit;font-size:15px}input::placeholder{color:var(--muted);opacity:1;white-space:nowrap}
.search-action{display:grid;place-items:center;flex:none;width:36px;height:36px;padding:6px;border:0;border-radius:50%;background:transparent;color:var(--accent);cursor:pointer;text-decoration:none}
.search-action:active,.search-action:hover{background:rgba(155,134,200,.12)}.search-action svg{width:23px;height:23px;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.search-wrap{position:relative;width:100%;margin:0 auto 25px}.search-wrap .search{margin:0}.search-provider{margin:8px 0 0 16px;color:var(--muted);font-size:11px}.search-provider strong{color:var(--accent);font-weight:650}.search-suggestions{display:none;position:absolute;z-index:30;top:calc(100% + 8px);left:0;width:100%;max-height:min(55vh,420px);overflow:auto;padding:7px;border:1px solid var(--border);border-radius:18px;background:var(--panel);box-shadow:0 12px 34px rgba(0,0,0,.24);text-align:left}
.search-suggestions.visible{display:block}.suggestion{display:flex;width:100%;align-items:center;gap:12px;padding:12px;border:0;border-radius:12px;background:transparent;color:var(--fg);text-align:left;font:14px system-ui,sans-serif}.suggestion:active,.suggestion:focus-visible{background:rgba(155,134,200,.12);outline:none}.suggestion-icon{color:var(--muted);font-size:17px}.suggestion-empty{padding:12px;color:var(--muted);font-size:13px}
.section-heading{display:flex;align-items:center;justify-content:space-between;margin:0 0 13px}.section-heading h2{margin:0;font-size:15px;font-weight:650;letter-spacing:.01em}.section-heading span{font-size:11px;color:var(--muted)}
.shortcuts{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;margin:0 0 30px}
.shortcut{min-width:0;display:flex;flex-direction:column;align-items:center;gap:8px;color:var(--fg);text-decoration:none;font-size:11px;font-weight:550}
.shortcut-icon{width:48px;height:48px;display:grid;place-items:center;border:1px solid rgba(155,134,200,.12);border-radius:15px;background:#FFFFFF;box-shadow:0 2px 8px rgba(0,0,0,.08)}.shortcut-icon img{width:27px;height:27px;object-fit:contain}.shortcut-name{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.discover{margin-top:2px}.feed-card{overflow:hidden;margin:0 0 14px;border:1px solid var(--border);border-radius:17px;background:var(--card);text-decoration:none;color:var(--fg);display:block}
.feed-image{display:block;width:100%;height:142px;object-fit:cover;background:linear-gradient(135deg,rgba(155,134,200,.25),rgba(80,65,110,.28))}
.feed-copy{padding:12px 14px 14px}.feed-title{display:block;margin:0 0 4px;font-size:14px;font-weight:650}.feed-description{display:block;color:var(--muted);font-size:12px;line-height:1.4}
@media(max-width:380px){main{padding-left:16px;padding-right:16px}.shortcuts{gap:6px}.feed-image{height:126px}}
@media(prefers-reduced-motion:reduce){*,*::before,*::after{transition:none!important;scroll-behavior:auto!important}}
</style></head>
<body><main>
<nav class="topbar" aria-label="Browser controls">
<button class="top-control" type="button" aria-label="Home" title="Home" onclick="window.scrollTo({top:0,behavior:'smooth'})"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m3 10 9-7 9 7v10a1 1 0 0 1-1 1h-6v-7h-4v7H4a1 1 0 0 1-1-1z"/></svg></button>
<div class="topbar-right">
<button class="top-control" type="button" aria-label="Account" title="Account"><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="8" r="3.5"/><path d="M4.5 20a7.5 7.5 0 0 1 15 0"/></svg></button>
<button class="top-control tab-control" type="button" aria-label="Tabs: 3 open" title="Tabs"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="4" y="4" width="15" height="16" rx="2.5"/><path d="M8 2.5h11a2 2 0 0 1 2 2V17"/></svg><span class="tab-count">3</span></button>
<a class="top-control" href="nova://quick-settings" aria-label="Quick Settings" title="Quick Settings"><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="5" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="12" cy="19" r="1"/></svg></a>
</div></nav>
<header class="brand" aria-label="Nova"><div class="logo">N<small>ova</small></div></header>
<div class="search-wrap"><form class="search" action="$action" method="get" role="search"><span class="search-icon" aria-hidden="true">⌕</span><input id="nova-search-input" name="q" type="search" enterkeyhint="search" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="Search or enter address" aria-label="Search or enter address"><button id="voice-search" class="search-action" type="button" aria-label="Voice search" title="Voice search"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3Z"/><path d="M19 11a7 7 0 0 1-14 0M12 18v4m-4 0h8"/></svg></button><a id="lens-search" class="search-action" href="https://lens.google.com/upload" target="_blank" rel="noopener noreferrer" aria-label="Google Lens" title="Google Lens"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9V6a2 2 0 0 1 2-2h3M15 4h3a2 2 0 0 1 2 2v3M20 15v3a2 2 0 0 1-2 2h-3M9 20H6a2 2 0 0 1-2-2v-3"/><circle cx="12" cy="12" r="2.6"/></svg></a></form><div class="search-provider">Searching with <strong>${safeProvider}</strong></div>
<div id="search-suggestions" class="search-suggestions" role="listbox" aria-label="Search recommendations"></div></div>
<section aria-label="Quick access"><div class="section-heading"><h2>Quick access</h2></div><nav class="shortcuts">
<a class="shortcut" href="https://www.youtube.com/"><span class="shortcut-icon"><img src="https://www.google.com/s2/favicons?domain=youtube.com&sz=64" alt="" loading="lazy"></span><span class="shortcut-name">YouTube</span></a>
<a class="shortcut" href="https://www.wikipedia.org/"><span class="shortcut-icon"><img src="https://www.google.com/s2/favicons?domain=wikipedia.org&sz=64" alt="" loading="lazy"></span><span class="shortcut-name">Wikipedia</span></a>
<a class="shortcut" href="https://github.com/"><span class="shortcut-icon"><img src="https://www.google.com/s2/favicons?domain=github.com&sz=64" alt="" loading="lazy"></span><span class="shortcut-name">GitHub</span></a>
<a class="shortcut" href="https://www.perplexity.ai/"><span class="shortcut-icon"><img src="https://www.google.com/s2/favicons?domain=perplexity.ai&sz=64" alt="" loading="lazy"></span><span class="shortcut-name">Perplexity</span></a>
</nav></section>
<section class="discover" aria-label="Discover"><div class="section-heading"><h2>Discover</h2><span>For you</span></div>
<a class="feed-card" href="https://www.perplexity.ai/search?q=latest+technology+innovation"><img class="feed-image" src="https://images.unsplash.com/photo-1518770660439-4636190af475?auto=format&fit=crop&w=1100&q=75" alt="Technology circuit board" loading="lazy"><span class="feed-copy"><span class="feed-title">Technology &amp; innovation</span><span class="feed-description">Explore new ideas, devices and developments in technology.</span></span></a>
<a class="feed-card" href="https://www.perplexity.ai/search?q=travel+destinations+to+explore"><img class="feed-image" src="https://images.unsplash.com/photo-1500530855697-b586d89ba3ee?auto=format&fit=crop&w=1100&q=75" alt="Mountain landscape" loading="lazy"><span class="feed-copy"><span class="feed-title">Places worth exploring</span><span class="feed-description">Find inspiration for your next destination.</span></span></a>
</section></main>
<script>(function(){const form=document.querySelector('.search');const input=document.getElementById('nova-search-input');const panel=document.getElementById('search-suggestions');const voiceButton=document.getElementById('voice-search');function renderSuggestions(){const query=input.value.trim();panel.replaceChildren();if(!query){const empty=document.createElement('div');empty.className='suggestion-empty';empty.textContent='Start typing to see search recommendations';panel.appendChild(empty);panel.classList.add('visible');return;}[query,query+' meaning',query+' latest news',query+' images',query+' videos'].forEach(function(value,index){const button=document.createElement('button');button.type='button';button.className='suggestion';button.setAttribute('role','option');const icon=document.createElement('span');icon.className='suggestion-icon';icon.textContent=['⌕','?','◷','▧','▷'][index];const label=document.createElement('span');label.textContent=value;button.append(icon,label);button.addEventListener('click',function(){input.value=value;form.requestSubmit();});panel.appendChild(button);});panel.classList.add('visible');}input.addEventListener('focus',renderSuggestions);input.addEventListener('input',renderSuggestions);input.addEventListener('blur',function(){window.setTimeout(function(){if(!panel.contains(document.activeElement)){panel.classList.remove('visible');}},120);});input.addEventListener('keydown',function(event){if(event.key==='Escape'){input.blur();panel.classList.remove('visible');}});form.addEventListener('submit',function(){panel.classList.remove('visible');});voiceButton.addEventListener('click',function(){input.focus();const Speech=window.SpeechRecognition||window.webkitSpeechRecognition;if(!Speech){input.placeholder='Use your keyboard microphone to speak';return;}const recognition=new Speech();recognition.lang=navigator.language||'en-US';recognition.interimResults=false;recognition.maxAlternatives=1;recognition.onresult=function(event){const spoken=event.results&&event.results[0]&&event.results[0][0]?event.results[0][0].transcript.trim():'';if(spoken){input.value=spoken;form.requestSubmit();}};recognition.onerror=function(){input.placeholder='Voice search unavailable — try your keyboard mic';};try{recognition.start();}catch(error){input.placeholder='Voice search unavailable — try your keyboard mic';}});})();</script>
</body></html>"""
        val encoded = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        return "data:text/html;base64,$encoded"
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace(34.toChar().toString(), "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
