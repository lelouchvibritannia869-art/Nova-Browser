let nativePort = null;
let reconnectTimer = null;
let reconnectAttempts = 0;
const MAX_RECONNECT_ATTEMPTS = 5;
const contentPorts = new Map();
const pendingByTab = new Map();

function tabIdOf(port) {
  const id = port && port.sender && port.sender.tab && port.sender.tab.id;
  return Number.isInteger(id) ? id : null;
}

function flushPending(tabId, port) {
  const queued = pendingByTab.get(tabId);
  if (!queued || !queued.length) return;
  pendingByTab.delete(tabId);
  for (const message of queued) {
    try { port.postMessage(message); }
    catch (_) {
      const remaining = pendingByTab.get(tabId) || [];
      remaining.push(message);
      pendingByTab.set(tabId, remaining);
    }
  }
}

async function routeExtract(message) {
  try {
    // Never guess the active tab. If the same URL exists in multiple sessions,
    // the extension cannot prove which session originated the native request.
    const tabs = await browser.tabs.query({});
    const matches = (tabs || []).filter(tab => tab && Number.isInteger(tab.id) && tab.url === message.url);
    if (matches.length !== 1) return;
    const tabId = matches[0].id;
    const targeted = { ...message, tabId };
    const port = contentPorts.get(tabId);
    if (port) {
      try { port.postMessage(targeted); return; } catch (_) { contentPorts.delete(tabId); }
    }
    const queued = pendingByTab.get(tabId) || [];
    queued.push(targeted);
    pendingByTab.set(tabId, queued);
  } catch (_) { /* Fail closed: never broadcast page text requests. */ }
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
        // A native readiness acknowledgement proves the host actually connected.
        reconnectAttempts = 0;
        return;
      }
      if (message.type === "extract") {
        reconnectAttempts = 0;
        void routeExtract(message);
      }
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
  reconnectAttempts = 0;
  connectNative();
  port.onMessage.addListener(message => {
    if (!message || typeof message !== "object") return;
    if (message.type === "ready") { flushPending(tabId, port); return; }
    if (message.type === "page_text" && message.tabId === tabId && nativePort) {
      try { nativePort.postMessage({ ...message, tabId }); }
      catch (_) { nativePort = null; scheduleNativeReconnect(); }
    }
  });
  port.onDisconnect.addListener(() => {
    if (contentPorts.get(tabId) === port) contentPorts.delete(tabId);
  });
});
