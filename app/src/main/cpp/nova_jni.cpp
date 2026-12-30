#include <jni.h>
#include <cstdint>
#include <dlfcn.h>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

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
    using GuestTorPolicyFn = int32_t (*)(int32_t);
    // Blood is a DT_NEEDED dependency only on supported packaged ABIs.
    // Resolve it dynamically so unsupported ABIs never carry an undefined symbol.
    auto policy = reinterpret_cast<GuestTorPolicyFn>(
        dlsym(RTLD_DEFAULT, "nova_guest_tor_may_navigate"));
    if (policy == nullptr) return -1;
    return static_cast<jint>(
        policy(static_cast<int32_t>(control_ready != 0)));
}
