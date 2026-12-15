unit meta_pascal_capi;

{$mode objfpc}{$H+}

interface

uses
  meta_sha256,
  meta_pow,
  meta_fuzzy_tags,
  meta_fuzzy_galleries,
  meta_local_scanner;

{$ifdef DARWIN}
const
  C_SYM_PREFIX = '_';
{$else}
const
  C_SYM_PREFIX = '';
{$endif}

function meta_pascal_engine_info: PAnsiChar; cdecl;
procedure meta_pascal_sha256(Data: PByte; Len: LongInt; Out32: PByte); cdecl;
function meta_pascal_solve_pow_chunk(
  Challenge: PByte;
  ChallengeLen: LongInt;
  Difficulty: LongInt;
  StartNonce: Int64;
  MaxIterations: LongInt
): Int64; cdecl;
function meta_pascal_fuzzy_load(
  Ids: PLongInt;
  Types: PByte;
  Counts: PLongInt;
  NameOffsets: PLongInt;
  TagCount: LongInt;
  NameBytes: PByte;
  NameBytesLen: LongInt
): LongInt; cdecl;
procedure meta_pascal_fuzzy_clear; cdecl;
function meta_pascal_fuzzy_count: LongInt; cdecl;
function meta_pascal_fuzzy_search(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt; cdecl;
function meta_pascal_gallery_load(
  CorpusId: LongInt;
  Ids: PLongInt;
  Scores: PLongInt;
  Offsets: PLongInt;
  ItemCount: LongInt;
  Utf8Bytes: PByte;
  Utf8BytesLen: LongInt
): LongInt; cdecl;
function meta_pascal_gallery_search(
  CorpusId: LongInt;
  QueryUtf8: PByte;
  QueryLen: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt; cdecl;
procedure meta_pascal_gallery_clear(CorpusId: LongInt); cdecl;
function meta_pascal_list_download_root_dirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  OutData: PPointer;
  OutLen: PLongInt
): LongInt; cdecl;
function meta_pascal_scan_gallery_dirs_batch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  OutData: PPointer;
  OutLen: PLongInt
): LongInt; cdecl;
procedure meta_pascal_scan_free(Ptr: Pointer); cdecl;

implementation

const
{$ifdef META_IOS_SIMULATOR}
  META_PASCAL_CAPI_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (aarch64-ios-simulator, static C-ABI v1)';
{$else}
  {$ifdef DARWIN}
  META_PASCAL_CAPI_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (aarch64-ios, static C-ABI v1)';
  {$else}
  META_PASCAL_CAPI_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (' + {$I %FPCTARGETCPU%} + '-' + {$I %FPCTARGETOS%} + ', static C-ABI v1)';
  {$endif}
{$endif}

function meta_pascal_engine_info: PAnsiChar; cdecl; public name C_SYM_PREFIX + 'meta_pascal_engine_info';
begin
  Result := META_PASCAL_CAPI_INFO;
end;

procedure meta_pascal_sha256(Data: PByte; Len: LongInt; Out32: PByte); cdecl; public name C_SYM_PREFIX + 'meta_pascal_sha256';
var
  Digest: TSha256Digest;
  I: LongInt;
begin
  if Out32 = nil then
    Exit;
  if (Data = nil) or (Len <= 0) then
    Sha256Compute(nil, 0, Digest)
  else
    Sha256Compute(Data, SizeInt(Len), Digest);
  for I := 0 to 31 do
    Out32[I] := Digest[I];
end;

function meta_pascal_solve_pow_chunk(
  Challenge: PByte;
  ChallengeLen: LongInt;
  Difficulty: LongInt;
  StartNonce: Int64;
  MaxIterations: LongInt
): Int64; cdecl; public name C_SYM_PREFIX + 'meta_pascal_solve_pow_chunk';
begin
  Result := MetaSolvePowChunk(Challenge, ChallengeLen, Difficulty, StartNonce, MaxIterations);
end;

function meta_pascal_fuzzy_load(
  Ids: PLongInt;
  Types: PByte;
  Counts: PLongInt;
  NameOffsets: PLongInt;
  TagCount: LongInt;
  NameBytes: PByte;
  NameBytesLen: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_load';
begin
  Result := MetaFuzzyLoad(Ids, Types, Counts, NameOffsets, TagCount, NameBytes, NameBytesLen);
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
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_fuzzy_search';
begin
  Result := MetaFuzzySearch(QueryUtf8, QueryLen, TypeFilter, MinCount, Limit, OutIds);
end;

function meta_pascal_gallery_load(
  CorpusId: LongInt;
  Ids: PLongInt;
  Scores: PLongInt;
  Offsets: PLongInt;
  ItemCount: LongInt;
  Utf8Bytes: PByte;
  Utf8BytesLen: LongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_load';
begin
  Result := MetaGalleryLoadCorpus(CorpusId, Ids, Scores, Offsets, ItemCount, Utf8Bytes, Utf8BytesLen);
end;

function meta_pascal_gallery_search(
  CorpusId: LongInt;
  QueryUtf8: PByte;
  QueryLen: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_search';
begin
  Result := MetaGallerySearchCorpus(CorpusId, QueryUtf8, QueryLen, Limit, OutIds);
end;

procedure meta_pascal_gallery_clear(CorpusId: LongInt); cdecl; public name C_SYM_PREFIX + 'meta_pascal_gallery_clear';
begin
  MetaGalleryClearCorpus(CorpusId);
end;

function meta_pascal_list_download_root_dirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  OutData: PPointer;
  OutLen: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_list_download_root_dirs';
var
  Buf: TMetaScanBuffer;
begin
  if (OutData = nil) or (OutLen = nil) then
    Exit(0);
  OutData^ := nil;
  OutLen^ := 0;
  if not MetaListDownloadRootDirs(RootPathUtf8, RootPathLen, Buf) then
    Exit(0);
  OutData^ := Buf.Data;
  OutLen^ := Buf.Len;
  Result := 1;
end;

function meta_pascal_scan_gallery_dirs_batch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  OutData: PPointer;
  OutLen: PLongInt
): LongInt; cdecl; public name C_SYM_PREFIX + 'meta_pascal_scan_gallery_dirs_batch';
var
  Buf: TMetaScanBuffer;
begin
  if (OutData = nil) or (OutLen = nil) then
    Exit(0);
  OutData^ := nil;
  OutLen^ := 0;
  if not MetaScanGalleryDirsBatch(PathsConcatUtf8, PathsBytesLen, PathOffsets, BatchCount, Buf) then
    Exit(0);
  OutData^ := Buf.Data;
  OutLen^ := Buf.Len;
  Result := 1;
end;

procedure meta_pascal_scan_free(Ptr: Pointer); cdecl; public name C_SYM_PREFIX + 'meta_pascal_scan_free';
begin
  MetaScanFree(Ptr);
end;

end.
