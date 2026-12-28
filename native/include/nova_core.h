#ifndef NOVA_CORE_H
#define NOVA_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define NOVA_CORE_ABI_VERSION 2u

/* Returns an allocated UTF-8 version string. Release with nova_string_free. */
char *nova_core_version(void);
uint32_t nova_core_abi_version(void);

/* Length-aware UTF-8 entry points. Inputs are borrowed for the duration of the call. */
char *nova_resolve_navigation_n(const char *input, size_t input_length);
int32_t nova_validate_engine_handoff_n(
    const char *method, size_t method_length,
    const char *raw_url, size_t raw_url_length,
    char **normalized_url, char **reason);

/* NUL-terminated compatibility wrappers. */
char *nova_resolve_navigation(const char *input);

/*
 * Returns 1 when a top-level HTTP GET may be handed to another engine.
 * Returns 0 when blocked. On success, *normalized_url is allocated and
 * *reason is NULL. On failure, *normalized_url is NULL and *reason is an
 * allocated explanation. Both outputs must be released with nova_string_free.
 */
int32_t nova_validate_engine_handoff(
    const char *method,
    const char *raw_url,
    char **normalized_url,
    char **reason);

int32_t nova_guest_tor_route_decision(int32_t guest_mode, int32_t tor_verified, int32_t service_bound, int32_t socks_port);
int32_t nova_guest_tor_should_block(int32_t guest_mode, int32_t tor_ready, int32_t service_bound, int32_t socks_port, int32_t tor_lost);
int32_t nova_guest_tor_relay_admit(int32_t guest_mode, int32_t tor_verified, int32_t service_bound, int32_t relay_running, int32_t socks_port, int32_t has_site_or_pending);
int32_t nova_guest_tor_next_generation(uint64_t current, uint64_t *next);
int32_t nova_guest_tor_generation_matches(uint64_t current, uint64_t candidate);
char *nova_guest_tor_canonical_site_n(const char *site, size_t site_length);
char *nova_guest_tor_canonical_destination_n(const char *host, size_t host_length);
char *nova_guest_tor_isolation_username_n(const char *site, size_t site_length, const char *nonce, size_t nonce_length);

void nova_secure_zero(void *data, size_t length);
void nova_string_free(char *value);

#ifdef __cplusplus
}
#endif

#endif /* NOVA_CORE_H */
