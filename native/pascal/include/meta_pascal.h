#ifndef META_PASCAL_H
#define META_PASCAL_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

const char* meta_pascal_engine_info(void);

void meta_pascal_sha256(const uint8_t* data, int32_t len, uint8_t* out32);

int64_t meta_pascal_solve_pow_chunk(
    const uint8_t* challenge,
    int32_t challenge_len,
    int32_t difficulty,
    int64_t start_nonce,
    int32_t max_iterations
);

int32_t meta_pascal_fuzzy_load(
    const int32_t* ids,
    const uint8_t* types,
    const int32_t* counts,
    const int32_t* name_offsets,
    int32_t tag_count,
    const uint8_t* name_bytes,
    int32_t name_bytes_len
);

void meta_pascal_fuzzy_clear(void);

int32_t meta_pascal_fuzzy_count(void);

int32_t meta_pascal_fuzzy_search(
    const uint8_t* query_utf8,
    int32_t query_len,
    int32_t type_filter,
    int32_t min_count,
    int32_t limit,
    int32_t* out_ids
);

int32_t meta_pascal_gallery_load(
    int32_t corpus_id,
    const int32_t* ids,
    const int32_t* scores,
    const int32_t* offsets,
    int32_t item_count,
    const uint8_t* utf8_bytes,
    int32_t utf8_bytes_len
);

int32_t meta_pascal_gallery_search(
    int32_t corpus_id,
    const uint8_t* query_utf8,
    int32_t query_len,
    int32_t limit,
    int32_t* out_ids
);

void meta_pascal_gallery_clear(int32_t corpus_id);

int32_t meta_pascal_list_download_root_dirs(
    const uint8_t* root_path_utf8,
    int32_t root_path_len,
    uint8_t** out_data,
    int32_t* out_len
);

int32_t meta_pascal_scan_gallery_dirs_batch(
    const uint8_t* paths_concat_utf8,
    int32_t paths_bytes_len,
    const int32_t* path_offsets,
    int32_t batch_count,
    uint8_t** out_data,
    int32_t* out_len
);

void meta_pascal_scan_free(void* ptr);

#ifdef __cplusplus
}
#endif

#endif
