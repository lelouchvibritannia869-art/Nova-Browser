package com.nova.browser.engine
import org.json.JSONObject
internal object BrowserPageActionScripts {
    fun build(action: BrowserPageAction): String {
        val payload = JSONObject().put("type", action.type.name).put("selector", action.selector)
            .put("targetText", action.targetText).put("fieldLabel", action.fieldLabel)
            .put("text", action.text).put("direction", action.direction).put("pixels", action.pixels)
        return """
            (() => {
              const a = $payload;
              const result = (succeeded, message) => JSON.stringify({succeeded, message, details:{}});
              const visible = el => {
                if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
                const style = getComputedStyle(el), rect = el.getBoundingClientRect();
                return style.display !== 'none' && style.visibility !== 'hidden' && Number(style.opacity) !== 0 && rect.width > 0 && rect.height > 0;
              };
              const sensitive = el => /password|token|secret|cvv|cvc|cc-(number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i.test([el.name,el.id,el.autocomplete,el.getAttribute('aria-label'),el.getAttribute('placeholder')].join(' '));
              const labelOf = el => (el.labels ? Array.from(el.labels).map(x => (x.innerText||'').trim()).filter(Boolean).join(' ') : '') || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.name || el.id || '';
              try {
                if (a.type === 'CLICK') {
                  let el = null;
                  if (a.selector) { try { el = document.querySelector(a.selector); } catch (_) { return result(false,'Invalid selector.'); }
                    if (el) el = el.closest('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]');
                  } else {
                    const wanted = String(a.targetText||'').trim().toLowerCase();
                    const found = Array.from(document.querySelectorAll('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]'))
                      .filter(x => (x.innerText||x.value||x.getAttribute('aria-label')||'').trim().toLowerCase() === wanted && visible(x));
                    if (found.length > 1) return result(false,'Multiple controls match that text.');
                    el = found[0] || null;
                  }
                  if (!el || !visible(el)) return result(false,'The requested control is not visible or clickable.');
                  el.click(); return result(true,'Clicked the selected page control.');
                }
                if (a.type === 'TYPE_TEXT') {
                  let el = null;
                  if (a.selector) { try { el = document.querySelector(a.selector); } catch (_) { return result(false,'Invalid selector.'); } }
                  else {
                    const wanted = String(a.fieldLabel||'').trim().toLowerCase();
                    const found = Array.from(document.querySelectorAll('input,textarea,[contenteditable="true"]'))
                      .filter(x => visible(x) && !sensitive(x) && !x.disabled && !x.readOnly && labelOf(x).trim().toLowerCase() === wanted);
                    if (found.length > 1) return result(false,'Multiple fields match that label.');
                    el = found[0] || null;
                  }
                  if (!el || !visible(el)) return result(false,'The requested input is not visible.');
                  const tag = el.tagName.toLowerCase(), type = String(el.type||'').toLowerCase();
                  if (sensitive(el) || ['password','hidden','file','checkbox','radio','submit','button','reset','image'].includes(type)) return result(false,'Nova will not type into password, verification, or payment fields.');
                  if (el.disabled || el.readOnly) return result(false,'The input is disabled or read-only.');
                  if (tag === 'input' || tag === 'textarea') {
                    const proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    const setter = Object.getOwnPropertyDescriptor(proto,'value')?.set;
                    if (!setter) return result(false,'This input type is unsupported.');
                    setter.call(el,String(a.text||''));
                  } else if (el.isContentEditable) el.textContent = String(a.text||'');
                  else return result(false,'The selected element is not an editable text field.');
                  el.dispatchEvent(new Event('input',{bubbles:true})); el.dispatchEvent(new Event('change',{bubbles:true}));
                  return result(true,'Entered text without submitting the form.');
                }
                if (a.type === 'SCROLL') {
                  const amount = Math.max(100,Math.min(1200,Number(a.pixels)||500));
                  window.scrollBy({top:a.direction === 'up' ? -amount : amount,behavior:'auto'});
                  return result(true,'Scrolled the current page.');
                }
                if (a.type === 'SUBMIT_FORM') {
                  let form; try { form = document.querySelector(a.selector); } catch (_) { return result(false,'Invalid form selector.'); }
                  if (!form || form.tagName.toLowerCase() !== 'form') return result(false,'The selected element is not a form.');
                  if (!form.reportValidity()) return result(false,'The form has missing or invalid fields.');
                  form.requestSubmit(); return result(true,'Requested form submission.');
                }
                return result(false,'Unsupported page action.');
              } catch (_) { return result(false,'The page rejected the requested action.'); }
            })()
        """.trimIndent()
    }
    fun parseResult(raw: String?): BrowserPageActionResult {
        val value = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
            ?: return BrowserPageActionResult(false,"The browser engine returned an invalid result.")
        return BrowserPageActionResult(value.optBoolean("succeeded",false),value.optString("message","Action failed."))
    }
}
