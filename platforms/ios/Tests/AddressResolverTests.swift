import XCTest
@testable import Nova

final class AddressResolverTests: XCTestCase {
    func testAcceptsHttpAndHttpsAddresses() {
        XCTAssertEqual(NovaAddressResolver.resolve("https://example.com/path")?.absoluteString, "https://example.com/path")
        XCTAssertEqual(NovaAddressResolver.resolve("http://example.com")?.scheme, "http")
    }
    func testAddsHttpsToDomainInput() {
        XCTAssertEqual(NovaAddressResolver.resolve("example.com")?.absoluteString, "https://example.com")
    }
    func testEncodesSearchInput() {
        let url = NovaAddressResolver.resolve("nova browser privacy")
        let components = url.flatMap { URLComponents(url: $0, resolvingAgainstBaseURL: false) }
        XCTAssertEqual(components?.host, "www.google.com")
        XCTAssertEqual(components?.queryItems?.first(where: { $0.name == "q" })?.value, "nova browser privacy")
    }
    func testUnsafeSchemesAreNeverLoadedDirectly() {
        let url = NovaAddressResolver.resolve("javascript:alert(1)")
        XCTAssertEqual(url?.scheme, "https")
        XCTAssertEqual(url?.host, "www.google.com")
    }
    func testCredentialBearingUrlsAreRejectedWithoutSearchFallback() {
        XCTAssertNil(NovaAddressResolver.resolve("https://alice:secret@example.com/private"))
        XCTAssertNil(NovaAddressResolver.resolve("alice:secret@example.com/private"))
    }
    func testEmptyInputReturnsNil() {
        XCTAssertNil(NovaAddressResolver.resolve("   "))
    }
}
