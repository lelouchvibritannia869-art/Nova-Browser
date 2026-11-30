import Foundation

enum NovaAddressResolver {
    static func resolve(_ raw: String) -> URL? {
        let input = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else { return nil }

        if let components = URLComponents(string: input),
           let scheme = components.scheme?.lowercased(),
           ["http", "https"].contains(scheme),
           let host = components.host, !host.isEmpty,
           components.user == nil, components.password == nil {
            return components.url
        }

        if !input.contains(where: { $0.isWhitespace }),
           let components = URLComponents(string: "https://" + input),
           let host = components.host, host.contains("."),
           components.user == nil, components.password == nil,
           let url = components.url {
            return url
        }

        var search = URLComponents(string: "https://www.google.com/search")
        search?.queryItems = [URLQueryItem(name: "q", value: input)]
        return search?.url
    }
}
