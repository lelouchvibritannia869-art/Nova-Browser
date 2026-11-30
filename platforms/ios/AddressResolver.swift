import Foundation

enum NovaAddressResolver {
    static func resolve(_ raw: String) -> URL? {
        let input = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else { return nil }
        let explicitComponents = URLComponents(string: input)
        let domainComponents = URLComponents(string: "https://" + input)
        if explicitComponents?.user != nil || explicitComponents?.password != nil ||
            domainComponents?.user != nil || domainComponents?.password != nil {
            return nil
        }
        if let components = explicitComponents,
           let scheme = components.scheme?.lowercased(),
           ["http", "https"].contains(scheme),
           let host = components.host, !host.isEmpty,
           let url = components.url {
            return url
        }
        if !input.contains(where: { $0.isWhitespace }),
           let components = domainComponents,
           let host = components.host, host.contains("."),
           let url = components.url {
            return url
        }
        var search = URLComponents(string: "https://www.google.com/search")
        search?.queryItems = [URLQueryItem(name: "q", value: input)]
        return search?.url
    }
}
