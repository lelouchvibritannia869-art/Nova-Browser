import SwiftUI
import WebKit

@main
struct NovaApp: App {
    var body: some Scene {
        WindowGroup {
            NavigationStack {
                BrowserView()
            }
        }
    }
}

struct BrowserView: View {
    @State private var address = ""
    @State private var webView = WKWebView(frame: .zero)
    @State private var canGoBack = false
    @State private var canGoForward = false
    @State private var isLoading = false
    @State private var pageTitle = "Nova"
    @State private var errorMessage: String?

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button(action: { webView.goBack() }) {
                    Image(systemName: "chevron.left")
                }
                .disabled(!canGoBack)
                .accessibilityLabel("Back")

                Button(action: { webView.goForward() }) {
                    Image(systemName: "chevron.right")
                }
                .disabled(!canGoForward)
                .accessibilityLabel("Forward")

                TextField("Search or enter address", text: $address)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                    .submitLabel(.go)
                    .onSubmit(loadAddress)
                    .padding(9)
                    .background(.secondary.opacity(0.15), in: RoundedRectangle(cornerRadius: 10))
                    .accessibilityIdentifier("nova-address")

                Button("Go", action: loadAddress)
                    .accessibilityIdentifier("nova-go")

                Button(action: { webView.reload() }) {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel("Reload")
            }
            .padding(10)

            if isLoading {
                ProgressView().padding(.horizontal, 10)
            }
            if let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12)
                    .padding(.bottom, 6)
            }

            WebViewSurface(webView: webView) { url, title, back, forward, loading, error in
                address = url?.absoluteString ?? address
                pageTitle = title.isEmpty ? "Nova" : title
                canGoBack = back
                canGoForward = forward
                isLoading = loading
                errorMessage = error
            }
            .accessibilityIdentifier("nova-web-content")
        }
        .navigationTitle(pageTitle)
        .navigationBarTitleDisplayMode(.inline)
        .preferredColorScheme(.dark)
        .onAppear {
            if webView.url == nil {
                load("https://www.google.com")
            }
        }
    }

    private func loadAddress() {
        guard let target = NovaAddressResolver.resolve(address) else {
            errorMessage = "Enter a URL or search term"
            return
        }
        load(target.absoluteString)
    }

    private func load(_ value: String) {
        guard let url = URL(string: value),
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              url.host != nil else {
            errorMessage = "Only web addresses are supported"
            return
        }
        errorMessage = nil
        address = url.absoluteString
        webView.load(URLRequest(url: url))
    }
}

struct WebViewSurface: UIViewRepresentable {
    let webView: WKWebView
    let onStateChange: (URL?, String, Bool, Bool, Bool, String?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onStateChange: onStateChange)
    }

    func makeUIView(context: Context) -> WKWebView {
        webView.navigationDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        private let onStateChange: (URL?, String, Bool, Bool, Bool, String?) -> Void

        init(onStateChange: @escaping (URL?, String, Bool, Bool, Bool, String?) -> Void) {
            self.onStateChange = onStateChange
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            publish(webView, error: nil)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            publish(webView, error: nil)
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            publish(webView, error: error.localizedDescription)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            publish(webView, error: error.localizedDescription)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url,
                  ["http", "https"].contains(url.scheme?.lowercased() ?? "") else {
                decisionHandler(.cancel)
                return
            }
            decisionHandler(.allow)
        }

        private func publish(_ webView: WKWebView, error: String?) {
            onStateChange(
                webView.url,
                webView.title ?? "",
                webView.canGoBack,
                webView.canGoForward,
                webView.isLoading,
                error
            )
        }
    }
}
