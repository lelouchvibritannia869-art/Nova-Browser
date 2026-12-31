#include <jni.h>
#include <cstdint>
#include <dlfcn.h>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

static void *blood_policy_library() {
    // Resolve the optional library beside libnova_jni.so. Android linker
    // namespaces may reject a bare soname even when the APK contains it.
    static void *library = []() -> void * {
        Dl_info info{};
        if (dladdr(reinterpret_cast<void *>(&blood_policy_library), &info) == 0 ||
            info.dli_fname == nullptr) {
            return nullptr;
        }
        std::string path(info.dli_fname);
        const auto separator = path.find_last_of('/');
        if (separator == std::string::npos) return nullptr;
        path.replace(separator + 1, std::string::npos, "libnova_policy.so");
        return dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    }();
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
Java_com_nova_browser_engine_BloodPolicyNative_nativeGuestTorMayNavigate(JNIEnv *, jclass, jint control_ready) {
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_guest_tor_may_navigate");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(control_ready != 0)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeGuestTorRequestMayProceed(
    JNIEnv *, jclass, jboolean guest, jboolean tor_ready, jboolean tor_bound, jint socks_port, jboolean tor_lost) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_guest_tor_request_may_proceed");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(guest != JNI_FALSE), static_cast<int32_t>(tor_ready != JNI_FALSE),
        static_cast<int32_t>(tor_bound != JNI_FALSE), static_cast<int32_t>(socks_port), static_cast<int32_t>(tor_lost != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeMaxLiveEngines(
    JNIEnv *, jclass, jlong total_ram_mb, jint memory_class_mb, jboolean is_low_ram_device, jboolean memory_pressure) {
    using Fn = int32_t (*)(int64_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_memory_budget_max_live_engines");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int64_t>(total_ram_mb), static_cast<int32_t>(memory_class_mb),
        static_cast<int32_t>(is_low_ram_device != JNI_FALSE), static_cast<int32_t>(memory_pressure != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEvict(JNIEnv *, jclass, jboolean is_normal_mode, jboolean is_active) {
    using Fn = int32_t (*)(int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_engine_can_evict");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(is_normal_mode != JNI_FALSE), static_cast<int32_t>(is_active != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEnterPip(JNIEnv *, jclass, jboolean is_normal_mode, jboolean media_playing) {
    using Fn = int32_t (*)(int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_pip_can_enter");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(is_normal_mode != JNI_FALSE), static_cast<int32_t>(media_playing != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeNextHandoffSafe(
    JNIEnv *, jclass, jboolean previous_was_get, jboolean method_is_get, jboolean is_main_frame, jboolean is_redirect) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_handoff_next_is_safe");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(previous_was_get != JNI_FALSE), static_cast<int32_t>(method_is_get != JNI_FALSE),
        static_cast<int32_t>(is_main_frame != JNI_FALSE), static_cast<int32_t>(is_redirect != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeSplitViewCanEnter(
    JNIEnv *, jclass, jint live_engine_limit, jboolean primary_is_normal, jboolean secondary_is_normal, jboolean tabs_are_distinct) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_split_view_can_enter");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(live_engine_limit), static_cast<int32_t>(primary_is_normal != JNI_FALSE),
        static_cast<int32_t>(secondary_is_normal != JNI_FALSE), static_cast<int32_t>(tabs_are_distinct != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeOfflineSnapshotStatusAllowed(JNIEnv *, jclass, jint status_code) {
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_offline_snapshot_is_successful_resource_status");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(status_code)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeOfflineSnapshotReturnsBody(JNIEnv *, jclass, jboolean is_get) {
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_offline_snapshot_should_return_response_body");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(is_get != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativePreferredEngine(JNIEnv *, jclass, jint mode) {
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_engine_selection_preferred_engine");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(mode)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeAgentPermissionDecision(
    JNIEnv *, jclass, jboolean is_active_tab, jboolean is_same_engine, jboolean is_private_or_guest,
    jboolean requires_confirmation, jboolean confirm_every_action, jboolean is_replan_observation) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_ai_agent_permission_decision");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(is_active_tab != JNI_FALSE), static_cast<int32_t>(is_same_engine != JNI_FALSE),
        static_cast<int32_t>(is_private_or_guest != JNI_FALSE), static_cast<int32_t>(requires_confirmation != JNI_FALSE),
        static_cast<int32_t>(confirm_every_action != JNI_FALSE), static_cast<int32_t>(is_replan_observation != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeAgentCanStartTask(
    JNIEnv *, jclass, jboolean instruction_is_non_blank, jint instruction_length, jboolean context_is_valid,
    jboolean page_context_present, jint page_context_length) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_ai_agent_can_start_task");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(instruction_is_non_blank != JNI_FALSE), static_cast<int32_t>(instruction_length),
        static_cast<int32_t>(context_is_valid != JNI_FALSE), static_cast<int32_t>(page_context_present != JNI_FALSE),
        static_cast<int32_t>(page_context_length)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeDataSaverShouldBlock(JNIEnv *, jclass, jint resource_type_code) {
    using Fn = int32_t (*)(int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_data_saver_should_block");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(resource_type_code)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeFindInPageShouldStartNewSearch(
    JNIEnv *, jclass, jboolean query_changed, jboolean is_new_search, jboolean needs_restart) {
    using Fn = int32_t (*)(int32_t, int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_find_in_page_should_start_new_search");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(query_changed != JNI_FALSE),
        static_cast<int32_t>(is_new_search != JNI_FALSE), static_cast<int32_t>(needs_restart != JNI_FALSE)));
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCefriumLoadStartAction(
    JNIEnv *, jclass, jint start_kind, jboolean has_seen_document_url) {
    using Fn = int32_t (*)(int32_t, int32_t);
    const auto fn = resolve_blood_policy<Fn>("nova_cefrium_load_start_action");
    if (fn == nullptr) return -1;
    return static_cast<jint>(fn(static_cast<int32_t>(start_kind),
        static_cast<int32_t>(has_seen_document_url != JNI_FALSE)));
}
