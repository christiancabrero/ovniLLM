#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct whisper_aneforge_context;

static inline struct whisper_aneforge_context * whisper_aneforge_init(const char * /*bundle_dir*/) {
    return nullptr;
}

static inline void whisper_aneforge_encode(
    struct whisper_aneforge_context * /*ctx*/,
    int64_t /*n_mel*/,
    int64_t /*n_len*/,
    const float * /*mel*/,
    float * /*out*/
) {}

static inline void whisper_aneforge_free(struct whisper_aneforge_context * /*ctx*/) {}

#ifdef __cplusplus
}
#endif
