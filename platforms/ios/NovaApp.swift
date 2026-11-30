import SwiftUI
import WebKit

@main
struct NovaApp: App {
    var body: some Scene { WindowGroup { BrowserView() } }
}

struct BrowserView: View {
    @State private var address = ""
    @State private var webView = WKWebView()
    @State private var canGoBack = false
    @State private var canGoForward = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button(action: { webView.goBack(); refreshNavigationState() }) {
                    Image(systemName: "chevron.left")
                }.disabled(!canGoBack)
                Button(action: { webView.goForward(); refreshNavigationState() }) {
                    Image(systemName: "chevron.right")
                }.disabled(!canGoForward)
                TextField("Search or enter address", text: $address)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .keyboardType(.URL).submitLabel(.go).onSubmit(loadAddress)
                    .padding(9).background(.secondary.opacity(0.15),
                        in: RoundedRectangle(cornerRadius: 10))
                Button("Go", action: loadAddress)
                Button(action: { webView.reload() }) {
                    Image(systemName: "arrow.clockwise")
                }
            }.padding(10)
            WebViewSurface(webView: webView) { url in
                address = url?.absoluteString ?? ""
                refreshNavigationState()
            }
        }
        .preferredColorScheme(.dark)
        .onAppear { load("https://www.google.com") }
    }

    private func loadAddress() {
        let input = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else { return }
        if let url = URL(string: input), ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
           url.host != nil {
            load(url.absoluteString)
        } else if !input.contains(where: { $0.isWhitespace }), input.contains("."),
                  let url = URL(string: "https://" + input) {
            load(url.absoluteString)
        } else {
            var components = URLComponents(string: "https://www.google.com/search")
            components?.queryItems = [URLQueryItem(name: "q", value: input)]
            guard let searchURL = components?.url else { return }
            load(searchURL.absoluteString)
        }
    }

    private func load(_ value: String) {
        guard let url = URL(string: value),
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil else { return }
        address = url.absoluteString
        webView.load(URLRequest(url: url))
    }

    private func refreshNavigationState() {
        canGoBack = webView.canGoBack
        canGoForward = webView.canGoForward
    }
}

struct WebViewSurface: UIViewRepresentable {
    let webView: WKWebView
    let onUrlChange: (URL?) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onUrlChange: onUrlChange) }
    func makeUIView(context: Context) -> WKWebView {
        webView.navigationDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        return webView
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let onUrlChange: (URL?) -> Void
        init(onUrlChange: @escaping (URL?) -> Void) { self.onUrlChange = onUrlChange }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            onUrlChange(webView.url)
        }
    }
}
