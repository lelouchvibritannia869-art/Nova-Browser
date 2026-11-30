let nativePort = null;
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
    const tabs = await browser.tabs.query({ active: true, currentWindow: true });
    const tabId = tabs && tabs.length ? tabs[0].id : null;
    if (!Number.isInteger(tabId)) return;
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

function connectNative() {
  if (nativePort) return;
  try {
    nativePort = browser.runtime.connectNative("nova_page_reader");
    nativePort.onMessage.addListener(message => {
      if (message && message.type === "extract") void routeExtract(message);
    });
    nativePort.onDisconnect.addListener(() => { nativePort = null; });
  } catch (_) { nativePort = null; }
}

browser.runtime.onConnect.addListener(port => {
  if (port.name !== "nova-page-reader-content") return;
  const tabId = tabIdOf(port);
  if (tabId === null) { try { port.disconnect(); } catch (_) {} return; }
  contentPorts.set(tabId, port);
  connectNative();
  port.onMessage.addListener(message => {
    if (!message || typeof message !== "object") return;
    if (message.type === "ready") { flushPending(tabId, port); return; }
    if (message.type === "page_text" && message.tabId === tabId && nativePort) {
      try { nativePort.postMessage({ ...message, tabId }); } catch (_) { nativePort = null; }
    }
  });
  port.onDisconnect.addListener(() => {
    if (contentPorts.get(tabId) === port) contentPorts.delete(tabId);
  });
});
