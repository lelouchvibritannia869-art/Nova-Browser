let nativePort = null;
let reconnectTimer = null;
let reconnectAttempts = 0;
const MAX_RECONNECT_ATTEMPTS = 5;
const contentPorts = new Map();
const readyTabs = new Set();

function tabIdOf(port) {
  const id = port && port.sender && port.sender.tab && port.sender.tab.id;
  return Number.isInteger(id) ? id : null;
}

function sendUnavailable(requestId) {
  if (!nativePort || typeof requestId !== "string" || !requestId) return;
  try { nativePort.postMessage({ type: "unavailable", requestId }); } catch (_) {}
}

async function routeExtract(message) {
  if (!message || typeof message.requestId !== "string") return;
  try {
    // Never guess the active tab. Ambiguous URL matches fail closed.
    const tabs = await browser.tabs.query({});
    const matches = (tabs || []).filter(tab => tab && Number.isInteger(tab.id) && tab.url === message.url);
    if (matches.length !== 1) { sendUnavailable(message.requestId); return; }
    const tabId = matches[0].id;
    const port = contentPorts.get(tabId);
    if (!port || !readyTabs.has(tabId)) { sendUnavailable(message.requestId); return; }
    try { port.postMessage({ ...message, tabId }); }
    catch (_) {
      contentPorts.delete(tabId);
      readyTabs.delete(tabId);
      sendUnavailable(message.requestId);
    }
  } catch (_) {
    sendUnavailable(message.requestId);
  }
}

function scheduleNativeReconnect() {
  if (reconnectTimer || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) return;
  const delay = Math.min(5000, 250 * (2 ** reconnectAttempts));
  reconnectAttempts += 1;
  reconnectTimer = setTimeout(() => { reconnectTimer = null; connectNative(); }, delay);
}

function connectNative() {
  if (nativePort) return;
  try {
    const port = browser.runtime.connectNative("nova_page_reader");
    nativePort = port;
    if (reconnectTimer) { clearTimeout(reconnectTimer); reconnectTimer = null; }
    port.onMessage.addListener(message => {
      if (!message || typeof message !== "object") return;
      if (message.type === "ready") {
        // Reset the bounded retry budget only after the native app acknowledges readiness.
        reconnectAttempts = 0;
        return;
      }
      if (message.type === "extract") void routeExtract(message);
    });
    port.onDisconnect.addListener(() => {
      if (nativePort === port) nativePort = null;
      scheduleNativeReconnect();
    });
  } catch (_) {
    nativePort = null;
    scheduleNativeReconnect();
  }
}

browser.runtime.onConnect.addListener(port => {
  if (port.name !== "nova-page-reader-content") return;
  const tabId = tabIdOf(port);
  if (tabId === null) { try { port.disconnect(); } catch (_) {} return; }
  contentPorts.set(tabId, port);
  connectNative();
  port.onMessage.addListener(message => {
    if (!message || typeof message !== "object") return;
    if (message.type === "ready") { readyTabs.add(tabId); return; }
    if (message.type === "page_text") {
      if (nativePort) {
        try { nativePort.postMessage({ ...message, tabId }); }
        catch (_) { sendUnavailable(message.requestId); }
      } else sendUnavailable(message.requestId);
      return;
    }
    if (message.type === "extract_unavailable") sendUnavailable(message.requestId);
  });
  port.onDisconnect.addListener(() => {
    if (contentPorts.get(tabId) === port) contentPorts.delete(tabId);
    readyTabs.delete(tabId);
  });
});
