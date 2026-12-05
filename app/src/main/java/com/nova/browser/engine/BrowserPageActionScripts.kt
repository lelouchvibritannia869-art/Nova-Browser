package com.nova.browser.engine

import org.json.JSONObject

/** Builds a fixed, allow-listed DOM script. No model-provided JavaScript is ever evaluated. */
internal object BrowserPageActionScripts {
    fun build(action: BrowserPageAction): String {
        val payload = JSONObject()
            .put("type", action.type.name)
            .put("selector", action.selector)
            .put("targetText", action.targetText)
            .put("text", action.text)
            .put("direction", action.direction)
            .put("pixels", action.pixels)
        return """
            (() => {
              const a = $payload;
              const result = (succeeded, message, details = {}) =>
                JSON.stringify({succeeded, message, details});
              const visible = el => {
                if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
                const style = getComputedStyle(el);
                const rect = el.getBoundingClientRect();
                return style.display !== 'none' && style.visibility !== 'hidden' &&
                  Number(style.opacity) !== 0 && rect.width > 0 && rect.height > 0;
              };
              const resolveClickable = () => {
                let node = null;
                if (a.selector) {
                  try { node = document.querySelector(a.selector); }
                  catch (_) { return {error:'The CSS selector is invalid.'}; }
                  if (node) node = node.closest('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]');
                } else {
                  const wanted = String(a.targetText || '').trim().toLocaleLowerCase();
                  const matches = Array.from(document.querySelectorAll(
                    'a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]'
                  )).filter(el => {
                    const label = (el.innerText || el.value || el.getAttribute('aria-label') || '').trim().toLocaleLowerCase();
                    return label === wanted && visible(el);
                  });
                  if (matches.length > 1) return {error:'More than one matching control was found; use a specific selector.'};
                  node = matches[0] || null;
                }
                if (!node || !visible(node)) return {error:'The requested control is not visible or clickable.'};
                return {node};
              };
              try {
                if (a.type === 'CLICK') {
                  const found = resolveClickable();
                  if (found.error) return result(false, found.error);
                  found.node.click();
                  return result(true, 'Clicked the selected page control.');
                }
                if (a.type === 'TYPE_TEXT') {
                  let el;
                  try { el = document.querySelector(a.selector); }
                  catch (_) { return result(false, 'The CSS selector is invalid.'); }
                  if (!el || !visible(el)) return result(false, 'The requested input is not visible.');
                  const tag = el.tagName.toLowerCase();
                  const type = String(el.type || '').toLowerCase();
                  const sensitive = /password|token|secret|cvv|cvc|cc-(?:number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i
                    .test([el.name, el.id, el.autocomplete].join(' '));
                  if (sensitive || ['password','hidden','file','checkbox','radio','submit','button','reset','image'].includes(type)) {
                    return result(false, 'Nova will not type into password, verification, or payment fields.');
                  }
                  if (el.disabled || el.readOnly) return result(false, 'The requested input is disabled or read-only.');
                  if (tag === 'input' || tag === 'textarea') {
                    const proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                    if (!setter) return result(false, 'This input type is not supported.');
                    setter.call(el, String(a.text || ''));
                  } else if (el.isContentEditable) {
                    el.textContent = String(a.text || '');
                  } else {
                    return result(false, 'The selected element is not an editable text field.');
                  }
                  el.dispatchEvent(new Event('input', {bubbles:true}));
                  el.dispatchEvent(new Event('change', {bubbles:true}));
                  return result(true, 'Entered text without submitting the form.');
                }
                if (a.type === 'SCROLL') {
                  const amount = Math.max(100, Math.min(1200, Number(a.pixels) || 500));
                  window.scrollBy({top: a.direction === 'up' ? -amount : amount, behavior:'auto'});
                  return result(true, 'Scrolled the current page.');
                }
                if (a.type === 'SUBMIT_FORM') {
                  let form;
                  try { form = document.querySelector(a.selector); }
                  catch (_) { return result(false, 'The form selector is invalid.'); }
                  if (!form || form.tagName.toLowerCase() !== 'form') return result(false, 'The selected element is not a form.');
                  if (!form.reportValidity()) return result(false, 'The form has missing or invalid fields.');
                  form.requestSubmit();
                  return result(true, 'Submitted the selected form.');
                }
                return result(false, 'This page action is not supported.');
              } catch (_) {
                return result(false, 'The page rejected the requested action.');
              }
            })()
        """.trimIndent()
    }

    fun parseResult(raw: String?): BrowserPageActionResult {
        val payload = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
            ?: return BrowserPageActionResult(false, "The browser engine returned an invalid action result.")
        val detailsObject = payload.optJSONObject("details")
        val details = linkedMapOf<String, String>()
        detailsObject?.let { values ->
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                values.optString(key).takeIf { it.isNotBlank() }?.let { details[key] = it }
            }
        }
        return BrowserPageActionResult(
            succeeded = payload.optBoolean("succeeded", false),
            message = payload.optString("message", "The page action did not complete."),
            details = details
        )
    }
}
