#include "nova_core.h"

#include <ada_c.h>

#include <algorithm>
#include <cctype>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <utility>

namespace {

struct AdaUrlDeleter {
    void operator()(void *value) const noexcept {
        if (value != nullptr) ada_free(value);
    }
};
using AdaUrl = std::unique_ptr<void, AdaUrlDeleter>;

struct ParsedUrl {
    std::string protocol;
    std::string hostname;
    std::string href;
    bool has_non_empty_username = false;
    bool has_password = false;
};

std::string copy_ada_string(ada_string value) {
    if (value.data == nullptr || value.length == 0) return {};
    return std::string(value.data, value.length);
}

std::optional<ParsedUrl> parse_url(std::string_view input) {
    // ada_parse documents a null-terminated UTF-8 input; keep ownership local.
    const std::string terminated(input);
    AdaUrl parsed(ada_parse(terminated.c_str(), terminated.size()));
    if (!parsed || !ada_is_valid(parsed.get())) return std::nullopt;

    ParsedUrl result;
    result.protocol = copy_ada_string(ada_get_protocol(parsed.get()));
    result.hostname = copy_ada_string(ada_get_hostname(parsed.get()));
    result.href = copy_ada_string(ada_get_href(parsed.get()));
    result.has_non_empty_username = ada_has_non_empty_username(parsed.get());
    result.has_password = ada_has_password(parsed.get());
    return result;
}

bool is_ascii_space(unsigned char value) noexcept {
    return value == 0x09 || value == 0x0a || value == 0x0b ||
           value == 0x0c || value == 0x0d || value == 0x20;
}

bool decode_utf8(std::string_view value, std::size_t offset,
                 std::uint32_t &codepoint, std::size_t &width) noexcept {
    if (offset >= value.size()) return false;
    const auto first = static_cast<unsigned char>(value[offset]);
    if (first < 0x80) { codepoint = first; width = 1; return true; }
    if ((first & 0xe0) == 0xc0 && offset + 1 < value.size()) {
        codepoint = ((first & 0x1f) << 6) |
                    (static_cast<unsigned char>(value[offset + 1]) & 0x3f);
        width = 2; return codepoint >= 0x80;
    }
    if ((first & 0xf0) == 0xe0 && offset + 2 < value.size()) {
        codepoint = ((first & 0x0f) << 12) |
                    ((static_cast<unsigned char>(value[offset + 1]) & 0x3f) << 6) |
                    (static_cast<unsigned char>(value[offset + 2]) & 0x3f);
        width = 3; return codepoint >= 0x800 && !(codepoint >= 0xd800 && codepoint <= 0xdfff);
    }
    if ((first & 0xf8) == 0xf0 && offset + 3 < value.size()) {
        codepoint = ((first & 0x07) << 18) |
                    ((static_cast<unsigned char>(value[offset + 1]) & 0x3f) << 12) |
                    ((static_cast<unsigned char>(value[offset + 2]) & 0x3f) << 6) |
                    (static_cast<unsigned char>(value[offset + 3]) & 0x3f);
        width = 4; return codepoint >= 0x10000 && codepoint <= 0x10ffff;
    }
    width = 1;
    codepoint = first;
    return false;
}

bool is_unicode_whitespace(std::uint32_t cp) noexcept {
    return (cp >= 0x0009 && cp <= 0x000d) || cp == 0x0020 ||
           cp == 0x0085 || cp == 0x00a0 || cp == 0x1680 ||
           (cp >= 0x2000 && cp <= 0x200a) || cp == 0x2028 ||
           cp == 0x2029 || cp == 0x202f || cp == 0x205f || cp == 0x3000;
}

std::string_view trim_unicode_whitespace(std::string_view value) noexcept {
    std::size_t begin = 0;
    while (begin < value.size()) {
        std::uint32_t cp = 0; std::size_t width = 1;
        if (!decode_utf8(value, begin, cp, width) || !is_unicode_whitespace(cp)) break;
        begin += width;
    }
    std::size_t end = begin;
    std::size_t cursor = begin;
    while (cursor < value.size()) {
        std::uint32_t cp = 0; std::size_t width = 1;
        const bool valid = decode_utf8(value, cursor, cp, width);
        if (!valid || !is_unicode_whitespace(cp)) end = cursor + width;
        cursor += width;
    }
    return value.substr(begin, end - begin);
}

std::string ascii_lower(std::string_view value) {
    std::string result(value);
    std::transform(result.begin(), result.end(), result.begin(), [](unsigned char ch) {
        return static_cast<char>(ch >= 'A' && ch <= 'Z' ? ch + ('a' - 'A') : ch);
    });
    return result;
}

bool starts_with_search_operator(std::string_view value) {
    static constexpr std::string_view operators[] = {
        "site:", "filetype:", "inurl:", "intitle:", "allintitle:",
        "intext:", "allintext:", "before:", "after:"
    };
    const auto lower = ascii_lower(value);
    return std::any_of(std::begin(operators), std::end(operators), [&](auto op) {
        return lower.starts_with(op);
    });
}

bool looks_like_host_port(std::string_view value) {
    const auto colon = value.find(':');
    if (colon == std::string_view::npos) return false;
    const auto host = value.substr(0, colon);
    if (host.empty() || (host.find('.') == std::string_view::npos &&
                         ascii_lower(host) != "localhost")) return false;
    const auto remainder = value.substr(colon + 1);
    const auto end = remainder.find_first_of("/?#");
    const auto port = remainder.substr(0, end);
    return !port.empty() && std::all_of(port.begin(), port.end(), [](unsigned char ch) {
        return ch >= '0' && ch <= '9';
    });
}

bool has_whitespace(std::string_view value) {
    std::size_t cursor = 0;
    while (cursor < value.size()) {
        std::uint32_t cp = 0; std::size_t width = 1;
        const bool valid = decode_utf8(value, cursor, cp, width);
        if (!valid) return false;
        if (is_unicode_whitespace(cp)) return true;
        cursor += width;
    }
    return false;
}

char *duplicate_string(std::string_view value) noexcept {
    if (value.size() == static_cast<std::size_t>(-1)) return nullptr;
    auto *copy = static_cast<char *>(std::malloc(value.size() + 1));
    if (copy == nullptr) return nullptr;
    if (!value.empty()) std::memcpy(copy, value.data(), value.size());
    copy[value.size()] = '\0';
    return copy;
}

std::optional<std::string> resolve_navigation(std::string_view input) {
    const auto value = trim_unicode_whitespace(input);
    if (value.empty()) return std::nullopt;
    if (starts_with_search_operator(value)) return "SEARCH:" + std::string(value);

    if (looks_like_host_port(value)) {
        auto parsed = parse_url(std::string("https://") + std::string(value));
        if (!parsed || parsed->hostname.empty()) return std::nullopt;
        return parsed->href;
    }

    if (auto parsed = parse_url(value)) {
        if (parsed->protocol != "http:" && parsed->protocol != "https:")
            return std::nullopt;
        if (parsed->hostname.empty()) return std::nullopt;
        return parsed->href;
    }

    if (has_whitespace(value) || value.find('.') == std::string_view::npos)
        return "SEARCH:" + std::string(value);

    auto parsed = parse_url(std::string("https://") + std::string(value));
    if (!parsed || parsed->hostname.empty()) return std::nullopt;
    return parsed->href;
}

struct HandoffResult {
    bool allowed;
    std::string value;
};

HandoffResult validate_handoff(std::string_view method, std::string_view raw_url) {
    if (ascii_lower(method) != "get")
        return {false, "only GET requests can be handed off"};
    auto parsed = parse_url(raw_url);
    if (!parsed) return {false, "invalid URL"};
    if (parsed->protocol != "http:" && parsed->protocol != "https:")
        return {false, "only HTTP(S) URLs can be handed off"};
    if (parsed->has_non_empty_username || parsed->has_password)
        return {false, "credential-bearing URLs cannot be handed off"};
    if (parsed->hostname.empty()) return {false, "invalid URL"};
    return {true, std::move(parsed->href)};
}

} // namespace

extern "C" char *nova_core_version(void) {
    return duplicate_string("0.1.0");
}

extern "C" uint32_t nova_core_abi_version(void) {
    return NOVA_CORE_ABI_VERSION;
}

extern "C" char *nova_resolve_navigation(const char *input) {
    if (input == nullptr) return nullptr;
    try {
        const auto result = resolve_navigation(input);
        return result ? duplicate_string(*result) : nullptr;
    } catch (...) {
        return nullptr;
    }
}

extern "C" int32_t nova_validate_engine_handoff(
    const char *method, const char *raw_url, char **normalized_url, char **reason) {
    if (normalized_url != nullptr) *normalized_url = nullptr;
    if (reason != nullptr) *reason = nullptr;
    if (method == nullptr || raw_url == nullptr || normalized_url == nullptr || reason == nullptr)
        return 0;
    try {
        const auto result = validate_handoff(method, raw_url);
        if (result.allowed) {
            *normalized_url = duplicate_string(result.value);
            return *normalized_url != nullptr ? 1 : 0;
        }
        *reason = duplicate_string(result.value);
        return 0;
    } catch (...) {
        *reason = duplicate_string("invalid URL");
        return 0;
    }
}

extern "C" void nova_string_free(char *value) {
    std::free(value);
}
