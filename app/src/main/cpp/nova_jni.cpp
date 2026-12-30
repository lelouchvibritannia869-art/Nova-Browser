#include <jni.h>
#include <cstdint>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

#ifdef NOVA_HAS_BLOOD_POLICY
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready);
extern "C" int32_t nova_memory_budget_max_live_engines(int64_t total_ram_mb, int32_t memory_class_mb, int32_t is_low_ram_device, int32_t memory_pressure);
extern "C" int32_t nova_engine_can_evict(int32_t is_normal_mode, int32_t is_active);
extern "C" int32_t nova_pip_can_enter(int32_t is_normal_mode, int32_t media_playing);
extern "C" int32_t nova_handoff_next_is_safe(int32_t previous_was_get, int32_t method_is_get, int32_t is_main_frame, int32_t is_redirect);
#else
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready) __attribute__((weak));
extern "C" int32_t nova_memory_budget_max_live_engines(int64_t total_ram_mb, int32_t memory_class_mb, int32_t is_low_ram_device, int32_t memory_pressure) __attribute__((weak));
extern "C" int32_t nova_engine_can_evict(int32_t is_normal_mode, int32_t is_active) __attribute__((weak));
extern "C" int32_t nova_pip_can_enter(int32_t is_normal_mode, int32_t media_playing) __attribute__((weak));
extern "C" int32_t nova_handoff_next_is_safe(int32_t previous_was_get, int32_t method_is_get, int32_t is_main_frame, int32_t is_redirect) __attribute__((weak));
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
    return static_cast<jint>(nova_guest_tor_may_navigate(static_cast<int32_t>(control_ready != 0)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeMaxLiveEngines(
    JNIEnv *, jclass, jlong total_ram_mb, jint memory_class_mb,
    jboolean is_low_ram_device, jboolean memory_pressure) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_memory_budget_max_live_engines == nullptr) return -1;
#endif
    return static_cast<jint>(nova_memory_budget_max_live_engines(
        static_cast<int64_t>(total_ram_mb), static_cast<int32_t>(memory_class_mb),
        static_cast<int32_t>(is_low_ram_device != JNI_FALSE),
        static_cast<int32_t>(memory_pressure != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEvict(
    JNIEnv *, jclass, jboolean is_normal_mode, jboolean is_active) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_engine_can_evict == nullptr) return -1;
#endif
    return static_cast<jint>(nova_engine_can_evict(
        static_cast<int32_t>(is_normal_mode != JNI_FALSE),
        static_cast<int32_t>(is_active != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEnterPip(
    JNIEnv *, jclass, jboolean is_normal_mode, jboolean media_playing) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_pip_can_enter == nullptr) return -1;
#endif
    return static_cast<jint>(nova_pip_can_enter(
        static_cast<int32_t>(is_normal_mode != JNI_FALSE),
        static_cast<int32_t>(media_playing != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeNextHandoffSafe(
    JNIEnv *, jclass, jboolean previous_was_get, jboolean method_is_get,
    jboolean is_main_frame, jboolean is_redirect) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_handoff_next_is_safe == nullptr) return -1;
#endif
    return static_cast<jint>(nova_handoff_next_is_safe(
        static_cast<int32_t>(previous_was_get != JNI_FALSE),
        static_cast<int32_t>(method_is_get != JNI_FALSE),
        static_cast<int32_t>(is_main_frame != JNI_FALSE),
        static_cast<int32_t>(is_redirect != JNI_FALSE)));
}
