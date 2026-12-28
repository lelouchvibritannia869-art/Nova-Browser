#include "nova_core.h"
#include <ada.h>
#include <arpa/inet.h>
#include <array>
#include <mbedtls/md.h>
#include <mbedtls/platform_util.h>

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iterator>
#include <optional>
#include <string>
#include <string_view>
#include <utility>

namespace {

bool is_ascii_digit(unsigned char ch) noexcept { return ch >= '0' && ch <= '9'; }
bool is_ascii_digit_or_dot(unsigned char ch) noexcept { return is_ascii_digit(ch) || ch == '.'; }
bool is_ascii_hex_digit(unsigned char ch) noexcept {
    return is_ascii_digit(ch) || (ch >= 'a' && ch <= 'f');
}
bool is_ipv6_host_char(unsigned char ch) noexcept {
    return is_ascii_hex_digit(ch) || ch == ':' || ch == '.';
}
bool is_domain_label_char(unsigned char ch) noexcept {
    return (ch >= 'a' && ch <= 'z') || is_ascii_digit(ch) || ch == '-';
}
bool is_zero_byte(unsigned char value) noexcept { return value == 0; }
bool is_ff_byte(unsigned char value) noexcept { return value == 255; }


bool decode_utf8(std::string_view value, std::size_t offset,
                 std::uint32_t &codepoint, std::size_t &width) noexcept {
    if (offset >= value.size()) return false;
    const auto byte = [&](std::size_t index) { return static_cast<unsigned char>(value[index]); };
    const auto first = byte(offset);
    if (first < 0x80) { codepoint = first; width = 1; return true; }
    if ((first & 0xe0) == 0xc0 && offset + 1 < value.size() && (byte(offset + 1) & 0xc0) == 0x80) {
        codepoint = ((first & 0x1f) << 6) | (byte(offset + 1) & 0x3f);
        width = 2; return codepoint >= 0x80;
    }
    if ((first & 0xf0) == 0xe0 && offset + 2 < value.size() &&
        (byte(offset + 1) & 0xc0) == 0x80 && (byte(offset + 2) & 0xc0) == 0x80) {
        codepoint = ((first & 0x0f) << 12) | ((byte(offset + 1) & 0x3f) << 6) | (byte(offset + 2) & 0x3f);
        width = 3; return codepoint >= 0x800 && !(codepoint >= 0xd800 && codepoint <= 0xdfff);
    }
    if ((first & 0xf8) == 0xf0 && offset + 3 < value.size() &&
        (byte(offset + 1) & 0xc0) == 0x80 && (byte(offset + 2) & 0xc0) == 0x80 &&
        (byte(offset + 3) & 0xc0) == 0x80) {
        codepoint = ((first & 0x07) << 18) | ((byte(offset + 1) & 0x3f) << 12) |
                    ((byte(offset + 2) & 0x3f) << 6) | (byte(offset + 3) & 0x3f);
        width = 4; return codepoint >= 0x10000 && codepoint <= 0x10ffff;
    }
    width = 1; codepoint = first; return false;
}

bool is_valid_utf8(std::string_view value) noexcept {
    std::size_t cursor = 0;
    while (cursor < value.size()) {
        std::uint32_t cp = 0; std::size_t width = 1;
        if (!decode_utf8(value, cursor, cp, width) || cp == 0) return false;
        cursor += width;
    }
    return true;
}

bool is_unicode_whitespace(std::uint32_t cp) noexcept {
    return (cp >= 0x0009 && cp <= 0x000d) || cp == 0x0020 || cp == 0x0085 ||
           cp == 0x00a0 || cp == 0x1680 || (cp >= 0x2000 && cp <= 0x200a) ||
           cp == 0x2028 || cp == 0x2029 || cp == 0x202f || cp == 0x205f || cp == 0x3000;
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

bool ascii_equal_ignore_case(std::string_view left, std::string_view right) noexcept {
    if (left.size() != right.size()) return false;
    for (std::size_t i = 0; i < left.size(); ++i) {
        auto a = static_cast<unsigned char>(left[i]);
        auto b = static_cast<unsigned char>(right[i]);
        if (a >= 'A' && a <= 'Z') a = static_cast<unsigned char>(a + ('a' - 'A'));
        if (b >= 'A' && b <= 'Z') b = static_cast<unsigned char>(b + ('a' - 'A'));
        if (a != b) return false;
    }
    return true;
}

bool starts_with_ascii_ignore_case(std::string_view value, std::string_view prefix) noexcept {
    return value.size() >= prefix.size() && ascii_equal_ignore_case(value.substr(0, prefix.size()), prefix);
}

bool starts_with_search_operator(std::string_view value) {
    static constexpr std::string_view operators[] = {
        "site:", "filetype:", "inurl:", "intitle:", "allintitle:",
        "intext:", "allintext:", "before:", "after:"
    };
    return std::any_of(std::begin(operators), std::end(operators), [&](auto op) {
        return starts_with_ascii_ignore_case(value, op);
    });
}

bool looks_like_host_port(std::string_view value) {
    const auto colon = value.find(':');
    if (colon == std::string_view::npos) return false;
    const auto host = value.substr(0, colon);
    if (host.empty() || (host.find('.') == std::string_view::npos && !ascii_equal_ignore_case(host, "localhost")))
        return false;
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
        if (!decode_utf8(value, cursor, cp, width)) return false;
        if (is_unicode_whitespace(cp)) return true;
        cursor += width;
    }
    return false;
}

char *duplicate_string(std::string_view value) noexcept {
    auto *copy = static_cast<char *>(std::malloc(value.size() + 1));
    if (copy == nullptr) return nullptr;
    if (!value.empty()) std::memcpy(copy, value.data(), value.size());
    copy[value.size()] = '\0';
    return copy;
}

std::optional<std::string> resolve_navigation(std::string_view input) {
    if (!is_valid_utf8(input)) return std::nullopt;
    const auto value = trim_unicode_whitespace(input);
    if (value.empty()) return std::nullopt;
    if (starts_with_search_operator(value)) return "SEARCH:" + std::string(value);

    if (looks_like_host_port(value)) {
        std::string candidate("https://");
        candidate.append(value);
        auto parsed = ada::parse<ada::url_aggregator>(std::string_view(candidate));
        if (!parsed || parsed->get_hostname().empty()) return std::nullopt;
        return std::string(parsed->get_href());
    }

    auto parsed = ada::parse<ada::url_aggregator>(value);
    if (parsed) {
        const auto protocol = parsed->get_protocol();
        if (protocol != "http:" && protocol != "https:") return std::nullopt;
        if (parsed->get_hostname().empty()) return std::nullopt;
        return std::string(parsed->get_href());
    }

    if (has_whitespace(value) || value.find('.') == std::string_view::npos)
        return "SEARCH:" + std::string(value);

    std::string candidate("https://");
    candidate.append(value);
    parsed = ada::parse<ada::url_aggregator>(std::string_view(candidate));
    if (!parsed || parsed->get_hostname().empty()) return std::nullopt;
    return std::string(parsed->get_href());
}

struct HandoffResult { bool allowed; std::string value; };

HandoffResult validate_handoff(std::string_view method, std::string_view raw_url) {
    if (!is_valid_utf8(method) || !is_valid_utf8(raw_url)) return {false, "invalid URL"};
    if (!ascii_equal_ignore_case(method, "GET")) return {false, "only GET requests can be handed off"};
    auto parsed = ada::parse<ada::url_aggregator>(raw_url);
    if (!parsed) return {false, "invalid URL"};
    const auto protocol = parsed->get_protocol();
    if (protocol != "http:" && protocol != "https:")
        return {false, "only HTTP(S) URLs can be handed off"};
    if (parsed->has_non_empty_username() || parsed->has_password())
        return {false, "credential-bearing URLs cannot be handed off"};
    if (parsed->get_hostname().empty()) return {false, "invalid URL"};
    return {true, std::string(parsed->get_href())};
}

} // namespace

extern "C" char *nova_core_version(void) { return duplicate_string("0.2.0"); }
extern "C" uint32_t nova_core_abi_version(void) { return NOVA_CORE_ABI_VERSION; }

extern "C" int32_t nova_guest_tor_route_decision(int32_t guest_mode, int32_t tor_verified, int32_t service_bound, int32_t socks_port) {
    if (guest_mode == 0) return 1;
    if (guest_mode != 1) return 0;
    return tor_verified != 0 && service_bound != 0 && socks_port >= 1 && socks_port <= 65535 ? 2 : 0;
}
extern "C" int32_t nova_guest_tor_should_block(int32_t guest_mode, int32_t tor_ready, int32_t service_bound, int32_t socks_port, int32_t tor_lost) {
    if (guest_mode == 0) return 0;
    return tor_lost != 0 || nova_guest_tor_route_decision(guest_mode, tor_ready, service_bound, socks_port) != 2;
}
extern "C" int32_t nova_guest_tor_relay_admit(int32_t guest_mode, int32_t tor_verified, int32_t service_bound, int32_t relay_running, int32_t socks_port, int32_t has_site_or_pending) {
    return guest_mode == 1 && tor_verified != 0 && service_bound != 0 && relay_running != 0 &&
        socks_port >= 1 && socks_port <= 65535 && has_site_or_pending != 0 ? 1 : 0;
}
extern "C" int32_t nova_guest_tor_next_generation(uint64_t current, uint64_t *next) {
    if (next == nullptr || current == UINT64_MAX) return 0;
    *next = current + 1;
    return 1;
}
extern "C" int32_t nova_guest_tor_generation_matches(uint64_t current, uint64_t candidate) {
    return current == candidate ? 1 : 0;
}
extern "C" char *nova_guest_tor_canonical_site_n(const char *site, std::size_t site_length) {
    if (site == nullptr || site_length == 0 || site_length > 253) return nullptr;
    try {
        const std::string_view input(site, site_length);
        if (!is_valid_utf8(input) || has_whitespace(input)) return nullptr;
        std::string value(input);
        for (auto &ch : value) {
            const auto byte = static_cast<unsigned char>(ch);
            if (byte >= 'A' && byte <= 'Z') ch = static_cast<char>(byte + ('a' - 'A'));
            else if (byte >= 0x80 || ch == '/' || ch == '\\' || ch == '@' || ch == '%' || ch == '?' || ch == '#') return nullptr;
        }
        if (value.empty() || value.front() == '.' || value.back() == '.') return nullptr;
        if (std::all_of(value.begin(), value.end(), is_ascii_digit_or_dot)) {
            std::size_t start = 0;
            std::size_t parts = 0;
            while (start < value.size()) {
                const auto end = value.find('.', start);
                const auto part = std::string_view(value).substr(start, end == std::string::npos ? value.size() - start : end - start);
                if (part.empty() || part.size() > 3 || (part.size() > 1 && part.front() == '0') ||
                    !std::all_of(part.begin(), part.end(), is_ascii_digit)) return nullptr;
                unsigned int octet = 0;
                for (const auto ch : part) octet = octet * 10 + static_cast<unsigned int>(ch - '0');
                if (octet > 255) return nullptr;
                ++parts;
                if (end == std::string::npos) break;
                start = end + 1;
            }
            return parts == 4 ? duplicate_string(value) : nullptr;
        }
        if (value.find(':') != std::string::npos) {
            if (!std::all_of(value.begin(), value.end(), is_ipv6_host_char)) return nullptr;
            const std::string candidate = "http://[" + value + "]/";
            auto parsed = ada::parse<ada::url_aggregator>(std::string_view(candidate));
            if (!parsed || parsed->get_hostname().empty()) return nullptr;
            return duplicate_string(value);
        }
        std::size_t start = 0;
        while (start < value.size()) {
            const auto end = value.find('.', start);
            const auto label = std::string_view(value).substr(start, end == std::string::npos ? value.size() - start : end - start);
            if (label.empty() || label.size() > 63 || label.front() == '-' || label.back() == '-') return nullptr;
            if (!std::all_of(label.begin(), label.end(), is_domain_label_char)) return nullptr;
            if (end == std::string::npos) break;
            start = end + 1;
        }
        const auto dot = value.rfind('.');
        const auto last = value.substr(dot == std::string::npos ? 0 : dot + 1);
        if (std::all_of(last.begin(), last.end(), is_ascii_digit)) return nullptr;
        return duplicate_string(value);
    } catch (...) { return nullptr; }
}

extern "C" char *nova_guest_tor_isolation_username_n(
    const char *site, std::size_t site_length, const char *nonce, std::size_t nonce_length) {
    if (site == nullptr || nonce == nullptr || site_length == 0 || site_length > 253 ||
        nonce_length == 0 || nonce_length > 255) return nullptr;
    std::array<unsigned char, 32> digest{};
    static constexpr char hex[] = "0123456789abcdef";
    std::array<char, 65> encoded{};
    const auto *info = mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
    if (info == nullptr) return nullptr;
    const int status = mbedtls_md_hmac(
        info, reinterpret_cast<const unsigned char *>(nonce), nonce_length,
        reinterpret_cast<const unsigned char *>(site), site_length, digest.data());
    if (status != 0) {
        mbedtls_platform_zeroize(digest.data(), digest.size());
        return nullptr;
    }
    for (std::size_t i = 0; i < digest.size(); ++i) {
        encoded[i * 2] = hex[(digest[i] >> 4) & 0x0f];
        encoded[i * 2 + 1] = hex[digest[i] & 0x0f];
    }
    mbedtls_platform_zeroize(digest.data(), digest.size());
    return duplicate_string(std::string_view(encoded.data(), 64));
}

extern "C" char *nova_guest_tor_canonical_destination_n(const char *host, std::size_t host_length) {
    if (host == nullptr || host_length == 0 || host_length > 253) return nullptr;
    try {
        std::string value(host, host_length);
        if (!is_valid_utf8(value) || has_whitespace(value)) return nullptr;
        if (!value.empty() && value.back() == '.') value.pop_back();
        if (value.empty()) return nullptr;
        for (auto &ch : value) {
            const auto byte = static_cast<unsigned char>(ch);
            if (byte >= 'A' && byte <= 'Z') ch = static_cast<char>(byte + ('a' - 'A'));
            else if (byte >= 0x80 || ch == '/' || ch == '\\' || ch == '@' || ch == '%' || ch == '?' || ch == '#') return nullptr;
        }
        std::array<unsigned char, 16> bytes{};
        std::array<unsigned char, 4> ipv4{};
        char rendered[INET6_ADDRSTRLEN]{};
        if (value.find(':') != std::string::npos) {
            if (inet_pton(AF_INET6, value.c_str(), bytes.data()) != 1) return nullptr;
            const bool mapped = std::all_of(bytes.begin(), bytes.begin() + 10, is_zero_byte) &&
                bytes[10] == 0xff && bytes[11] == 0xff;
            const bool compatible = std::all_of(bytes.begin(), bytes.begin() + 12, is_zero_byte);
            if (mapped || compatible) {
                std::copy(bytes.begin() + 12, bytes.end(), ipv4.begin());
                const auto first = ipv4[0], second = ipv4[1];
                const bool blocked = first == 0 || first == 10 || first == 127 ||
                    (first == 169 && second == 254) || (first == 172 && second >= 16 && second <= 31) ||
                    (first == 192 && second == 168) || (first == 100 && second >= 64 && second <= 127) ||
                    (first >= 224 && first <= 239) ||
                    std::all_of(ipv4.begin(), ipv4.end(), is_ff_byte);
                if (blocked || inet_ntop(AF_INET, ipv4.data(), rendered, sizeof(rendered)) == nullptr) return nullptr;
                return duplicate_string(rendered);
            }
            const bool unspecified = std::all_of(bytes.begin(), bytes.end(), is_zero_byte);
            const bool loopback = std::all_of(bytes.begin(), bytes.end() - 1, is_zero_byte) && bytes[15] == 1;
            const bool unique_local = (bytes[0] & 0xfe) == 0xfc;
            const bool link_local = bytes[0] == 0xfe && (bytes[1] & 0xc0) == 0x80;
            const bool site_local = bytes[0] == 0xfe && (bytes[1] & 0xc0) == 0xc0;
            const bool multicast = bytes[0] == 0xff;
            if (unspecified || loopback || unique_local || link_local || site_local || multicast ||
                inet_ntop(AF_INET6, bytes.data(), rendered, sizeof(rendered)) == nullptr) return nullptr;
            return duplicate_string(rendered);
        }
        if (std::all_of(value.begin(), value.end(), [](unsigned char ch) { return (ch >= '0' && ch <= '9') || ch == '.'; })) {
            if (inet_pton(AF_INET, value.c_str(), ipv4.data()) != 1) return nullptr;
            const auto first = ipv4[0], second = ipv4[1];
            const bool blocked = first == 0 || first == 10 || first == 127 ||
                (first == 169 && second == 254) || (first == 172 && second >= 16 && second <= 31) ||
                (first == 192 && second == 168) || (first == 100 && second >= 64 && second <= 127) ||
                (first >= 224 && first <= 239) ||
                std::all_of(ipv4.begin(), ipv4.end(), [](unsigned char b) { return b == 255; });
            if (blocked || inet_ntop(AF_INET, ipv4.data(), rendered, sizeof(rendered)) == nullptr) return nullptr;
            return duplicate_string(rendered);
        }
        std::size_t start = 0;
        while (start < value.size()) {
            const auto dot = value.find('.', start);
            const auto label = std::string_view(value).substr(start, dot == std::string::npos ? value.size() - start : dot - start);
            if (label.empty() || label.size() > 63 || label.front() == '-' || label.back() == '-') return nullptr;
            if (!std::all_of(label.begin(), label.end(), [](unsigned char ch) {
                return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '-';
            })) return nullptr;
            if (dot == std::string::npos) break;
            start = dot + 1;
        }
        if (value == "localhost" || value.ends_with(".localhost") || value == "localdomain" ||
            value.ends_with(".localdomain") || value == "local" || value.ends_with(".local")) return nullptr;
        const auto dot = value.rfind('.');
        const auto last = value.substr(dot == std::string::npos ? 0 : dot + 1);
        if (std::all_of(last.begin(), last.end(), [](unsigned char ch) { return ch >= '0' && ch <= '9'; })) return nullptr;
        if (last.size() >= 2 && last[0] == '0' && last[1] == 'x' &&
            std::all_of(last.begin() + 2, last.end(), is_ascii_hex_digit)) return nullptr;
        return duplicate_string(value);
    } catch (...) { return nullptr; }
}

extern "C" char *nova_resolve_navigation_n(const char *input, std::size_t input_length) {
    if (input == nullptr) return nullptr;
    try {
        const auto result = resolve_navigation(std::string_view(input, input_length));
        return result ? duplicate_string(*result) : nullptr;
    } catch (...) { return nullptr; }
}

extern "C" char *nova_resolve_navigation(const char *input) {
    return input == nullptr ? nullptr : nova_resolve_navigation_n(input, std::strlen(input));
}

extern "C" int32_t nova_validate_engine_handoff_n(
    const char *method, std::size_t method_length,
    const char *raw_url, std::size_t raw_url_length,
    char **normalized_url, char **reason) {
    if (normalized_url != nullptr) *normalized_url = nullptr;
    if (reason != nullptr) *reason = nullptr;
    if (method == nullptr || raw_url == nullptr || normalized_url == nullptr || reason == nullptr) return 0;
    try {
        const auto result = validate_handoff(
            std::string_view(method, method_length), std::string_view(raw_url, raw_url_length));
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

extern "C" int32_t nova_validate_engine_handoff(
    const char *method, const char *raw_url, char **normalized_url, char **reason) {
    if (method == nullptr || raw_url == nullptr) {
        if (normalized_url != nullptr) *normalized_url = nullptr;
        if (reason != nullptr) *reason = nullptr;
        return 0;
    }
    return nova_validate_engine_handoff_n(method, std::strlen(method), raw_url, std::strlen(raw_url),
                                          normalized_url, reason);
}

extern "C" void nova_secure_zero(void *data, std::size_t length) {
    if (data != nullptr && length > 0) mbedtls_platform_zeroize(data, length);
}

extern "C" void nova_string_free(char *value) { std::free(value); }
