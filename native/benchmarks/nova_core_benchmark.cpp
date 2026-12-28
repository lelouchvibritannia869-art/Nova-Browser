#include "nova_core.h"
#include <array>
#include <chrono>
#include <cstddef>
#include <cstring>
#include <iostream>

int main() {
    constexpr std::array<const char *, 7> inputs = {
        "https://example.com/path?q=1", "example.com:8443/path", "site:example.com",
        "Nova Browser", "bücher.de", "http://127.0.0.1:8080", "javascript:alert(1)"
    };
    constexpr std::size_t iterations = 20000;
    std::size_t sink = 0;
    std::cout << "C++20 navigation resolver; iterations per input=" << iterations << '\n';
    for (const auto *input : inputs) {
        const auto start = std::chrono::steady_clock::now();
        for (std::size_t i = 0; i < iterations; ++i) {
            char *result = nova_resolve_navigation(input);
            if (result != nullptr) { sink += std::strlen(result); nova_string_free(result); }
        }
        const auto elapsed = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - start).count();
        std::cout << input << " ns/op=" << elapsed / static_cast<long long>(iterations) << '\n';
    }
    std::cout << "sink=" << sink << '\n';
}
