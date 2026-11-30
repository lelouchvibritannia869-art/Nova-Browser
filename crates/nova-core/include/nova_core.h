#ifndef NOVA_CORE_H
#define NOVA_CORE_H
#ifdef __cplusplus
extern "C" {
#endif
char *nova_core_version(void);
char *nova_resolve_navigation(const char *input);
void nova_string_free(char *value);
#ifdef __cplusplus
}
#endif
#endif
