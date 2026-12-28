#include "nova_core.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <algorithm>
#include <array>
#include <cassert>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <string>
#ifndef NOVA_NAVIGATION_FIXTURES
#error NOVA_NAVIGATION_FIXTURES must point to the shared parity fixture file
#endif
#ifndef NOVA_HANDOFF_FIXTURES
#error NOVA_HANDOFF_FIXTURES must point to the shared handoff fixture file
#endif
static void test_navigation_vectors() {
    std::ifstream input(NOVA_NAVIGATION_FIXTURES); assert(input.good());
    std::string line; std::size_t count = 0;
    while (std::getline(input, line)) {
        if (line.empty() || line[0] == '#') continue;
        const auto split = line.find('\t'); assert(split != std::string::npos);
        const auto raw = line.substr(0, split); const auto expected = line.substr(split + 1);
        char *actual = nova_resolve_navigation(raw.c_str());
        if (expected == "ERR") assert(actual == nullptr);
        else { assert(actual != nullptr); assert(expected == actual); }
        nova_string_free(actual); ++count;
    }
    assert(count >= 20);
}
static void test_handoff_vectors() {
    std::ifstream input(NOVA_HANDOFF_FIXTURES); assert(input.good());
    std::string line; std::size_t count = 0;
    while (std::getline(input, line)) {
        if (line.empty() || line[0] == '#') continue;
        const auto first = line.find('\t'); const auto second = line.find('\t', first + 1);
        assert(first != std::string::npos && second != std::string::npos);
        const auto method = line.substr(0, first);
        const auto raw_url = line.substr(first + 1, second - first - 1);
        const auto expected = line.substr(second + 1);
        char *url = nullptr; char *reason = nullptr;
        const auto allowed = nova_validate_engine_handoff(method.c_str(), raw_url.c_str(), &url, &reason);
        if (expected.starts_with("http://") || expected.starts_with("https://")) {
            assert(allowed == 1 && url != nullptr && reason == nullptr); assert(expected == url);
        } else { assert(allowed == 0 && url == nullptr && reason != nullptr); assert(expected == reason); }
        nova_string_free(url); nova_string_free(reason); ++count;
    }
    assert(count >= 7);
}
static void test_length_aware_abi() {
    const std::string input = "example.com";
    char *resolved = nova_resolve_navigation_n(input.data(), input.size());
    assert(resolved != nullptr && std::string(resolved) == "https://example.com/"); nova_string_free(resolved);
    const char embedded_nul[] = {'e', 'x', '\0', 'a'};
    assert(nova_resolve_navigation_n(embedded_nul, sizeof(embedded_nul)) == nullptr);
    const std::string method = "GET"; const std::string url = "https://example.com/path";
    char *normalized = nullptr; char *reason = nullptr;
    assert(nova_validate_engine_handoff_n(method.data(), method.size(), url.data(), url.size(), &normalized, &reason) == 1);
    assert(normalized != nullptr && std::string(normalized) == url && reason == nullptr);
    nova_string_free(normalized); nova_string_free(reason);
}
static void test_guest_tor_native_policy() {
    assert(nova_guest_tor_route_decision(0, 0, 0, 0) == 1);
    assert(nova_guest_tor_route_decision(1, 1, 1, 9050) == 2);
    assert(nova_guest_tor_route_decision(1, 0, 1, 9050) == 0);
    assert(nova_guest_tor_route_decision(1, 1, 0, 9050) == 0);
    assert(nova_guest_tor_route_decision(1, 1, 1, 0) == 0);
    assert(nova_guest_tor_route_decision(2, 1, 1, 9050) == 0);
    assert(nova_guest_tor_should_block(0, 0, 0, 0, 1) == 0);
    assert(nova_guest_tor_should_block(1, 1, 1, 9050, 0) == 0);
    assert(nova_guest_tor_should_block(1, 1, 1, 9050, 1) == 1);
    assert(nova_guest_tor_relay_admit(1, 1, 1, 1, 9050, 1) == 1);
    assert(nova_guest_tor_relay_admit(1, 1, 1, 1, 9050, 0) == 0);
    assert(nova_guest_tor_relay_admit(0, 1, 1, 1, 9050, 1) == 0);
    uint64_t next = 0;
    assert(nova_guest_tor_next_generation(41, &next) == 1 && next == 42);
    assert(nova_guest_tor_generation_matches(42, 42) == 1);
    assert(nova_guest_tor_generation_matches(42, 41) == 0);
    assert(nova_guest_tor_next_generation(UINT64_MAX, &next) == 0);
    assert(nova_guest_tor_next_generation(1, nullptr) == 0);
    char *site = nova_guest_tor_canonical_site_n("Example.COM", 11);
    assert(site != nullptr && std::string(site) == "example.com"); nova_string_free(site);
    site = nova_guest_tor_canonical_site_n("tenant.github.io", 16);
    assert(site != nullptr && std::string(site) == "tenant.github.io"); nova_string_free(site);
    site = nova_guest_tor_canonical_site_n("service.onion", 13);
    assert(site != nullptr && std::string(site) == "service.onion"); nova_string_free(site);
    site = nova_guest_tor_canonical_site_n("8.8.8.8", 7);
    assert(site != nullptr && std::string(site) == "8.8.8.8"); nova_string_free(site);
    assert(nova_guest_tor_canonical_site_n("08.8.8.8", 8) == nullptr);
    assert(nova_guest_tor_canonical_site_n("bad..example", 12) == nullptr);
    assert(nova_guest_tor_canonical_site_n("example.com/path", 16) == nullptr);
    assert(nova_guest_tor_canonical_site_n("", 0) == nullptr);
    auto *destination = nova_guest_tor_canonical_destination_n("EXAMPLE.COM.", 12);
    assert(destination != nullptr && std::string(destination) == "example.com"); nova_string_free(destination);
    destination = nova_guest_tor_canonical_destination_n("192.0.2.10", 10);
    assert(destination != nullptr && std::string(destination) == "192.0.2.10"); nova_string_free(destination);
    destination = nova_guest_tor_canonical_destination_n("::ffff:192.0.2.10", 17);
    assert(destination != nullptr && std::string(destination) == "192.0.2.10"); nova_string_free(destination);
    destination = nova_guest_tor_canonical_destination_n("2001:db8::1", 11);
    assert(destination != nullptr && std::string(destination) == "2001:db8::1"); nova_string_free(destination);
    assert(nova_guest_tor_canonical_destination_n("127.0.0.1", 9) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("10.0.0.1", 8) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("::1", 3) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("::ffff:192.168.1.1", 18) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("127.1", 5) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("0x7f000001", 10) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("localhost", 9) == nullptr);
    assert(nova_guest_tor_canonical_destination_n("bad..example", 12) == nullptr);
    // Phase 7: exercise the complete non-public destination rejection matrix.
    const std::array<std::string, 10> blocked_destinations = {
        "0.0.0.0", "169.254.1.1", "100.64.0.1", "224.0.0.1",
        "255.255.255.255", "::", "fe80::1", "fc00::1", "ff02::1", "::ffff:127.0.0.1"
    };
    for (const auto& host : blocked_destinations)
        assert(nova_guest_tor_canonical_destination_n(host.data(), host.size()) == nullptr);
    const std::array<std::string, 3> accepted_destinations = {
        "1.1.1.1", "2606:4700:4700::1111", "service.onion"
    };
    for (const auto& host : accepted_destinations) {
        char *canonical = nova_guest_tor_canonical_destination_n(host.data(), host.size());
        assert(canonical != nullptr); nova_string_free(canonical);
    }
    const std::string hmac_site = "The quick brown fox jumps over the lazy dog";
    const std::string hmac_key = "key";
    char *username = nova_guest_tor_isolation_username_n(hmac_site.data(), hmac_site.size(), hmac_key.data(), hmac_key.size());
    assert(username != nullptr);
    assert(std::string(username) == "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
    nova_string_free(username);
    assert(nova_guest_tor_isolation_username_n(nullptr, 0, hmac_key.data(), hmac_key.size()) == nullptr);
    // Same destination/session nonce is stable; site or nonce rotation changes identity.
    const std::string site_a = "example.com", site_b = "other.example";
    const std::string nonce_a = "guest-session-nonce-A", nonce_b = "guest-session-nonce-B";
    auto derive_username = [](const std::string& host, const std::string& nonce) {
        return nova_guest_tor_isolation_username_n(host.data(), host.size(), nonce.data(), nonce.size());
    };
    char *identity_a1 = derive_username(site_a, nonce_a);
    char *identity_a2 = derive_username(site_a, nonce_a);
    char *identity_b = derive_username(site_b, nonce_a);
    char *identity_rotated = derive_username(site_a, nonce_b);
    if (identity_a1 == nullptr || identity_a2 == nullptr || identity_b == nullptr || identity_rotated == nullptr) {
        nova_string_free(identity_a1);
        nova_string_free(identity_a2);
        nova_string_free(identity_b);
        nova_string_free(identity_rotated);
        std::abort();
    }
    assert(std::string(identity_a1) == std::string(identity_a2));
    assert(std::string(identity_a1) != std::string(identity_b));
    assert(std::string(identity_a1) != std::string(identity_rotated));
    assert(std::string(identity_a1).find(site_a) == std::string::npos);
    nova_string_free(identity_a1); nova_string_free(identity_a2); nova_string_free(identity_b); nova_string_free(identity_rotated);
    std::array<char, 4> secret{'t', 'e', 's', 't'};
    nova_secure_zero(secret.data(), secret.size());
    assert(std::all_of(secret.begin(), secret.end(), [](char value) { return value == 0; }));
}
static void test_invalid_utf8_is_rejected() {
    const char invalid[] = {static_cast<char>(0xc3), '\0'};
    assert(nova_resolve_navigation(invalid) == nullptr);
    char *url = nullptr; char *reason = nullptr;
    assert(nova_validate_engine_handoff("GET", invalid, &url, &reason) == 0);
    assert(url == nullptr && reason != nullptr && std::string(reason) == "invalid URL");
    nova_string_free(reason);
}
int main() {
    assert(nova_core_abi_version() == NOVA_CORE_ABI_VERSION);
    char *version = nova_core_version();
    assert(version != nullptr && std::string(version) == "0.2.0"); nova_string_free(version);
    test_navigation_vectors(); test_handoff_vectors(); test_length_aware_abi();
    test_invalid_utf8_is_rejected(); test_guest_tor_native_policy();
    std::cout << "Nova C++ core tests passed\\n";
    return 0;
}
