library meta_pascal;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

uses
  jni_minimal,
  android_bitmap,
  meta_sha256,
  meta_pow,
  meta_fuzzy_core,
  meta_fuzzy_tags,
  meta_fuzzy_galleries,
  meta_similarity,
  meta_library_stats,
  meta_img_probe,
  meta_image_crop,
  meta_lz4,
  meta_local_scanner;

const
{$ifdef CPUAARCH64}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (aarch64-android, ABI v1, 16KB-aligned)';
{$else}
  {$ifdef CPUARM}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (arm-android, ABI v1, ARMv7-VFPv3)';
  {$else}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (' + {$I %FPCTARGETCPU%} + '-' + {$I %FPCTARGETOS%} + ', ABI v1)';
  {$endif}
{$endif}

function JNI_OnLoad(VM: PJavaVM; Reserved: Pointer): jint; cdecl;
begin
  MetaFuzzyCoreEnsureLuts;
  MetaGalleryEnsureInitialized;
  if (VM = nil) and (Reserved = nil) then
    Exit(JNI_VERSION_1_6);
  Result := JNI_VERSION_1_6;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo(
  Env: PJNIEnv;
  Obj: jobject
): jstring; cdecl;
begin
  if Obj = nil then
    Exit(JniNewStringUTF(Env, META_PASCAL_ENGINE_INFO));
  Result := JniNewStringUTF(Env, META_PASCAL_ENGINE_INFO);
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256(
  Env: PJNIEnv;
  Obj: jobject;
  Input: jbyteArray
): jbyteArray; cdecl;
var
  Ctx: TSha256Context;
  Digest: TSha256Digest;
  Chunk: array[0..16383] of Byte;
  TotalLen, Offset, ChunkLen: jsize;
  OutArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  Sha256Init(Ctx);
  if Input <> nil then
  begin
    TotalLen := JniGetArrayLength(Env, Input);
    Offset := 0;
    while Offset < TotalLen do
    begin
      ChunkLen := TotalLen - Offset;
      if ChunkLen > SizeOf(Chunk) then
        ChunkLen := SizeOf(Chunk);
      JniGetByteArrayRegion(Env, Input, Offset, ChunkLen, @Chunk[0]);
      Sha256Update(Ctx, @Chunk[0], ChunkLen);
      Inc(Offset, ChunkLen);
    end;
  end;
  Sha256Final(Ctx, Digest);
  OutArr := JniNewByteArray(Env, 32);
  if OutArr <> nil then
    JniSetByteArrayRegion(Env, OutArr, 0, 32, @Digest[0]);
  Result := OutArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk(
  Env: PJNIEnv;
  Obj: jobject;
  ChallengeUtf8: jbyteArray;
  Difficulty: jint;
  StartNonce: jlong;
  MaxIterations: jint
): jlong; cdecl;
var
  ChallengeBuf: array[0..511] of Byte;
  ChallengeLen: jsize;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(META_POW_NOT_IMPLEMENTED);
  if Difficulty <= 0 then
    Exit(0);
  if ChallengeUtf8 = nil then
    Exit(META_POW_NOT_IMPLEMENTED);
  ChallengeLen := JniGetArrayLength(Env, ChallengeUtf8);
  if (ChallengeLen <= 0) or (ChallengeLen > SizeOf(ChallengeBuf)) then
    Exit(META_POW_NOT_IMPLEMENTED);
  JniGetByteArrayRegion(Env, ChallengeUtf8, 0, ChallengeLen, @ChallengeBuf[0]);
  Result := MetaSolvePowChunk(@ChallengeBuf[0], ChallengeLen, Difficulty, StartNonce, MaxIterations);
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadTagIndex(
  Env: PJNIEnv;
  Obj: jobject;
  Ids: jintArray;
  Types: jbyteArray;
  Counts: jintArray;
  NameOffsets: jintArray;
  NameBytes: jbyteArray
): jint; cdecl;
var
  TagCount, BytesLen: jsize;
  DstIds, DstCounts, DstOffsets: PLongInt;
  DstTypes, DstNameBytes: PByte;
begin
  if (Env = nil) or (Obj = nil) or (Ids = nil) or (Types = nil) or
     (Counts = nil) or (NameOffsets = nil) or (NameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  TagCount := JniGetArrayLength(Env, Ids);
  if (TagCount <= 0) or
     (JniGetArrayLength(Env, Types) <> TagCount) or
     (JniGetArrayLength(Env, Counts) <> TagCount) or
     (JniGetArrayLength(Env, NameOffsets) <> TagCount + 1) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  BytesLen := JniGetArrayLength(Env, NameBytes);
  if BytesLen < 0 then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  if not MetaFuzzyPrepareBuffers(TagCount, BytesLen, DstIds, DstTypes, DstCounts, DstOffsets, DstNameBytes) then
    Exit(0);

  JniGetIntArrayRegion(Env, Ids, 0, TagCount, DstIds);
  JniGetByteArrayRegion(Env, Types, 0, TagCount, DstTypes);
  JniGetIntArrayRegion(Env, Counts, 0, TagCount, DstCounts);
  JniGetIntArrayRegion(Env, NameOffsets, 0, TagCount + 1, DstOffsets);
  if BytesLen > 0 then
    JniGetByteArrayRegion(Env, NameBytes, 0, BytesLen, DstNameBytes);

  Result := MetaFuzzyFinalizeBuffers(TagCount, BytesLen);
end;

procedure Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearTagIndex(
  Env: PJNIEnv;
  Obj: jobject
); cdecl;
begin
  if (Env = nil) and (Obj = nil) then
    Exit;
  MetaFuzzyClear;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetTagIndexCount(
  Env: PJNIEnv;
  Obj: jobject
): jint; cdecl;
begin
  if (Env = nil) and (Obj = nil) then
    Exit(0);
  Result := MetaFuzzyCount;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTags(
  Env: PJNIEnv;
  Obj: jobject;
  QueryUtf8: jbyteArray;
  TypeFilter: jint;
  MinCount: jint;
  Limit: jint
): jintArray; cdecl;
var
  QueryBuf: array[0..META_FUZZY_MAX_QUERY_LEN - 1] of Byte;
  OutIds: array[0..META_FUZZY_MAX_RESULTS - 1] of LongInt;
  QLen, Found: LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  if (QueryUtf8 = nil) or (Limit <= 0) then
    Exit(JniNewIntArray(Env, 0));

  QLen := JniGetArrayLength(Env, QueryUtf8);
  if QLen <= 0 then
    Exit(JniNewIntArray(Env, 0));
  if QLen > META_FUZZY_MAX_QUERY_LEN then
    QLen := META_FUZZY_MAX_QUERY_LEN;
  JniGetByteArrayRegion(Env, QueryUtf8, 0, QLen, @QueryBuf[0]);

  Found := MetaFuzzySearch(@QueryBuf[0], QLen, TypeFilter, MinCount, Limit, @OutIds[0]);
  ResArr := JniNewIntArray(Env, Found);
  if (ResArr <> nil) and (Found > 0) then
    JniSetIntArrayRegion(Env, ResArr, 0, Found, @OutIds[0]);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTagsWithScores(
  Env: PJNIEnv;
  Obj: jobject;
  QueryUtf8: jbyteArray;
  TypeFilter: jint;
  MinCount: jint;
  Limit: jint
): jintArray; cdecl;
var
  QueryBuf: array[0..META_FUZZY_MAX_QUERY_LEN - 1] of Byte;
  OutIds: array[0..META_FUZZY_MAX_RESULTS - 1] of LongInt;
  OutScores: array[0..META_FUZZY_MAX_RESULTS - 1] of LongInt;
  PackedOut: array[0..(META_FUZZY_MAX_RESULTS * 2) - 1] of LongInt;
  QLen, Found, I: LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  if (QueryUtf8 = nil) or (Limit <= 0) then
    Exit(JniNewIntArray(Env, 0));

  QLen := JniGetArrayLength(Env, QueryUtf8);
  if QLen <= 0 then
    Exit(JniNewIntArray(Env, 0));
  if QLen > META_FUZZY_MAX_QUERY_LEN then
    QLen := META_FUZZY_MAX_QUERY_LEN;
  JniGetByteArrayRegion(Env, QueryUtf8, 0, QLen, @QueryBuf[0]);

  Found := MetaFuzzySearchScored(@QueryBuf[0], QLen, TypeFilter, MinCount, Limit, @OutIds[0], @OutScores[0]);
  for I := 0 to Found - 1 do
  begin
    PackedOut[I * 2] := OutIds[I];
    PackedOut[I * 2 + 1] := OutScores[I];
  end;
  ResArr := JniNewIntArray(Env, Found * 2);
  if (ResArr <> nil) and (Found > 0) then
    JniSetIntArrayRegion(Env, ResArr, 0, Found * 2, @PackedOut[0]);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadGalleryCorpus(
  Env: PJNIEnv;
  Obj: jobject;
  CorpusId: jint;
  Ids: jintArray;
  Scores: jintArray;
  Offsets: jintArray;
  Utf8Data: jbyteArray
): jint; cdecl;
var
  ItemCount, BytesLen: jsize;
  DstIds, DstScores, DstOffsets: PLongInt;
  DstBytes: PByte;
begin
  if (Env = nil) or (Obj = nil) or (Ids = nil) or (Scores = nil) or
     (Offsets = nil) or (Utf8Data = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  ItemCount := JniGetArrayLength(Env, Ids);
  if (ItemCount <= 0) or
     (JniGetArrayLength(Env, Scores) <> ItemCount) or
     (JniGetArrayLength(Env, Offsets) <> ItemCount * META_GALLERY_FIELD_COUNT + 1) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  BytesLen := JniGetArrayLength(Env, Utf8Data);
  if BytesLen < 0 then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  if not MetaGalleryPrepareBuffers(CorpusId, ItemCount, BytesLen, DstIds, DstScores, DstOffsets, DstBytes) then
    Exit(0);

  JniGetIntArrayRegion(Env, Ids, 0, ItemCount, DstIds);
  JniGetIntArrayRegion(Env, Scores, 0, ItemCount, DstScores);
  JniGetIntArrayRegion(Env, Offsets, 0, ItemCount * META_GALLERY_FIELD_COUNT + 1, DstOffsets);
  if BytesLen > 0 then
    JniGetByteArrayRegion(Env, Utf8Data, 0, BytesLen, DstBytes);

  Result := MetaGalleryFinalizeBuffers(CorpusId, ItemCount, BytesLen);
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchGalleryCorpus(
  Env: PJNIEnv;
  Obj: jobject;
  CorpusId: jint;
  QueryUtf8: jbyteArray;
  Limit: jint
): jintArray; cdecl;
var
  QueryBuf: array[0..META_GALLERY_MAX_QUERY_LEN - 1] of Byte;
  OutIds: array[0..META_GALLERY_MAX_RESULTS - 1] of LongInt;
  QLen, Found: LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  if (QueryUtf8 = nil) or (Limit <= 0) then
    Exit(JniNewIntArray(Env, 0));

  QLen := JniGetArrayLength(Env, QueryUtf8);
  if QLen <= 0 then
    Exit(JniNewIntArray(Env, 0));
  if QLen > META_GALLERY_MAX_QUERY_LEN then
    QLen := META_GALLERY_MAX_QUERY_LEN;
  JniGetByteArrayRegion(Env, QueryUtf8, 0, QLen, @QueryBuf[0]);

  Found := MetaGallerySearchCorpus(CorpusId, @QueryBuf[0], QLen, Limit, @OutIds[0]);
  ResArr := JniNewIntArray(Env, Found);
  if (ResArr <> nil) and (Found > 0) then
    JniSetIntArrayRegion(Env, ResArr, 0, Found, @OutIds[0]);
  Result := ResArr;
end;

procedure Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearGalleryCorpus(
  Env: PJNIEnv;
  Obj: jobject;
  CorpusId: jint
); cdecl;
begin
  if (Env = nil) and (Obj = nil) then
    Exit;
  MetaGalleryClearCorpus(CorpusId);
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeListDownloadRootDirs(
  Env: PJNIEnv;
  Obj: jobject;
  RootPathUtf8: jbyteArray
): jbyteArray; cdecl;
var
  PathBuf: array[0..4095] of Byte;
  PathLen: jsize;
  OutBuf: TMetaScanBuffer;
  ResArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) or (RootPathUtf8 = nil) then
    Exit(nil);
  PathLen := JniGetArrayLength(Env, RootPathUtf8);
  if (PathLen <= 0) or (PathLen > 4095) then
    Exit(nil);
  JniGetByteArrayRegion(Env, RootPathUtf8, 0, PathLen, @PathBuf[0]);
  if not MetaListDownloadRootDirs(@PathBuf[0], PathLen, OutBuf) then
    Exit(nil);
  ResArr := JniNewByteArray(Env, OutBuf.Len);
  if (ResArr <> nil) and (OutBuf.Len > 0) then
    JniSetByteArrayRegion(Env, ResArr, 0, OutBuf.Len, OutBuf.Data);
  MetaScanBufFree(OutBuf);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeScanGalleryDirsBatch(
  Env: PJNIEnv;
  Obj: jobject;
  PathsConcatUtf8: jbyteArray;
  PathOffsets: jintArray;
  ProbeHeaders: jboolean
): jbyteArray; cdecl;
var
  OffsetsLen, BatchCount, BytesLen: jsize;
  LocalOffsets: PLongInt;
  LocalPaths: PByte;
  OutBuf: TMetaScanBuffer;
  ResArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) or (PathsConcatUtf8 = nil) or (PathOffsets = nil) then
    Exit(nil);
  OffsetsLen := JniGetArrayLength(Env, PathOffsets);
  if OffsetsLen < 2 then
    Exit(nil);
  BatchCount := OffsetsLen - 1;
  BytesLen := JniGetArrayLength(Env, PathsConcatUtf8);
  if BytesLen <= 0 then
    Exit(nil);

  LocalOffsets := PLongInt(MetaScanAlloc(PtrUInt(OffsetsLen) * SizeOf(LongInt)));
  if LocalOffsets = nil then
    Exit(nil);
  LocalPaths := PByte(MetaScanAlloc(PtrUInt(BytesLen)));
  if LocalPaths = nil then
  begin
    MetaScanFree(LocalOffsets);
    Exit(nil);
  end;

  JniGetIntArrayRegion(Env, PathOffsets, 0, OffsetsLen, LocalOffsets);
  JniGetByteArrayRegion(Env, PathsConcatUtf8, 0, BytesLen, LocalPaths);

  ResArr := nil;
  if MetaScanGalleryDirsBatch(LocalPaths, BytesLen, LocalOffsets, BatchCount, ProbeHeaders <> 0, OutBuf) then
  begin
    ResArr := JniNewByteArray(Env, OutBuf.Len);
    if (ResArr <> nil) and (OutBuf.Len > 0) then
      JniSetByteArrayRegion(Env, ResArr, 0, OutBuf.Len, OutBuf.Data);
    MetaScanBufFree(OutBuf);
  end;

  MetaScanFree(LocalPaths);
  MetaScanFree(LocalOffsets);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeProbeImageFile(
  Env: PJNIEnv;
  Obj: jobject;
  PathUtf8: jbyteArray;
  VerifyTail: jboolean
): jintArray; cdecl;
var
  PathBuf: array[0..4095] of Byte;
  PathLen: jsize;
  Info: TMetaImageProbeInfo;
  OutInts: array[0..5] of LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) or (PathUtf8 = nil) then
    Exit(nil);
  PathLen := JniGetArrayLength(Env, PathUtf8);
  if (PathLen <= 0) or (PathLen > 4095) then
    Exit(nil);
  JniGetByteArrayRegion(Env, PathUtf8, 0, PathLen, @PathBuf[0]);
  if not MetaProbeImagePath(@PathBuf[0], PathLen, VerifyTail <> 0, Info) then
    Exit(nil);
  OutInts[0] := Info.Format;
  OutInts[1] := Info.Width;
  OutInts[2] := Info.Height;
  OutInts[3] := Info.Flags;
  OutInts[4] := LongInt(QWord(Info.FileSize) and $FFFFFFFF);
  OutInts[5] := LongInt((QWord(Info.FileSize) shr 32) and $FFFFFFFF);
  ResArr := JniNewIntArray(Env, 6);
  if ResArr <> nil then
    JniSetIntArrayRegion(Env, ResArr, 0, 6, @OutInts[0]);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeAnalyzeBitmapCrop(
  Env: PJNIEnv;
  Obj: jobject;
  ProxyBitmap: jobject
): jintArray; cdecl;
var
  CropRes: TMetaCropResult;
  OutInts: array[0..9] of LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) or (ProxyBitmap = nil) then
    Exit(nil);
  if not MetaAnalyzeJBitmapCrop(Env, ProxyBitmap, CropRes) then
    Exit(nil);
  OutInts[0] := CropRes.Left10k;
  OutInts[1] := CropRes.Top10k;
  OutInts[2] := CropRes.Right10k;
  OutInts[3] := CropRes.Bottom10k;
  OutInts[4] := CropRes.GutterX10k;
  OutInts[5] := CropRes.BgArgb;
  OutInts[6] := CropRes.Flags;
  OutInts[7] := CropRes.RetainedAreaPct;
  OutInts[8] := CropRes.BlackPoint;
  OutInts[9] := CropRes.WhitePoint;
  ResArr := JniNewIntArray(Env, 10);
  if ResArr <> nil then
    JniSetIntArrayRegion(Env, ResArr, 0, 10, @OutInts[0]);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4SetPresetDict(
  Env: PJNIEnv;
  Obj: jobject;
  Dict: jbyteArray
): jboolean; cdecl;
var
  DictLen: LongInt;
  Buf: PByte;
  Ok: Boolean;
begin
  if (Env = nil) or (Obj = nil) or (Dict = nil) then
    Exit(0);
  DictLen := JniGetArrayLength(Env, Dict);
  if (DictLen < 4) or (DictLen > META_LZ4_MAX_DICT_SIZE) then
    Exit(0);
  Buf := PByte(MetaScanAlloc(PtrUInt(DictLen)));
  if Buf = nil then
    Exit(0);
  JniGetByteArrayRegion(Env, Dict, 0, DictLen, Buf);
  Ok := MetaLz4SetPresetDict(Buf, DictLen);
  MetaScanFree(Buf);
  if Ok then
    Result := 1
  else
    Result := 0;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Compress(
  Env: PJNIEnv;
  Obj: jobject;
  Src: jbyteArray;
  UsePresetDict: jboolean
): jbyteArray; cdecl;
var
  SrcLen, DstCap, OutLen: LongInt;
  SrcBuf, DstBuf: PByte;
  ResArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) or (Src = nil) then
    Exit(nil);
  SrcLen := JniGetArrayLength(Env, Src);
  if (SrcLen <= 0) or (SrcLen > META_LZ4_MAX_INPUT_SIZE) then
    Exit(nil);
  DstCap := MetaLz4CompressBound(SrcLen);
  if DstCap <= 0 then
    Exit(nil);

  SrcBuf := PByte(MetaScanAlloc(PtrUInt(SrcLen)));
  if SrcBuf = nil then
    Exit(nil);
  DstBuf := PByte(MetaScanAlloc(PtrUInt(DstCap)));
  if DstBuf = nil then
  begin
    MetaScanFree(SrcBuf);
    Exit(nil);
  end;

  ResArr := nil;
  JniGetByteArrayRegion(Env, Src, 0, SrcLen, SrcBuf);
  if UsePresetDict <> 0 then
    OutLen := MetaLz4CompressWithDict(SrcBuf, SrcLen, DstBuf, DstCap)
  else
    OutLen := MetaLz4Compress(SrcBuf, SrcLen, DstBuf, DstCap);
  if OutLen > 0 then
  begin
    ResArr := JniNewByteArray(Env, OutLen);
    if ResArr <> nil then
      JniSetByteArrayRegion(Env, ResArr, 0, OutLen, DstBuf);
  end;

  MetaScanFree(DstBuf);
  MetaScanFree(SrcBuf);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Decompress(
  Env: PJNIEnv;
  Obj: jobject;
  Src: jbyteArray;
  SrcOffset: jint;
  SrcLen: jint;
  OriginalLen: jint;
  UsePresetDict: jboolean
): jbyteArray; cdecl;
var
  ArrLen, DecLen: LongInt;
  SrcBuf, DstBuf: PByte;
  ResArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) or (Src = nil) then
    Exit(nil);
  if (OriginalLen <= 0) or (OriginalLen > META_LZ4_MAX_INPUT_SIZE) then
    Exit(nil);
  ArrLen := JniGetArrayLength(Env, Src);
  if (SrcOffset < 0) or (SrcLen <= 0) or (SrcOffset > ArrLen) or (SrcLen > ArrLen - SrcOffset) then
    Exit(nil);
  if SrcLen > META_LZ4_MAX_INPUT_SIZE + (META_LZ4_MAX_INPUT_SIZE div 64) then
    Exit(nil);
  if ((SrcLen < 3) and (OriginalLen > 15)) or (Int64(OriginalLen) > Int64(SrcLen) * 255 + 16) then
    Exit(nil);

  SrcBuf := PByte(MetaScanAlloc(PtrUInt(SrcLen)));
  if SrcBuf = nil then
    Exit(nil);
  DstBuf := PByte(MetaScanAlloc(PtrUInt(OriginalLen)));
  if DstBuf = nil then
  begin
    MetaScanFree(SrcBuf);
    Exit(nil);
  end;

  ResArr := nil;
  JniGetByteArrayRegion(Env, Src, SrcOffset, SrcLen, SrcBuf);
  if UsePresetDict <> 0 then
    DecLen := MetaLz4DecompressWithDict(SrcBuf, SrcLen, DstBuf, OriginalLen)
  else
    DecLen := MetaLz4Decompress(SrcBuf, SrcLen, DstBuf, OriginalLen);
  if DecLen = OriginalLen then
  begin
    ResArr := JniNewByteArray(Env, DecLen);
    if ResArr <> nil then
      JniSetByteArrayRegion(Env, ResArr, 0, DecLen, DstBuf);
  end;

  MetaScanFree(DstBuf);
  MetaScanFree(SrcBuf);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeRecommendSimilarInCorpus(
  Env: PJNIEnv;
  Obj: jobject;
  CorpusId: jint;
  AnchorGalleryId: jint;
  FieldsConcatUtf8: jbyteArray;
  FieldOffsets: jintArray;
  MaxSeries: jint;
  MaxSimilar: jint
): jintArray; cdecl;
var
  OffsetsBuf: array[0..META_GALLERY_FIELD_COUNT] of LongInt;
  OffsetsPtr: PLongInt;
  LocalBytes: PByte;
  BytesLen, OffsetsLen: jsize;
  OffIdx: LongInt;
  OffsetsOk: Boolean;
  SeriesIds: array[0..META_SIM_MAX_RESULTS - 1] of LongInt;
  SimIds: array[0..META_SIM_MAX_RESULTS - 1] of LongInt;
  SeriesCnt, SimCnt, TotalOut: LongInt;
  PackedOut: array[0..(META_SIM_MAX_RESULTS * 2) + 1] of LongInt;
  ResArr: jintArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);

  LocalBytes := nil;
  OffsetsPtr := nil;
  BytesLen := 0;
  if (FieldsConcatUtf8 <> nil) and (FieldOffsets <> nil) then
  begin
    OffsetsLen := JniGetArrayLength(Env, FieldOffsets);
    BytesLen := JniGetArrayLength(Env, FieldsConcatUtf8);
    if (OffsetsLen = META_GALLERY_FIELD_COUNT + 1) and (BytesLen > 0) and (BytesLen <= 65536) then
    begin
      JniGetIntArrayRegion(Env, FieldOffsets, 0, META_GALLERY_FIELD_COUNT + 1, @OffsetsBuf[0]);
      OffsetsOk := True;
      for OffIdx := 0 to META_GALLERY_FIELD_COUNT do
      begin
        if (OffsetsBuf[OffIdx] < 0) or (OffsetsBuf[OffIdx] > BytesLen) then
        begin
          OffsetsOk := False;
          Break;
        end;
      end;
      if OffsetsOk then
      begin
        LocalBytes := PByte(MetaScanAlloc(PtrUInt(BytesLen)));
        if LocalBytes <> nil then
        begin
          JniGetByteArrayRegion(Env, FieldsConcatUtf8, 0, BytesLen, LocalBytes);
          OffsetsPtr := @OffsetsBuf[0];
        end;
      end;
    end;
  end;

  SeriesCnt := 0;
  SimCnt := 0;
  ResArr := nil;
  if MetaRecommendSimilarInCorpus(
    CorpusId,
    AnchorGalleryId,
    LocalBytes,
    BytesLen,
    OffsetsPtr,
    MaxSeries,
    @SeriesIds[0],
    SeriesCnt,
    MaxSimilar,
    @SimIds[0],
    SimCnt
  ) then
  begin
    PackedOut[0] := SeriesCnt;
    PackedOut[1] := SimCnt;
    if SeriesCnt > 0 then
      Move(SeriesIds[0], PackedOut[2], SeriesCnt * SizeOf(LongInt));
    if SimCnt > 0 then
      Move(SimIds[0], PackedOut[2 + SeriesCnt], SimCnt * SizeOf(LongInt));
    TotalOut := 2 + SeriesCnt + SimCnt;
    ResArr := JniNewIntArray(Env, TotalOut);
    if ResArr <> nil then
      JniSetIntArrayRegion(Env, ResArr, 0, TotalOut, @PackedOut[0]);
  end;

  if LocalBytes <> nil then
    MetaScanFree(LocalBytes);
  Result := ResArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeComputeEntityHistogram(
  Env: PJNIEnv;
  Obj: jobject;
  CorpusId: jint;
  FieldIdx: jint;
  TopK: jint;
  MergeNameSwaps: jboolean
): jbyteArray; cdecl;
var
  OutBuf: TMetaStatsBuffer;
  ResArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  ResArr := nil;
  if MetaComputeCorpusEntityHistogram(CorpusId, FieldIdx, TopK, MergeNameSwaps <> 0, OutBuf) then
  begin
    ResArr := JniNewByteArray(Env, OutBuf.Len);
    if (ResArr <> nil) and (OutBuf.Len > 0) then
      JniSetByteArrayRegion(Env, ResArr, 0, OutBuf.Len, OutBuf.Data);
    MetaStatsBufFree(OutBuf);
  end;
  Result := ResArr;
end;

exports
  JNI_OnLoad name 'JNI_OnLoad',
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadTagIndex,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearTagIndex,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetTagIndexCount,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTags,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTagsWithScores,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadGalleryCorpus,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchGalleryCorpus,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearGalleryCorpus,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeListDownloadRootDirs,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeScanGalleryDirsBatch,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeProbeImageFile,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeAnalyzeBitmapCrop,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4SetPresetDict,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Compress,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Decompress,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeRecommendSimilarInCorpus,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeComputeEntityHistogram;

begin
end.
