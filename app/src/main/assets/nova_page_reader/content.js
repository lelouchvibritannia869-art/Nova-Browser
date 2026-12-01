const port = browser.runtime.connect({ name: "nova-page-reader-content" });
port.onMessage.addListener(message => {
  if (!message || message.type !== "extract" || !Number.isInteger(message.tabId)) return;
  if (message.url && location.href !== message.url) {
    port.postMessage({ type: "extract_unavailable", requestId: message.requestId });
    return;
  }
  const text = document.body ? document.body.innerText : "";
  browser.runtime.sendNativeMessage("nova_page_reader", {
    type: "page_text",
    requestId: message.requestId,
    tabId: message.tabId,
    url: location.href,
    title: document.title || "",
    text: text.slice(0, 14000)
  }).catch(() => {
    // If this session has no matching native delegate, fail closed via the background port.
    port.postMessage({ type: "extract_unavailable", requestId: message.requestId });
  });
});
port.postMessage({ type: "ready" });
