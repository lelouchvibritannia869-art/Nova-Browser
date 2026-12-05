let nativePort = null;
let reconnectTimer = null;
let reconnectAttempts = 0;
const MAX_RECONNECT_ATTEMPTS = 5;

function scheduleReconnect() {
  if (reconnectTimer || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) return;
  const delay = Math.min(5000, 250 * (2 ** reconnectAttempts));
  reconnectAttempts += 1;
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    connectNative();
  }, delay);
}

function sendUnavailable(message) {
  try {
    nativePort.postMessage({
      type: "unavailable",
      requestId: message.requestId,
      url: location.href
    });
  } catch (_) {}
}

function visible(el) {
  if (!el || el.disabled || el.getAttribute("aria-disabled") === "true") return false;
  const style = getComputedStyle(el);
  const rect = el.getBoundingClientRect();
  return style.display !== "none" && style.visibility !== "hidden" &&
    Number(style.opacity) !== 0 && rect.width > 0 && rect.height > 0;
}

function runAgentAction(message) {
  const action = message.action;
  const selector = typeof message.selector === "string" ? message.selector : "";
  const targetText = typeof message.targetText === "string" ? message.targetText.trim() : "";
  const text = typeof message.text === "string" ? message.text : "";
  const respond = (succeeded, detail) => {
    try {
      nativePort.postMessage({
        type: "agent_action_result",
        requestId: message.requestId,
        action,
        url: location.href,
        succeeded,
        message: detail,
        details: {}
      });
    } catch (_) {}
  };
  try {
    if (action === "CLICK") {
      let node = null;
      if (selector) {
        try { node = document.querySelector(selector); }
        catch (_) { respond(false, "The CSS selector is invalid."); return; }
        if (node) node = node.closest('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]');
      } else if (targetText) {
        const wanted = targetText.toLocaleLowerCase();
        const matches = Array.from(document.querySelectorAll(
          'a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]'
        )).filter(el => {
          const label = (el.innerText || el.value || el.getAttribute("aria-label") || "").trim().toLocaleLowerCase();
          return label === wanted && visible(el);
        });
        if (matches.length > 1) { respond(false, "More than one matching control was found; use a specific selector."); return; }
        node = matches[0] || null;
      }
      if (!node || !visible(node)) { respond(false, "The requested control is not visible or clickable."); return; }
      node.click();
      respond(true, "Clicked the selected page control.");
      return;
    }

    if (action === "TYPE_TEXT") {
      let el;
      try { el = document.querySelector(selector); }
      catch (_) { respond(false, "The CSS selector is invalid."); return; }
      if (!el || !visible(el)) { respond(false, "The requested input is not visible."); return; }
      const tag = el.tagName.toLowerCase();
      const type = String(el.type || "").toLowerCase();
      const sensitive = /password|token|secret|cvv|cvc|cc-(?:number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i
        .test([el.name, el.id, el.autocomplete].join(" "));
      if (sensitive || ["password","hidden","file","checkbox","radio","submit","button","reset","image"].includes(type)) {
        respond(false, "Nova will not type into password, verification, or payment fields.");
        return;
      }
      if (el.disabled || el.readOnly) { respond(false, "The requested input is disabled or read-only."); return; }
      if (tag === "input" || tag === "textarea") {
        const proto = tag === "textarea" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, "value")?.set;
        if (!setter) { respond(false, "This input type is not supported."); return; }
        setter.call(el, text);
      } else if (el.isContentEditable) {
        el.textContent = text;
      } else {
        respond(false, "The selected element is not an editable text field.");
        return;
      }
      el.dispatchEvent(new Event("input", {bubbles:true}));
      el.dispatchEvent(new Event("change", {bubbles:true}));
      respond(true, "Entered text without submitting the form.");
      return;
    }

    if (action === "SCROLL") {
      const pixels = Math.max(100, Math.min(1200, Number(message.pixels) || 500));
      window.scrollBy({top: message.direction === "up" ? -pixels : pixels, behavior:"auto"});
      respond(true, "Scrolled the current page.");
      return;
    }

    if (action === "SUBMIT_FORM") {
      let form;
      try { form = document.querySelector(selector); }
      catch (_) { respond(false, "The form selector is invalid."); return; }
      if (!form || form.tagName.toLowerCase() !== "form") { respond(false, "The selected element is not a form."); return; }
      if (!form.reportValidity()) { respond(false, "The form has missing or invalid fields."); return; }
      form.requestSubmit();
      respond(true, "Submitted the selected form.");
      return;
    }
    respond(false, "This page action is not supported.");
  } catch (_) {
    respond(false, "The page rejected the requested action.");
  }
}

function connectNative() {
  if (nativePort) return;
  try {
    const port = browser.runtime.connectNative("nova_page_reader");
    nativePort = port;
    port.onMessage.addListener(message => {
      if (!message || typeof message !== "object") return;
      if (message.type === "ready") {
        reconnectAttempts = 0;
        return;
      }
      if (typeof message.requestId !== "string" || !message.requestId) return;
      if (location.href !== message.url) {
        sendUnavailable(message);
        return;
      }
      if (message.type === "extract") {
        const text = document.body ? document.body.innerText : "";
        try {
          port.postMessage({
            type: "page_text",
            requestId: message.requestId,
            url: location.href,
            title: document.title || "",
            text: text.slice(0, 14000)
          });
        } catch (_) {}
      } else if (message.type === "agent_action") {
        runAgentAction(message);
      }
    });
    port.onDisconnect.addListener(() => {
      if (nativePort === port) nativePort = null;
      scheduleReconnect();
    });
  } catch (_) {
    nativePort = null;
    scheduleReconnect();
  }
}

connectNative();
