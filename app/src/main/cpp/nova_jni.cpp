#include <jni.h>
#include <cstdint>
#include <dlfcn.h>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

static void *blood_policy_library() {
    // Function-local static initialization is thread-safe. A missing or
    // incompatible optional library leaves the rest of nova_jni usable.
    static void *library = dlopen("libnova_policy.so", RTLD_NOW | RTLD_LOCAL);
    return library;
}

template <typename Function>
static Function resolve_blood_policy(const char *symbol) {
    void *library = blood_policy_library();
    if (library == nullptr) return nullptr;
    return reinterpret_cast<Function>(dlsym(library, symbol));
}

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
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_guest_tor_may_navigate");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(control_ready != 0)));
}
