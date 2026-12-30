#include <jni.h>
#include <cstdint>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

#ifdef NOVA_HAS_BLOOD_POLICY
// Strong reference when CMake has linked the generated Blood ARM64 cdylib.
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready);
#else
// Weak reference keeps non-Blood and unsupported-ABI builds loadable.
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready) __attribute__((weak));
#endif

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_browser_engine_NovaCore_nativeResolveNavigation(
    JNIEnv *env, jclass, jstring input) {
    if (input == nullptr) return nullptr;
    const char *utf = env->GetStringUTFChars(input, nullptr);
    if (utf == nullptr) return nullptr;
    char *resolved = nova_resolve_navigation(utf);
    env->ReleaseStringUTFChars(input, utf);
    if (resolved == nullptr) return nullptr;
    jstring result = env->NewStringUTF(resolved);
    nova_string_free(resolved);
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeGuestTorMayNavigate(
    JNIEnv *, jclass, jint control_ready) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_guest_tor_may_navigate == nullptr) return -1;
#endif
    return static_cast<jint>(
        nova_guest_tor_may_navigate(static_cast<int32_t>(control_ready != 0)));
}
