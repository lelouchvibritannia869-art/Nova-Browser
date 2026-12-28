#include <jni.h>
#include "nova_core.h"

#include <cstdint>
#include <cstring>
#include <mbedtls/platform_util.h>
#include <limits>
#include <optional>
#include <string>
#include <string_view>

namespace {

void append_utf8(std::string &out, std::uint32_t cp) {
    if (cp <= 0x7f) {
        out.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7ff) {
        out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
    } else if (cp <= 0xffff) {
        out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
    } else {
        out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
    }
}

std::optional<std::string> java_to_utf8(JNIEnv *env, jstring input) {
    if (input == nullptr) return std::nullopt;
    const jsize length = env->GetStringLength(input);
    const jchar *chars = env->GetStringChars(input, nullptr);
    if (chars == nullptr) return std::nullopt;

    std::string output;
    output.reserve(static_cast<std::size_t>(length) * 3);
    bool valid = true;
    for (jsize i = 0; i < length; ++i) {
        std::uint32_t cp = chars[i];
        if (cp == 0) { valid = false; break; }
        if (cp >= 0xd800 && cp <= 0xdbff) {
            if (i + 1 >= length || chars[i + 1] < 0xdc00 || chars[i + 1] > 0xdfff) {
                valid = false;
                break;
            }
            cp = 0x10000 + ((cp - 0xd800) << 10) + (chars[++i] - 0xdc00);
        } else if (cp >= 0xdc00 && cp <= 0xdfff) {
            valid = false;
            break;
        }
        append_utf8(output, cp);
    }
    env->ReleaseStringChars(input, chars);
    if (!valid) return std::nullopt;
    return output;
}

bool next_utf8(std::string_view input, std::size_t &cursor, std::uint32_t &cp) {
    if (cursor >= input.size()) return false;
    const auto byte = [&](std::size_t i) { return static_cast<unsigned char>(input[i]); };
    const auto first = byte(cursor);
    if (first < 0x80) { cp = first; ++cursor; return true; }
    if ((first & 0xe0) == 0xc0 && cursor + 1 < input.size() && (byte(cursor + 1) & 0xc0) == 0x80) {
        cp = ((first & 0x1f) << 6) | (byte(cursor + 1) & 0x3f);
        cursor += 2; return cp >= 0x80;
    }
    if ((first & 0xf0) == 0xe0 && cursor + 2 < input.size() &&
        (byte(cursor + 1) & 0xc0) == 0x80 && (byte(cursor + 2) & 0xc0) == 0x80) {
        cp = ((first & 0x0f) << 12) | ((byte(cursor + 1) & 0x3f) << 6) | (byte(cursor + 2) & 0x3f);
        cursor += 3; return cp >= 0x800 && !(cp >= 0xd800 && cp <= 0xdfff);
    }
    if ((first & 0xf8) == 0xf0 && cursor + 3 < input.size() &&
        (byte(cursor + 1) & 0xc0) == 0x80 && (byte(cursor + 2) & 0xc0) == 0x80 &&
        (byte(cursor + 3) & 0xc0) == 0x80) {
        cp = ((first & 7) << 18) | ((byte(cursor + 1) & 0x3f) << 12) |
             ((byte(cursor + 2) & 0x3f) << 6) | (byte(cursor + 3) & 0x3f);
        cursor += 4; return cp >= 0x10000 && cp <= 0x10ffff;
    }
    return false;
}

std::optional<std::u16string> utf8_to_java(std::string_view input) {
    std::u16string output;
    output.reserve(input.size());
    std::size_t cursor = 0;
    while (cursor < input.size()) {
        std::uint32_t cp = 0;
        if (!next_utf8(input, cursor, cp)) return std::nullopt;
        if (cp <= 0xffff) {
            output.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            output.push_back(static_cast<char16_t>(0xd800 + (cp >> 10)));
            output.push_back(static_cast<char16_t>(0xdc00 + (cp & 0x3ff)));
        }
    }
    return output;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_browser_engine_NovaCore_nativeGuestTorShouldBlock(JNIEnv *, jclass, jboolean guest, jboolean ready, jboolean bound, jint port, jboolean lost) {
    return nova_guest_tor_should_block(guest, ready, bound, port, lost) == 1 ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_NovaCore_nativeGuestTorRouteDecision(JNIEnv *, jclass, jboolean guest, jboolean verified, jboolean bound, jint port) {
    return static_cast<jint>(nova_guest_tor_route_decision(guest, verified, bound, port));
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_browser_engine_NovaCore_nativeGuestTorRelayAdmit(JNIEnv *, jclass, jboolean guest, jboolean verified, jboolean bound, jboolean running, jint port, jboolean hasSiteOrPending) {
    return nova_guest_tor_relay_admit(guest, verified, bound, running, port, hasSiteOrPending) == 1 ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nova_browser_engine_NovaCore_nativeNextGuestTorGeneration(JNIEnv *, jclass, jlong current) {
    if (current < 0) return -1;
    std::uint64_t next = 0;
    if (nova_guest_tor_next_generation(static_cast<std::uint64_t>(current), &next) != 1 ||
        next > static_cast<std::uint64_t>(std::numeric_limits<jlong>::max())) return -1;
    return static_cast<jlong>(next);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_browser_engine_NovaCore_nativeGuestTorGenerationMatches(JNIEnv *, jclass, jlong current, jlong candidate) {
    if (current < 0 || candidate < 0) return JNI_FALSE;
    return nova_guest_tor_generation_matches(static_cast<std::uint64_t>(current), static_cast<std::uint64_t>(candidate)) == 1 ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nova_browser_engine_NovaCore_nativeGuestTorIsolationUsername(JNIEnv *env, jclass, jstring site, jstring nonce) {
    char *username = nullptr;
    try {
        auto siteUtf8 = java_to_utf8(env, site);
        auto nonceUtf8 = java_to_utf8(env, nonce);
        if (!siteUtf8 || !nonceUtf8) {
            if (nonceUtf8) mbedtls_platform_zeroize(nonceUtf8->data(), nonceUtf8->size());
            return nullptr;
        }
        username = nova_guest_tor_isolation_username_n(
            siteUtf8->data(), siteUtf8->size(), nonceUtf8->data(), nonceUtf8->size());
        mbedtls_platform_zeroize(nonceUtf8->data(), nonceUtf8->size());
        if (username == nullptr) return nullptr;
        const auto length = std::strlen(username);
        if (length > static_cast<std::size_t>(std::numeric_limits<jsize>::max())) {
            nova_string_free(username);
            return nullptr;
        }
        auto result = env->NewByteArray(static_cast<jsize>(length));
        if (result != nullptr) env->SetByteArrayRegion(result, 0, static_cast<jsize>(length),
            reinterpret_cast<const jbyte *>(username));
        nova_string_free(username);
        return result;
    } catch (...) {
        if (username != nullptr) nova_string_free(username);
        return nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_browser_engine_NovaCore_nativeCanonicalGuestTorDestination(JNIEnv *env, jclass, jstring host) {
    char *canonical = nullptr;
    try {
        const auto input = java_to_utf8(env, host);
        if (!input) return nullptr;
        canonical = nova_guest_tor_canonical_destination_n(input->data(), input->size());
        if (canonical == nullptr) return nullptr;
        const auto utf16 = utf8_to_java(std::string_view(canonical));
        nova_string_free(canonical); canonical = nullptr;
        if (!utf16 || utf16->size() > static_cast<std::size_t>(std::numeric_limits<jsize>::max())) return nullptr;
        return env->NewString(reinterpret_cast<const jchar *>(utf16->data()), static_cast<jsize>(utf16->size()));
    } catch (...) { if (canonical != nullptr) nova_string_free(canonical); return nullptr; }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_browser_engine_NovaCore_nativeCanonicalGuestTorSite(JNIEnv *env, jclass, jstring site) {
    char *canonical = nullptr;
    try {
        const auto input = java_to_utf8(env, site);
        if (!input) return nullptr;
        canonical = nova_guest_tor_canonical_site_n(input->data(), input->size());
        if (canonical == nullptr) return nullptr;
        const auto utf16 = utf8_to_java(std::string_view(canonical));
        nova_string_free(canonical); canonical = nullptr;
        if (!utf16 || utf16->size() > static_cast<std::size_t>(std::numeric_limits<jsize>::max())) return nullptr;
        return env->NewString(reinterpret_cast<const jchar *>(utf16->data()), static_cast<jsize>(utf16->size()));
    } catch (...) { if (canonical != nullptr) nova_string_free(canonical); return nullptr; }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_NovaCore_nativeAbiVersion(JNIEnv *, jclass) {
    return static_cast<jint>(nova_core_abi_version());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_browser_engine_NovaCore_nativeResolveNavigation(
    JNIEnv *env, jclass, jstring input) {
    char *resolved = nullptr;
    try {
        auto utf8 = java_to_utf8(env, input);
        if (!utf8) return nullptr;

        resolved = nova_resolve_navigation_n(utf8->data(), utf8->size());
        if (resolved == nullptr) return nullptr;

        auto utf16 = utf8_to_java(std::string_view(resolved));
        nova_string_free(resolved);
        resolved = nullptr;

        if (!utf16 || utf16->size() > static_cast<std::size_t>(std::numeric_limits<jsize>::max()))
            return nullptr;

        return env->NewString(reinterpret_cast<const jchar *>(utf16->data()),
                              static_cast<jsize>(utf16->size()));
    } catch (...) {
        if (resolved != nullptr) nova_string_free(resolved);
        return nullptr;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_browser_engine_NovaCore_nativeCanHandoff(
    JNIEnv *env, jclass, jstring method, jstring rawUrl) {
    try {
        const auto methodUtf8 = java_to_utf8(env, method);
        const auto urlUtf8 = java_to_utf8(env, rawUrl);
        if (!methodUtf8 || !urlUtf8) return JNI_FALSE;
        char *normalized = nullptr;
        char *reason = nullptr;
        const auto allowed = nova_validate_engine_handoff_n(
            methodUtf8->data(), methodUtf8->size(), urlUtf8->data(), urlUtf8->size(),
            &normalized, &reason);
        nova_string_free(normalized);
        nova_string_free(reason);
        return allowed == 1 ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}
