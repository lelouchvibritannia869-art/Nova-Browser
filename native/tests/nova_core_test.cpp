#include "nova_core.h"

#include <cassert>
#include <fstream>
#include <iostream>
#include <string>

#ifndef NOVA_NAVIGATION_FIXTURES
#error NOVA_NAVIGATION_FIXTURES must point to the shared parity fixture file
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
        if (expected == "ERR") {
            assert(actual == nullptr);
        } else {
            assert(actual != nullptr);
            assert(expected == actual);
        }
        nova_string_free(actual);
        ++count;
    }
    assert(count >= 14);
}

static void test_engine_handoff() {
    char *url = nullptr;
    char *reason = nullptr;
    assert(nova_validate_engine_handoff("GET", "https://example.com/a/../b", &url, &reason) == 1);
    assert(url != nullptr && std::string(url) == "https://example.com/b");
    assert(reason == nullptr);
    nova_string_free(url);

    assert(nova_validate_engine_handoff("POST", "https://example.com", &url, &reason) == 0);
    assert(url == nullptr && reason != nullptr);
    assert(std::string(reason) == "only GET requests can be handed off");
    nova_string_free(reason);

    assert(nova_validate_engine_handoff("GET", "javascript:alert(1)", &url, &reason) == 0);
    assert(url == nullptr && reason != nullptr);
    assert(std::string(reason) == "only HTTP(S) URLs can be handed off");
    nova_string_free(reason);

    assert(nova_validate_engine_handoff("GET", "https://user:pass@example.com", &url, &reason) == 0);
    assert(url == nullptr && reason != nullptr);
    assert(std::string(reason) == "credential-bearing URLs cannot be handed off");
    nova_string_free(reason);
}

int main() {
    assert(nova_core_abi_version() == NOVA_CORE_ABI_VERSION);
    char *version = nova_core_version();
    assert(version != nullptr && std::string(version) == "0.1.0");
    nova_string_free(version);
    test_navigation_vectors();
    test_engine_handoff();
    std::cout << "Nova C++ core tests passed\\n";
    return 0;
}
