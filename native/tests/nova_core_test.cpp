#include "nova_core.h"

#ifdef NDEBUG
#undef NDEBUG
#endif
#include <cassert>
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
    std::ifstream input(NOVA_NAVIGATION_FIXTURES);
    assert(input.good());
    std::string line;
    std::size_t count = 0;
    while (std::getline(input, line)) {
        if (line.empty() || line[0] == '#') continue;
        const auto split = line.find('\t');
        assert(split != std::string::npos);
        const auto raw = line.substr(0, split);
        const auto expected = line.substr(split + 1);
        char *actual = nova_resolve_navigation(raw.c_str());
        if (expected == "ERR") assert(actual == nullptr);
        else { assert(actual != nullptr); assert(expected == actual); }
        nova_string_free(actual);
        ++count;
    }
    assert(count >= 20);
}

static void test_handoff_vectors() {
    std::ifstream input(NOVA_HANDOFF_FIXTURES);
    assert(input.good());
    std::string line;
    std::size_t count = 0;
    while (std::getline(input, line)) {
        if (line.empty() || line[0] == '#') continue;
        const auto first = line.find('\t');
        const auto second = line.find('\t', first + 1);
        assert(first != std::string::npos && second != std::string::npos);
        const auto method = line.substr(0, first);
        const auto raw_url = line.substr(first + 1, second - first - 1);
        const auto expected = line.substr(second + 1);
        char *url = nullptr;
        char *reason = nullptr;
        const auto allowed = nova_validate_engine_handoff(method.c_str(), raw_url.c_str(), &url, &reason);
        if (expected.starts_with("http://") || expected.starts_with("https://")) {
            assert(allowed == 1 && url != nullptr && reason == nullptr);
            assert(expected == url);
        } else {
            assert(allowed == 0 && url == nullptr && reason != nullptr);
            assert(expected == reason);
        }
        nova_string_free(url);
        nova_string_free(reason);
        ++count;
    }
    assert(count >= 7);
}

static void test_length_aware_abi() {
    const std::string input = "example.com";
    char *resolved = nova_resolve_navigation_n(input.data(), input.size());
    assert(resolved != nullptr && std::string(resolved) == "https://example.com/");
    nova_string_free(resolved);

    const char embedded_nul[] = {'e', 'x', '\\0', 'a'};
    assert(nova_resolve_navigation_n(embedded_nul, sizeof(embedded_nul)) == nullptr);

    const std::string method = "GET";
    const std::string url = "https://example.com/path";
    char *normalized = nullptr;
    char *reason = nullptr;
    assert(nova_validate_engine_handoff_n(method.data(), method.size(), url.data(), url.size(),
                                          &normalized, &reason) == 1);
    assert(normalized != nullptr && std::string(normalized) == url && reason == nullptr);
    nova_string_free(normalized);
    nova_string_free(reason);
}

static void test_invalid_utf8_is_rejected() {
    const char invalid[] = {static_cast<char>(0xc3), '\0'};
    assert(nova_resolve_navigation(invalid) == nullptr);
    char *url = nullptr;
    char *reason = nullptr;
    assert(nova_validate_engine_handoff("GET", invalid, &url, &reason) == 0);
    assert(url == nullptr && reason != nullptr && std::string(reason) == "invalid URL");
    nova_string_free(reason);
}

int main() {
    assert(nova_core_abi_version() == NOVA_CORE_ABI_VERSION);
    char *version = nova_core_version();
    assert(version != nullptr && std::string(version) == "0.1.0");
    nova_string_free(version);
    test_navigation_vectors();
    test_handoff_vectors();
    test_length_aware_abi();
    test_invalid_utf8_is_rejected();
    std::cout << "Nova C++ core tests passed\\n";
    return 0;
}
