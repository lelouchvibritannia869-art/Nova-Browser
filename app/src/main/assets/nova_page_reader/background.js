let nativePort = null;
const contentPorts = new Set();
function connectNative() {
  if (nativePort) return;
  try {
    nativePort = browser.runtime.connectNative("nova-page-reader");
    nativePort.onMessage.addListener(message => {
      if (message && message.type === "extract") {
        for (const port of contentPorts) {
          try { port.postMessage(message); } catch (_) { contentPorts.delete(port); }
        }
      }
    });
    nativePort.onDisconnect.addListener(() => { nativePort = null; });
  } catch (_) { nativePort = null; }
}
browser.runtime.onConnect.addListener(port => {
  if (port.name !== "nova-page-reader-content") return;
  contentPorts.add(port);
  connectNative();
  port.onMessage.addListener(message => {
    if (nativePort && message && message.type === "page_text") nativePort.postMessage(message);
  });
  port.onDisconnect.addListener(() => contentPorts.delete(port));
});
