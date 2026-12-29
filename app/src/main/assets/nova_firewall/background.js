// Built-in, privileged GeckoView extension. Native policy decisions are
// asynchronous so the browser thread never performs file I/O for each request.
browser.webRequest.onBeforeRequest.addListener(
  async (details) => {
    if (details.type === "main_frame") {
      return {};
    }
    try {
      const decision = await browser.runtime.sendNativeMessage(
        "nova_firewall",
        {
          type: "check",
          url: details.url,
          resourceType: details.type
        }
      );
      // If the native policy bridge is missing or returns an invalid response,
      // fail closed for subresources rather than silently bypassing the firewall.
      return { cancel: !(decision && decision.allowed === true) };
    } catch (_error) {
      return { cancel: true };
    }
  },
  { urls: ["http://*/*", "https://*/*"] },
  ["blocking"]
);
