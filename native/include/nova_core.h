#ifndef NOVA_CORE_H
#define NOVA_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define NOVA_CORE_ABI_VERSION 1u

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

void nova_string_free(char *value);

#ifdef __cplusplus
}
#endif

#endif /* NOVA_CORE_H */
