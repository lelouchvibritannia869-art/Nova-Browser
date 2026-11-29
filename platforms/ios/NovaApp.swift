import SwiftUI
import WebKit

@main
struct NovaApp: App {
    var body: some Scene { WindowGroup { BrowserView() } }
}
struct BrowserView: View {
    @State private var address = ""
    var body: some View {
        VStack(spacing: 0) {
            HStack {
                TextField("Search or enter address", text: $address)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("Go") { }
            }.padding()
            WebKitSurface()
        }.preferredColorScheme(.dark)
    }
}
struct WebKitSurface: UIViewRepresentable {
    func makeUIView(context: Context) -> WKWebView {
        let view = WKWebView(frame: .zero)
        view.load(URLRequest(url: URL(string: "https://www.google.com")!))
        return view
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
