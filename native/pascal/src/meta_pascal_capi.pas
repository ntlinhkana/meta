unit meta_pascal_capi;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

procedure meta_pascal_init; cdecl;
function meta_pascal_engine_info: PAnsiChar; cdecl;
function meta_pascal_version(out_utf8: PByte; out_cap: LongInt): LongInt; cdecl;

procedure meta_pascal_sha256(data: PByte; len: LongInt; out32: PByte); cdecl;

function meta_pascal_solve_pow_chunk(
  challenge: PByte;
  challenge_len: LongInt;
  difficulty: LongInt;
  start_nonce: Int64;
  max_iterations: LongInt
): Int64; cdecl;

function meta_pascal_fuzzy_load(
  ids: PLongInt;
  types: PByte;
  counts: PLongInt;
  name_offsets: PLongInt;
  tag_count: LongInt;
  name_bytes: PByte;
  name_bytes_len: LongInt
): LongInt; cdecl;

procedure meta_pascal_fuzzy_clear; cdecl;
function meta_pascal_fuzzy_count: LongInt; cdecl;

function meta_pascal_fuzzy_search(
  query_utf8: PByte;
  query_len: LongInt;
  type_filter: LongInt;
  min_count: LongInt;
  limit: LongInt;
  out_ids: PLongInt
): LongInt; cdecl;

function meta_pascal_fuzzy_search_with_scores(
  query_utf8: PByte;
  query_len: LongInt;
  type_filter: LongInt;
  min_count: LongInt;
  limit: LongInt;
  out_ids: PLongInt;
  out_scores: PLongInt
): LongInt; cdecl;

function meta_pascal_gallery_load(
  corpus_id: LongInt;
  ids: PLongInt;
  scores: PLongInt;
  offsets: PLongInt;
  item_count: LongInt;
  utf8_bytes: PByte;
  utf8_bytes_len: LongInt
): LongInt; cdecl;

function meta_pascal_gallery_search(
  corpus_id: LongInt;
  query_utf8: PByte;
  query_len: LongInt;
  limit: LongInt;
  out_ids: PLongInt
): LongInt; cdecl;

procedure meta_pascal_gallery_clear(corpus_id: LongInt); cdecl;

function meta_pascal_list_download_root_dirs(
  root_path_utf8: PByte;
  root_path_len: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl;

function meta_pascal_scan_gallery_dirs_batch(
  paths_concat_utf8: PByte;
  paths_bytes_len: LongInt;
  path_offsets: PLongInt;
  batch_count: LongInt;
  probe_headers: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl;

procedure meta_pascal_scan_free(buf: Pointer); cdecl;

function meta_pascal_probe_image_file(
  path_utf8: PByte;
  path_len: LongInt;
  verify_tail: LongInt;
  out4_i32: PLongInt;
  out_file_size: PInt64
): LongInt; cdecl;

function meta_pascal_probe_image_buffer(
  buf: PByte;
  buf_len: LongInt;
  out4_i32: PLongInt
): LongInt; cdecl;

function meta_pascal_crop_analyze_rgba8888(
  pixels: PByte;
  width: LongInt;
  height: LongInt;
  stride: LongInt;
  bitmap_format: LongInt;
  alpha_flags: LongInt;
  out10_i32: PLongInt
): LongInt; cdecl;

function meta_pascal_lz4_compress_bound(input_size: LongInt): LongInt; cdecl;

function meta_pascal_lz4_set_preset_dict(
  dict: PByte;
  dict_len: LongInt
): LongInt; cdecl;

function meta_pascal_lz4_compress(
  src: PByte;
  src_len: LongInt;
  dst: PByte;
  dst_cap: LongInt;
  use_dict: LongInt
): LongInt; cdecl;

function meta_pascal_lz4_decompress(
  src: PByte;
  src_len: LongInt;
  dst: PByte;
  dst_cap: LongInt;
  use_dict: LongInt
): LongInt; cdecl;

function meta_pascal_similarity_query(
  corpus_id: LongInt;
  anchor_gallery_id: LongInt;
  fields_concat_utf8: PByte;
  fields_bytes_len: LongInt;
  field_offsets: PLongInt;
  max_series: LongInt;
  out_series_ids: PLongInt;
  out_series_count: PLongInt;
  max_similar: LongInt;
  out_similar_ids: PLongInt;
  out_similar_count: PLongInt
): LongInt; cdecl;

function meta_pascal_library_stats_entity_top(
  corpus_id: LongInt;
  field_idx: LongInt;
  top_k: LongInt;
  merge_name_swaps: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl;

procedure meta_pascal_library_stats_free(buf: Pointer); cdecl;

implementation

uses
  meta_sha256,
  meta_pow,
  meta_fuzzy_core,
  meta_fuzzy_tags,
  meta_fuzzy_galleries,
  meta_local_scanner,
  meta_img_probe,
  meta_image_crop,
  meta_lz4,
  meta_similarity,
  meta_library_stats;

{$ifdef DARWIN}
const
  C_SYM_PREFIX = '_';
{$else}
const
  C_SYM_PREFIX = '';
{$endif}

const
  ENGINE_INFO_STR: PAnsiChar = 'FPC 3.2.4 (aarch64-ios, static C-ABI v2)';
  ENGINE_INFO_LEN = 40;

procedure meta_pascal_init; cdecl; public name C_SYM_PREFIX + 'meta_pascal_init';
begin
  MetaFuzzyCoreEnsureLuts;
  MetaGalleryEnsureInitialized;
end;

function meta_pascal_engine_info: PAnsiChar; cdecl; public name C_SYM_PREFIX + 'meta_pascal_engine_info';
begin
  Result := ENGINE_INFO_STR;
end;

function meta_pascal_version(out_utf8: PByte; out_cap: LongInt): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_version';
var
  CopyLen, I: LongInt;
begin
  if (out_utf8 = nil) or (out_cap <= 0) then
    Exit(ENGINE_INFO_LEN);
  CopyLen := ENGINE_INFO_LEN;
  if CopyLen > out_cap then
    CopyLen := out_cap;
  for I := 0 to CopyLen - 1 do
    out_utf8[I] := Byte(ENGINE_INFO_STR[I]);
  Result := CopyLen;
end;

procedure meta_pascal_sha256(data: PByte; len: LongInt; out32: PByte); cdecl; public name C_SYM_PREFIX + 'meta_pascal_sha256';
type
  PSha256Digest = ^TSha256Digest;
var
  Dummy: Byte;
begin
  if (out32 = nil) or (len < 0) then
    Exit;
  if (data = nil) or (len = 0) then
  begin
    Dummy := 0;
    Sha256Compute(@Dummy, 0, PSha256Digest(out32)^);
  end
  else
    Sha256Compute(data, SizeInt(len), PSha256Digest(out32)^);
end;

function meta_pascal_solve_pow_chunk(
  challenge: PByte;
  challenge_len: LongInt;
  difficulty: LongInt;
  start_nonce: Int64;
  max_iterations: LongInt
): Int64; cdecl; public name C_SYM_PREFIX + 'meta_pascal_solve_pow_chunk';
begin
  Result := MetaSolvePowChunk(challenge, challenge_len, difficulty, start_nonce, max_iterations);
end;

function meta_pascal_fuzzy_load(
  ids: PLongInt;
  types: PByte;
  counts: PLongInt;
  name_offsets: PLongInt;
  tag_count: LongInt;
  name_bytes: PByte;
  name_bytes_len: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_load';
begin
  Result := MetaFuzzyLoad(ids, types, counts, name_offsets, tag_count, name_bytes, name_bytes_len);
end;

procedure meta_pascal_fuzzy_clear; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_clear';
begin
  MetaFuzzyClear;
end;

function meta_pascal_fuzzy_count: LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_count';
begin
  Result := MetaFuzzyCount;
end;

function meta_pascal_fuzzy_search(
  query_utf8: PByte;
  query_len: LongInt;
  type_filter: LongInt;
  min_count: LongInt;
  limit: LongInt;
  out_ids: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_search';
begin
  Result := MetaFuzzySearch(query_utf8, query_len, type_filter, min_count, limit, out_ids);
end;

function meta_pascal_fuzzy_search_with_scores(
  query_utf8: PByte;
  query_len: LongInt;
  type_filter: LongInt;
  min_count: LongInt;
  limit: LongInt;
  out_ids: PLongInt;
  out_scores: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_search_with_scores';
begin
  Result := MetaFuzzySearchScored(query_utf8, query_len, type_filter, min_count, limit, out_ids, out_scores);
end;

function meta_pascal_gallery_load(
  corpus_id: LongInt;
  ids: PLongInt;
  scores: PLongInt;
  offsets: PLongInt;
  item_count: LongInt;
  utf8_bytes: PByte;
  utf8_bytes_len: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_load';
begin
  Result := MetaGalleryLoadCorpus(corpus_id, ids, scores, offsets, item_count, utf8_bytes, utf8_bytes_len);
end;

function meta_pascal_gallery_search(
  corpus_id: LongInt;
  query_utf8: PByte;
  query_len: LongInt;
  limit: LongInt;
  out_ids: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_search';
begin
  Result := MetaGallerySearchCorpus(corpus_id, query_utf8, query_len, limit, out_ids);
end;

procedure meta_pascal_gallery_clear(corpus_id: LongInt); cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_clear';
begin
  MetaGalleryClearCorpus(corpus_id);
end;

function meta_pascal_list_download_root_dirs(
  root_path_utf8: PByte;
  root_path_len: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_list_download_root_dirs';
var
  Buf: TMetaScanBuffer;
begin
  if (out_buf = nil) or (out_len = nil) then
    Exit(0);
  out_buf^ := nil;
  out_len^ := 0;
  Buf.Data := nil;
  Buf.Len := 0;
  Buf.Cap := 0;
  if not MetaListDownloadRootDirs(root_path_utf8, root_path_len, Buf) then
  begin
    MetaScanBufFree(Buf);
    Exit(0);
  end;
  out_buf^ := Buf.Data;
  out_len^ := Buf.Len;
  Result := 1;
end;

function meta_pascal_scan_gallery_dirs_batch(
  paths_concat_utf8: PByte;
  paths_bytes_len: LongInt;
  path_offsets: PLongInt;
  batch_count: LongInt;
  probe_headers: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_scan_gallery_dirs_batch';
var
  Buf: TMetaScanBuffer;
begin
  if (out_buf = nil) or (out_len = nil) then
    Exit(0);
  out_buf^ := nil;
  out_len^ := 0;
  Buf.Data := nil;
  Buf.Len := 0;
  Buf.Cap := 0;
  if not MetaScanGalleryDirsBatch(
    paths_concat_utf8,
    paths_bytes_len,
    path_offsets,
    batch_count,
    probe_headers <> 0,
    Buf
  ) then
  begin
    MetaScanBufFree(Buf);
    Exit(0);
  end;
  out_buf^ := Buf.Data;
  out_len^ := Buf.Len;
  Result := 1;
end;

procedure meta_pascal_scan_free(buf: Pointer); cdecl; public name C_SYM_PREFIX + 'meta_pascal_scan_free';
begin
  MetaScanFree(buf);
end;

function meta_pascal_probe_image_file(
  path_utf8: PByte;
  path_len: LongInt;
  verify_tail: LongInt;
  out4_i32: PLongInt;
  out_file_size: PInt64
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_probe_image_file';
var
  Info: TMetaImageProbeInfo;
begin
  if (path_utf8 = nil) or (path_len <= 0) or (out4_i32 = nil) then
    Exit(0);
  if not MetaProbeImagePath(path_utf8, path_len, verify_tail <> 0, Info) then
    Exit(0);
  out4_i32[0] := Info.Format;
  out4_i32[1] := Info.Width;
  out4_i32[2] := Info.Height;
  out4_i32[3] := Info.Flags;
  if out_file_size <> nil then
    out_file_size^ := Info.FileSize;
  Result := 1;
end;

function meta_pascal_probe_image_buffer(
  buf: PByte;
  buf_len: LongInt;
  out4_i32: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_probe_image_buffer';
var
  Info: TMetaImageProbeInfo;
begin
  if (buf = nil) or (buf_len <= 0) or (out4_i32 = nil) then
    Exit(0);
  if not MetaProbeImageBuffer(buf, buf_len, Info) then
    Exit(0);
  out4_i32[0] := Info.Format;
  out4_i32[1] := Info.Width;
  out4_i32[2] := Info.Height;
  out4_i32[3] := Info.Flags;
  Result := 1;
end;

function meta_pascal_crop_analyze_rgba8888(
  pixels: PByte;
  width: LongInt;
  height: LongInt;
  stride: LongInt;
  bitmap_format: LongInt;
  alpha_flags: LongInt;
  out10_i32: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_crop_analyze_rgba8888';
var
  Res: TMetaCropResult;
begin
  if (pixels = nil) or (out10_i32 = nil) then
    Exit(0);
  if not MetaAnalyzePixelBufferCropEx(pixels, width, height, stride, bitmap_format, alpha_flags, Res) then
    Exit(0);
  out10_i32[0] := Res.Left10k;
  out10_i32[1] := Res.Top10k;
  out10_i32[2] := Res.Right10k;
  out10_i32[3] := Res.Bottom10k;
  out10_i32[4] := Res.GutterX10k;
  out10_i32[5] := Res.BgArgb;
  out10_i32[6] := Res.Flags;
  out10_i32[7] := Res.RetainedAreaPct;
  out10_i32[8] := Res.BlackPoint;
  out10_i32[9] := Res.WhitePoint;
  Result := 1;
end;

function meta_pascal_lz4_compress_bound(input_size: LongInt): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_lz4_compress_bound';
begin
  Result := MetaLz4CompressBound(input_size);
end;

function meta_pascal_lz4_set_preset_dict(
  dict: PByte;
  dict_len: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_lz4_set_preset_dict';
begin
  if (dict = nil) or (dict_len <= 0) then
  begin
    MetaLz4ClearPresetDict;
    Exit(1);
  end;
  if MetaLz4SetPresetDict(dict, dict_len) then
    Result := 1
  else
    Result := 0;
end;

function meta_pascal_lz4_compress(
  src: PByte;
  src_len: LongInt;
  dst: PByte;
  dst_cap: LongInt;
  use_dict: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_lz4_compress';
begin
  if use_dict <> 0 then
    Result := MetaLz4CompressWithDict(src, src_len, dst, dst_cap)
  else
    Result := MetaLz4Compress(src, src_len, dst, dst_cap);
end;

function meta_pascal_lz4_decompress(
  src: PByte;
  src_len: LongInt;
  dst: PByte;
  dst_cap: LongInt;
  use_dict: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_lz4_decompress';
begin
  if use_dict <> 0 then
    Result := MetaLz4DecompressWithDict(src, src_len, dst, dst_cap)
  else
    Result := MetaLz4Decompress(src, src_len, dst, dst_cap);
end;

function meta_pascal_similarity_query(
  corpus_id: LongInt;
  anchor_gallery_id: LongInt;
  fields_concat_utf8: PByte;
  fields_bytes_len: LongInt;
  field_offsets: PLongInt;
  max_series: LongInt;
  out_series_ids: PLongInt;
  out_series_count: PLongInt;
  max_similar: LongInt;
  out_similar_ids: PLongInt;
  out_similar_count: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_similarity_query';
var
  SeriesCount, SimilarCount: LongInt;
begin
  SeriesCount := 0;
  SimilarCount := 0;
  if not MetaRecommendSimilarInCorpus(
    corpus_id,
    anchor_gallery_id,
    fields_concat_utf8,
    fields_bytes_len,
    field_offsets,
    max_series,
    out_series_ids,
    SeriesCount,
    max_similar,
    out_similar_ids,
    SimilarCount
  ) then
  begin
    if out_series_count <> nil then
      out_series_count^ := 0;
    if out_similar_count <> nil then
      out_similar_count^ := 0;
    Exit(0);
  end;
  if out_series_count <> nil then
    out_series_count^ := SeriesCount;
  if out_similar_count <> nil then
    out_similar_count^ := SimilarCount;
  Result := 1;
end;

function meta_pascal_library_stats_entity_top(
  corpus_id: LongInt;
  field_idx: LongInt;
  top_k: LongInt;
  merge_name_swaps: LongInt;
  out_buf: PPointer;
  out_len: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_library_stats_entity_top';
var
  Buf: TMetaStatsBuffer;
begin
  if (out_buf = nil) or (out_len = nil) then
    Exit(0);
  out_buf^ := nil;
  out_len^ := 0;
  Buf.Data := nil;
  Buf.Len := 0;
  Buf.Cap := 0;
  if not MetaComputeCorpusEntityHistogram(
    corpus_id,
    field_idx,
    top_k,
    merge_name_swaps <> 0,
    Buf
  ) then
  begin
    MetaStatsBufFree(Buf);
    Exit(0);
  end;
  out_buf^ := Buf.Data;
  out_len^ := Buf.Len;
  Result := 1;
end;

procedure meta_pascal_library_stats_free(buf: Pointer); cdecl; public name C_SYM_PREFIX + 'meta_pascal_library_stats_free';
var
  TempBuf: TMetaStatsBuffer;
begin
  if buf = nil then
    Exit;
  TempBuf.Data := PByte(buf);
  TempBuf.Len := 0;
  TempBuf.Cap := 0;
  MetaStatsBufFree(TempBuf);
end;

end.
