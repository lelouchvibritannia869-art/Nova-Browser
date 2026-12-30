#include <jni.h>
#include <cstdint>
#include <string>

extern "C" char *nova_resolve_navigation(const char *input);
extern "C" void nova_string_free(char *value);

#ifdef NOVA_HAS_BLOOD_POLICY
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready);
extern "C" int32_t nova_guest_tor_request_may_proceed(int32_t guest, int32_t tor_ready, int32_t tor_bound, int32_t socks_port, int32_t tor_lost);
extern "C" int32_t nova_memory_budget_max_live_engines(int64_t total_ram_mb, int32_t memory_class_mb, int32_t is_low_ram_device, int32_t memory_pressure);
extern "C" int32_t nova_engine_can_evict(int32_t is_normal_mode, int32_t is_active);
extern "C" int32_t nova_pip_can_enter(int32_t is_normal_mode, int32_t media_playing);
extern "C" int32_t nova_handoff_next_is_safe(int32_t previous_was_get, int32_t method_is_get, int32_t is_main_frame, int32_t is_redirect);
extern "C" int32_t nova_split_view_can_enter(int32_t live_engine_limit, int32_t primary_is_normal, int32_t secondary_is_normal, int32_t tabs_are_distinct);
extern "C" int32_t nova_offline_snapshot_is_successful_resource_status(int32_t status_code);
extern "C" int32_t nova_offline_snapshot_should_return_response_body(int32_t is_get);
extern "C" int32_t nova_engine_selection_preferred_engine(int32_t mode);
extern "C" int32_t nova_ai_agent_permission_decision(int32_t is_active_tab, int32_t is_same_engine, int32_t is_private_or_guest, int32_t requires_confirmation, int32_t confirm_every_action, int32_t is_replan_observation);
extern "C" int32_t nova_ai_agent_can_start_task(int32_t instruction_is_non_blank, int32_t instruction_length, int32_t context_is_valid, int32_t page_context_present, int32_t page_context_length);
#else
extern "C" int32_t nova_guest_tor_may_navigate(int32_t control_ready) __attribute__((weak));
extern "C" int32_t nova_guest_tor_request_may_proceed(int32_t guest, int32_t tor_ready, int32_t tor_bound, int32_t socks_port, int32_t tor_lost) __attribute__((weak));
extern "C" int32_t nova_memory_budget_max_live_engines(int64_t total_ram_mb, int32_t memory_class_mb, int32_t is_low_ram_device, int32_t memory_pressure) __attribute__((weak));
extern "C" int32_t nova_engine_can_evict(int32_t is_normal_mode, int32_t is_active) __attribute__((weak));
extern "C" int32_t nova_pip_can_enter(int32_t is_normal_mode, int32_t media_playing) __attribute__((weak));
extern "C" int32_t nova_handoff_next_is_safe(int32_t previous_was_get, int32_t method_is_get, int32_t is_main_frame, int32_t is_redirect) __attribute__((weak));
extern "C" int32_t nova_split_view_can_enter(int32_t live_engine_limit, int32_t primary_is_normal, int32_t secondary_is_normal, int32_t tabs_are_distinct) __attribute__((weak));
extern "C" int32_t nova_offline_snapshot_is_successful_resource_status(int32_t status_code) __attribute__((weak));
extern "C" int32_t nova_offline_snapshot_should_return_response_body(int32_t is_get) __attribute__((weak));
extern "C" int32_t nova_engine_selection_preferred_engine(int32_t mode) __attribute__((weak));
extern "C" int32_t nova_ai_agent_permission_decision(int32_t is_active_tab, int32_t is_same_engine, int32_t is_private_or_guest, int32_t requires_confirmation, int32_t confirm_every_action, int32_t is_replan_observation) __attribute__((weak));
extern "C" int32_t nova_ai_agent_can_start_task(int32_t instruction_is_non_blank, int32_t instruction_length, int32_t context_is_valid, int32_t page_context_present, int32_t page_context_length) __attribute__((weak));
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
Java_com_nova_browser_engine_BloodPolicyNative_nativeGuestTorMayNavigate(JNIEnv *, jclass, jint control_ready) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_guest_tor_may_navigate == nullptr) return -1;
#endif
    return static_cast<jint>(nova_guest_tor_may_navigate(static_cast<int32_t>(control_ready != 0)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeGuestTorRequestMayProceed(
    JNIEnv *, jclass, jboolean guest, jboolean tor_ready, jboolean tor_bound, jint socks_port, jboolean tor_lost) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_guest_tor_request_may_proceed == nullptr) return -1;
#endif
    return static_cast<jint>(nova_guest_tor_request_may_proceed(
        static_cast<int32_t>(guest != JNI_FALSE), static_cast<int32_t>(tor_ready != JNI_FALSE),
        static_cast<int32_t>(tor_bound != JNI_FALSE), static_cast<int32_t>(socks_port),
        static_cast<int32_t>(tor_lost != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeMaxLiveEngines(
    JNIEnv *, jclass, jlong total_ram_mb, jint memory_class_mb, jboolean is_low_ram_device, jboolean memory_pressure) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_memory_budget_max_live_engines == nullptr) return -1;
#endif
    return static_cast<jint>(nova_memory_budget_max_live_engines(
        static_cast<int64_t>(total_ram_mb), static_cast<int32_t>(memory_class_mb),
        static_cast<int32_t>(is_low_ram_device != JNI_FALSE), static_cast<int32_t>(memory_pressure != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEvict(JNIEnv *, jclass, jboolean is_normal_mode, jboolean is_active) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_engine_can_evict == nullptr) return -1;
#endif
    return static_cast<jint>(nova_engine_can_evict(
        static_cast<int32_t>(is_normal_mode != JNI_FALSE), static_cast<int32_t>(is_active != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeCanEnterPip(JNIEnv *, jclass, jboolean is_normal_mode, jboolean media_playing) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_pip_can_enter == nullptr) return -1;
#endif
    return static_cast<jint>(nova_pip_can_enter(
        static_cast<int32_t>(is_normal_mode != JNI_FALSE), static_cast<int32_t>(media_playing != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeNextHandoffSafe(
    JNIEnv *, jclass, jboolean previous_was_get, jboolean method_is_get, jboolean is_main_frame, jboolean is_redirect) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_handoff_next_is_safe == nullptr) return -1;
#endif
    return static_cast<jint>(nova_handoff_next_is_safe(
        static_cast<int32_t>(previous_was_get != JNI_FALSE), static_cast<int32_t>(method_is_get != JNI_FALSE),
        static_cast<int32_t>(is_main_frame != JNI_FALSE), static_cast<int32_t>(is_redirect != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeSplitViewCanEnter(
    JNIEnv *, jclass, jint live_engine_limit, jboolean primary_is_normal, jboolean secondary_is_normal, jboolean tabs_are_distinct) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_split_view_can_enter == nullptr) return -1;
#endif
    return static_cast<jint>(nova_split_view_can_enter(
        static_cast<int32_t>(live_engine_limit), static_cast<int32_t>(primary_is_normal != JNI_FALSE),
        static_cast<int32_t>(secondary_is_normal != JNI_FALSE), static_cast<int32_t>(tabs_are_distinct != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeOfflineSnapshotStatusAllowed(JNIEnv *, jclass, jint status_code) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_offline_snapshot_is_successful_resource_status == nullptr) return -1;
#endif
    return static_cast<jint>(nova_offline_snapshot_is_successful_resource_status(static_cast<int32_t>(status_code)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeOfflineSnapshotReturnsBody(JNIEnv *, jclass, jboolean is_get) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_offline_snapshot_should_return_response_body == nullptr) return -1;
#endif
    return static_cast<jint>(nova_offline_snapshot_should_return_response_body(static_cast<int32_t>(is_get != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativePreferredEngine(JNIEnv *, jclass, jint mode) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_engine_selection_preferred_engine == nullptr) return -1;
#endif
    return static_cast<jint>(nova_engine_selection_preferred_engine(static_cast<int32_t>(mode)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeAgentPermissionDecision(
    JNIEnv *, jclass, jboolean is_active_tab, jboolean is_same_engine, jboolean is_private_or_guest,
    jboolean requires_confirmation, jboolean confirm_every_action, jboolean is_replan_observation) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_ai_agent_permission_decision == nullptr) return -1;
#endif
    return static_cast<jint>(nova_ai_agent_permission_decision(
        static_cast<int32_t>(is_active_tab != JNI_FALSE), static_cast<int32_t>(is_same_engine != JNI_FALSE),
        static_cast<int32_t>(is_private_or_guest != JNI_FALSE), static_cast<int32_t>(requires_confirmation != JNI_FALSE),
        static_cast<int32_t>(confirm_every_action != JNI_FALSE), static_cast<int32_t>(is_replan_observation != JNI_FALSE)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_browser_engine_BloodPolicyNative_nativeAgentCanStartTask(
    JNIEnv *, jclass, jboolean instruction_is_non_blank, jint instruction_length, jboolean context_is_valid,
    jboolean page_context_present, jint page_context_length) {
#ifndef NOVA_HAS_BLOOD_POLICY
    if (nova_ai_agent_can_start_task == nullptr) return -1;
#endif
    return static_cast<jint>(nova_ai_agent_can_start_task(
        static_cast<int32_t>(instruction_is_non_blank != JNI_FALSE), static_cast<int32_t>(instruction_length),
        static_cast<int32_t>(context_is_valid != JNI_FALSE), static_cast<int32_t>(page_context_present != JNI_FALSE),
        static_cast<int32_t>(page_context_length)));
}
