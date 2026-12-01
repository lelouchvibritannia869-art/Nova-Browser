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
      if (message.type !== "extract" ||
          typeof message.requestId !== "string" ||
          !message.requestId) return;

      if (typeof message.url !== "string" || location.href !== message.url) {
        try { port.postMessage({ type: "unavailable", requestId: message.requestId }); } catch (_) {}
        return;
      }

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
