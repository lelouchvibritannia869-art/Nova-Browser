const port = browser.runtime.connect({ name: "nova-page-reader-content" });
port.onMessage.addListener(message => {
  if (!message || message.type !== "extract" || !Number.isInteger(message.tabId)) return;
  if (message.url && location.href !== message.url) return;
  const text = document.body ? document.body.innerText : "";
  port.postMessage({
    type: "page_text",
    requestId: message.requestId,
    tabId: message.tabId,
    url: location.href,
    title: document.title || "",
    text: text.slice(0, 14000)
  });
});
port.postMessage({ type: "ready" });
