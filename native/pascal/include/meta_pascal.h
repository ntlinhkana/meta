#ifndef META_PASCAL_H
#define META_PASCAL_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

void meta_pascal_init(void);
const char* meta_pascal_engine_info(void);
int32_t meta_pascal_version(uint8_t* out_utf8, int32_t out_cap);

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

int32_t meta_pascal_fuzzy_search_with_scores(
    const uint8_t* query_utf8,
    int32_t query_len,
    int32_t type_filter,
    int32_t min_count,
    int32_t limit,
    int32_t* out_ids,
    int32_t* out_scores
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
    uint8_t** out_buf,
    int32_t* out_len
);

int32_t meta_pascal_scan_gallery_dirs_batch(
    const uint8_t* paths_concat_utf8,
    int32_t paths_bytes_len,
    const int32_t* path_offsets,
    int32_t batch_count,
    int32_t probe_headers,
    uint8_t** out_buf,
    int32_t* out_len
);

void meta_pascal_scan_free(uint8_t* buf);

int32_t meta_pascal_probe_image_file(
    const uint8_t* path_utf8,
    int32_t path_len,
    int32_t verify_tail,
    int32_t* out4_i32,
    int64_t* out_file_size
);

int32_t meta_pascal_probe_image_buffer(
    const uint8_t* buf,
    int32_t buf_len,
    int32_t* out4_i32
);

int32_t meta_pascal_crop_analyze_rgba8888(
    const uint8_t* pixels,
    int32_t width,
    int32_t height,
    int32_t stride,
    int32_t bitmap_format,
    int32_t alpha_flags,
    int32_t* out10_i32
);

int32_t meta_pascal_lz4_compress_bound(int32_t input_size);

int32_t meta_pascal_lz4_set_preset_dict(
    const uint8_t* dict,
    int32_t dict_len
);

int32_t meta_pascal_lz4_compress(
    const uint8_t* src,
    int32_t src_len,
    uint8_t* dst,
    int32_t dst_cap,
    int32_t use_dict
);

int32_t meta_pascal_lz4_decompress(
    const uint8_t* src,
    int32_t src_len,
    uint8_t* dst,
    int32_t dst_cap,
    int32_t use_dict
);

int32_t meta_pascal_similarity_query(
    int32_t corpus_id,
    int32_t anchor_gallery_id,
    const uint8_t* fields_concat_utf8,
    int32_t fields_bytes_len,
    const int32_t* field_offsets,
    int32_t max_series,
    int32_t* out_series_ids,
    int32_t* out_series_count,
    int32_t max_similar,
    int32_t* out_similar_ids,
    int32_t* out_similar_count
);

int32_t meta_pascal_library_stats_entity_top(
    int32_t corpus_id,
    int32_t field_idx,
    int32_t top_k,
    int32_t merge_name_swaps,
    uint8_t** out_buf,
    int32_t* out_len
);

void meta_pascal_library_stats_free(uint8_t* buf);

#ifdef __cplusplus
}
#endif

#endif
