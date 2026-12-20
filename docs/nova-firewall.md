# Nova Firewall (Android)

Nova Firewall is a local, browser-scoped domain firewall. It does not create an Android-wide VPN, does not filter other installed apps, and does not hide the user's IP address.

## Behavior

- A master enable/disable switch is persisted in Nova browser settings and applied live to existing engine instances.
- Users can add `BLOCK` and `ALLOW` hostname rules. A rule covers its hostname and all subdomains.
- The most-specific matching rule wins, allowing a narrow exception under a broader blocked domain.
- Hostnames are normalized with IDN/STD3 rules. Schemes, ports, paths, wildcards, credentials and malformed labels are rejected.
- Cefrium enforces custom rules for top-level navigation and HTTP(S) subresource requests.
- GeckoView enforces custom rules for top-level navigation and HTTP(S) subresources using a bundled, privileged WebExtension with the blocking webRequest API and a native policy callback. The extension fails closed for subresources if the native decision bridge is unavailable. Private and Guest isolated Gecko runtimes register the same extension before loading their initial page. Its native tracking protection remains responsible for supported tracker categories; this integration does not claim custom subresource filtering in GeckoView.
- A device-local counter records custom domain-rule blocks from the main and isolated Gecko processes. Counter writes are batched on a background executor rather than performed for every blocked request. It stores only a number: no URLs, hostnames, or browsing-history records. Rule writes, flag changes, and counter updates use cross-process file locks and atomic replacement. Lists that exceed the 64 KiB storage cap are rejected without replacing the previous rules.
- Existing ad/tracker filters, Secure DNS and the optional 1VPN proxy remain separate. Firewall rules do not imply VPN encryption or IP masking.

## Open the screen

Open **Nova Firewall** from Quick Settings or the browser menu, or long-press the Nova app icon in the Android launcher and choose **Firewall**. Rules are local to this device and are not synced to a Nova account.

## Verification still required

Unit tests cover host matching, subdomain matching, most-specific exceptions, IDN normalization and non-HTTP URL handling. Android device tests must verify real Cefrium subresource cancellation and GeckoView top-level navigation denial across Normal, Private and Guest tabs.
\n\n## Explicit non-goals\n\nThis component does not create an Android VPN interface, hide IP addresses, or filter unrelated apps. It does not intercept arbitrary UDP, QUIC, or raw socket traffic. Existing Secure DNS and Guest Tor routing remain separate network features. No third-party threat-intelligence feed is bundled; the custom rules are manually managed and device-local.\n