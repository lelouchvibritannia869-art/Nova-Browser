package com.nova.browser.engine

import org.json.JSONObject
import org.json.JSONTokener

internal object BrowserPageActionScripts {
    fun build(action: BrowserPageAction): String {
        val safeAction = action.normalized()
        val payload = JSONObject().put("type", safeAction.type.name).put("selector", safeAction.selector)
            .put("targetText", safeAction.targetText).put("fieldLabel", safeAction.fieldLabel)
            .put("text", safeAction.text).put("direction", safeAction.direction).put("pixels", safeAction.pixels)
        return """
            (() => {
              const a = $payload;
              const result = (succeeded, message) => JSON.stringify({succeeded, message, details:{}});
              const visible = el => {
                if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
                const style = getComputedStyle(el), rect = el.getBoundingClientRect();
                return style.display !== 'none' && style.visibility !== 'hidden' && Number(style.opacity) !== 0 && rect.width > 0 && rect.height > 0;
              };
              const labelOf = el => (el.labels ? Array.from(el.labels).map(x => (x.innerText||'').trim()).filter(Boolean).join(' ') : '') || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.name || el.id || '';
              const sensitive = el => /password|token|secret|cvv|cvc|cc-(number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i.test([el.name,el.id,el.autocomplete,el.getAttribute('aria-label'),el.getAttribute('placeholder'),labelOf(el)].join(' '));
              const textEntry = el => {
                if (!el) return false;
                const tag = el.tagName.toLowerCase();
                if (el.isContentEditable) return true;
                if (tag === 'textarea') return true;
                return tag === 'input' && ['text','search','email','url','tel'].includes(String(el.type||'text').toLowerCase());
              };
              const clickableSelector = 'a,button,[role="button"],[role="menuitem"],input[type="button"]';
              const nativeSubmit = el => {
                const tag = el.tagName.toLowerCase(), type = String(el.type||'').toLowerCase();
                return Boolean(el.form) && (
                  (tag === 'button' && String(el.type||'submit').toLowerCase() === 'submit') ||
                  (tag === 'input' && ['submit','image'].includes(type))
                );
              };
              const unique = items => Array.from(new Set(items));
              try {
                if (a.type === 'CLICK') {
                  let el = null;
                  if (a.selector) {
                    let matches;
                    try { matches = Array.from(document.querySelectorAll(a.selector)); } catch (_) { return result(false,'Invalid selector.'); }
                    const controls = unique(matches.map(node => node.closest(clickableSelector)).filter(node => node && visible(node)));
                    if (controls.length > 1) return result(false,'The selector matches multiple clickable controls.');
                    el = controls[0] || null;
                  } else {
                    const wanted = String(a.targetText||'').trim().toLowerCase();
                    const found = Array.from(document.querySelectorAll(clickableSelector))
                      .filter(x => !nativeSubmit(x) && (x.innerText||x.value||x.getAttribute('aria-label')||'').trim().toLowerCase() === wanted && visible(x));
                    if (found.length > 1) return result(false,'Multiple controls match that text.');
                    el = found[0] || null;
                  }
                  if (!el || !visible(el)) return result(false,'The requested control is not visible or clickable.');
                  if (nativeSubmit(el)) return result(false,'Form submission requires the separately approved SUBMIT_FORM action.');
                  el.click(); return result(true,'Clicked the selected page control.');
                }
                if (a.type === 'TYPE_TEXT') {
                  let el = null;
                  if (a.selector) {
                    let matches;
                    try { matches = Array.from(document.querySelectorAll(a.selector)); } catch (_) { return result(false,'Invalid selector.'); }
                    const candidates = unique(matches);
                    if (candidates.length > 1) return result(false,'The selector matches multiple fields.');
                    el = candidates[0] || null;
                  } else {
                    const wanted = String(a.fieldLabel||'').trim().toLowerCase();
                    const found = Array.from(document.querySelectorAll('input,textarea,[contenteditable]'))
                      .filter(x => visible(x) && textEntry(x) && !sensitive(x) && !x.disabled && !x.readOnly && labelOf(x).trim().toLowerCase() === wanted);
                    if (found.length > 1) return result(false,'Multiple fields match that label.');
                    el = found[0] || null;
                  }
                  if (!el || !visible(el)) return result(false,'The requested input is not visible.');
                  if (!textEntry(el)) return result(false,'Only text inputs, textareas, and editable regions are supported.');
                  if (sensitive(el)) return result(false,'Nova will not type into password, verification, or payment fields.');
                  if (el.disabled || el.readOnly) return result(false,'The input is disabled or read-only.');
                  const requested = String(a.text||'');
                  if (el.tagName.toLowerCase() === 'input' || el.tagName.toLowerCase() === 'textarea') {
                    const proto = el.tagName.toLowerCase() === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    const setter = Object.getOwnPropertyDescriptor(proto,'value')?.set;
                    if (!setter) return result(false,'This input type is unsupported.');
                    setter.call(el,requested);
                    if (String(el.value) !== requested) return result(false,'The selected field rejected the requested text.');
                  } else if (el.isContentEditable) {
                    el.textContent = requested;
                    if (el.textContent !== requested) return result(false,'The editable region rejected the requested text.');
                  } else return result(false,'The selected element is not an editable text field.');
                  el.dispatchEvent(new Event('input',{bubbles:true})); el.dispatchEvent(new Event('change',{bubbles:true}));
                  return result(true,'Entered text without submitting the form.');
                }
                if (a.type === 'SCROLL') {
                  const amount = Math.max(100,Math.min(1200,Number(a.pixels)||500));
                  if (a.direction === 'top') window.scrollTo({top:0,behavior:'auto'});
                  else if (a.direction === 'bottom') window.scrollTo({top:Math.max(document.documentElement.scrollHeight,document.body?.scrollHeight||0),behavior:'auto'});
                  else window.scrollBy({top:a.direction === 'up' ? -amount : amount,behavior:'auto'});
                  return result(true,a.direction === 'top' ? 'Moved to the top of the page.' : a.direction === 'bottom' ? 'Moved to the bottom of the page.' : 'Scrolled the current page.');
                }
                if (a.type === 'SCROLL_TO_ELEMENT') {
                  let matches = [];
                  if (a.selector) {
                    try { matches = Array.from(document.querySelectorAll(a.selector)); } catch (_) { return result(false,'Invalid selector.'); }
                  } else {
                    const wanted = String(a.targetText||'').trim().toLowerCase();
                    matches = Array.from(document.querySelectorAll('a,button,[role=button],h1,h2,h3,h4,label,[aria-label]'))
                      .filter(el => (el.innerText||el.getAttribute('aria-label')||'').trim().toLowerCase() === wanted);
                  }
                  const candidates = unique(matches.filter(visible));
                  if (candidates.length !== 1) return result(false,candidates.length ? 'The target matches multiple visible elements.' : 'The target is not visible.');
                  candidates[0].scrollIntoView({block:'center',inline:'nearest',behavior:'auto'});
                  return result(true,'Moved the viewport to the selected page element.');
                }
                if (a.type === 'SUBMIT_FORM') {
                  let forms; try { forms = Array.from(document.querySelectorAll(a.selector)); } catch (_) { return result(false,'Invalid form selector.'); }
                  if (forms.length !== 1 || forms[0].tagName.toLowerCase() !== 'form') return result(false,'The selector must identify exactly one form.');
                  const form = forms[0];
                  if (!form.reportValidity()) return result(false,'The form has missing or invalid fields.');
                  form.requestSubmit(); return result(true,'Requested form submission.');
                }
                return result(false,'Unsupported page action.');
              } catch (_) { return result(false,'The page rejected the requested action.'); }
            })()
        """.trimIndent()
    }

    fun parseResult(raw: String?): BrowserPageActionResult {
        val decoded = runCatching { JSONTokener(raw.orEmpty()).nextValue() }.getOrNull()
        val value = when (decoded) {
            is JSONObject -> decoded
            is String -> runCatching { JSONObject(decoded) }.getOrNull()
            else -> null
        } ?: return BrowserPageActionResult(
            false,
            "The page action may have taken effect, but the browser did not confirm its result. Check the page before retrying.",
            mapOf("outcome" to "unknown")
        )
        return BrowserPageActionResult(value.optBoolean("succeeded", false), value.optString("message", "Action failed."))
    }
}
