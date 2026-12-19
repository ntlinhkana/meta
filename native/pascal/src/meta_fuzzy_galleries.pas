unit meta_fuzzy_galleries;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_GALLERY_MAX_CORPORA = 4;
  META_GALLERY_FIELD_COUNT = 8;
  META_GF_TITLE = 0;
  META_GF_ARTIST = 1;
  META_GF_GROUP = 2;
  META_GF_PARODY = 3;
  META_GF_CHARACTER = 4;
  META_GF_CATEGORY = 5;
  META_GF_LANGUAGE = 6;
  META_GF_TAG = 7;

  META_GALLERY_MAX_RESULTS = 512;
  META_GALLERY_MAX_QUERY_LEN = 128;

type
  TGalleryPoolEntry = record
    Mask: QWord;
    Off: LongInt;
    Len: Word;
    FieldIdx: Byte;
    Reserved: Byte;
  end;
  PGalleryPoolEntry = ^TGalleryPoolEntry;

  TGalleryFieldRec = record
    UnionMask: QWord;
    FieldMask: array[0..META_GALLERY_FIELD_COUNT - 1] of QWord;
    RefStart: array[0..META_GALLERY_FIELD_COUNT - 1] of LongInt;
    RefCount: array[0..META_GALLERY_FIELD_COUNT - 1] of Word;
    MaxItemLen: array[0..META_GALLERY_FIELD_COUNT - 1] of Word;
  end;
  PGalleryFieldRec = ^TGalleryFieldRec;

  TMetaGalleryReadOnlyView = record
    Count: LongInt;
    PoolCount: LongInt;
    RefTotal: LongInt;
    Ids: PLongInt;
    Scores: PLongInt;
    Recs: PGalleryFieldRec;
    Pool: PGalleryPoolEntry;
    PoolRefs: PLongInt;
    LowerBytes: PByte;
    OrigBytes: PByte;
  end;

procedure MetaGalleryEnsureInitialized;
procedure MetaGalleryClearCorpus(CorpusId: LongInt);
procedure MetaGalleryClearAll;
function MetaGalleryCorpusCount(CorpusId: LongInt): LongInt;
function MetaGalleryGetSlotReadOnly(
  CorpusId: LongInt;
  out View: TMetaGalleryReadOnlyView
): Boolean;
function MetaGalleryPrepareBuffers(
  CorpusId: LongInt;
  ItemCount: LongInt;
  Utf8BytesLen: LongInt;
  out OutIds: PLongInt;
  out OutScores: PLongInt;
  out OutOffsets: PLongInt;
  out OutUtf8Bytes: PByte
): Boolean;
function MetaGalleryFinalizeBuffers(
  CorpusId: LongInt;
  ItemCount: LongInt;
  Utf8BytesLen: LongInt
): LongInt;
function MetaGalleryLoadCorpus(
  CorpusId: LongInt;
  Ids: PLongInt;
  Scores: PLongInt;
  Offsets: PLongInt;
  ItemCount: LongInt;
  Utf8Bytes: PByte;
  Utf8BytesLen: LongInt
): LongInt;
function MetaGallerySearchCorpus(
  CorpusId: LongInt;
  QueryUtf8: PByte;
  QueryLen: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt;

implementation

uses
  meta_fuzzy_core;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; Val: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
{$endif}
{$ifdef DARWIN}
function c_atomic_cas_i32(Target: PLongInt; NewVal, Comparand: LongInt): LongInt; cdecl; external 'c' name 'meta_darwin_atomic_cas_i32';
function c_atomic_xchg_i32(Target: PLongInt; NewVal: LongInt): LongInt; cdecl; external 'c' name 'meta_darwin_atomic_xchg_i32';
function c_atomic_load_acq_i32(Target: PLongInt): LongInt; cdecl; external 'c' name 'meta_darwin_atomic_load_acq_i32';
procedure c_atomic_store_rel_i32(Target: PLongInt; Val: LongInt); cdecl; external 'c' name 'meta_darwin_atomic_store_rel_i32';
procedure c_fence_acq; cdecl; external 'c' name 'meta_darwin_fence_acq';
procedure c_fence_seq; cdecl; external 'c' name 'meta_darwin_fence_seq';
{$endif}

function MetaCas32(var Target: LongInt; NewVal, Comparand: LongInt): LongInt; inline;
begin
{$ifdef DARWIN}
  Result := c_atomic_cas_i32(@Target, NewVal, Comparand);
{$else}
  Result := InterlockedCompareExchange(Target, NewVal, Comparand);
{$endif}
end;

function MetaXchg32(var Target: LongInt; NewVal: LongInt): LongInt; inline;
begin
{$ifdef DARWIN}
  Result := c_atomic_xchg_i32(@Target, NewVal);
{$else}
  Result := InterlockedExchange(Target, NewVal);
{$endif}
end;

procedure MetaReadFence; inline;
begin
{$ifdef DARWIN}
  c_fence_acq;
{$else}
  ReadBarrier;
{$endif}
end;

procedure MetaFullFence; inline;
begin
{$ifdef DARWIN}
  c_fence_seq;
{$else}
  ReadWriteBarrier;
{$endif}
end;

const
  META_GALLERY_MAX_CLAUSES = 8;
  META_GALLERY_CACHE_SLOTS = META_GALLERY_MAX_CLAUSES + 1;
  META_CLAUSE_NEG = 0;
  META_CLAUSE_QUAL = 1;
  META_CLAUSE_FREE = 2;
  META_FIELD_ALL_MASK = $FF;
  META_FIELD_MAX_BYTES = 4096;
  META_DIRECT_ID_SCORE = 1250000;
  META_GALLERY_MIN_BASE_SCORE = 520000;
  META_GALLERY_MIN_HEAP_CAP = 64;
  META_TITLE_WEIGHT_PCT = 118;
  META_FIELD_WEIGHT_PCT: array[0..META_GALLERY_FIELD_COUNT - 1] of LongInt = (
    118,
    104,
    102,
    98,
    98,
    86,
    84,
    82
  );
  META_FIELD_EVAL_ORDER: array[0..META_GALLERY_FIELD_COUNT - 1] of Byte = (
    META_GF_TITLE,
    META_GF_ARTIST,
    META_GF_GROUP,
    META_GF_PARODY,
    META_GF_CHARACTER,
    META_GF_CATEGORY,
    META_GF_LANGUAGE,
    META_GF_TAG
  );

type
  TGalleryQueryClause = record
    Kind: Byte;
    FieldMask: Byte;
    CacheGenId: Word;
    PQ: TMetaPreparedQuery;
  end;

  TGalleryParsedQuery = record
    ClauseCount: LongInt;
    NegCount: LongInt;
    QualCount: LongInt;
    FreeCount: LongInt;
    NegIdx: array[0..META_GALLERY_MAX_CLAUSES - 1] of Byte;
    QualIdx: array[0..META_GALLERY_MAX_CLAUSES - 1] of Byte;
    FreeIdx: array[0..META_GALLERY_MAX_CLAUSES - 1] of Byte;
    Clauses: array[0..META_GALLERY_MAX_CLAUSES - 1] of TGalleryQueryClause;
    HasFreePhrase: Boolean;
    FreePhraseGenId: Word;
    FreePhrasePQ: TMetaPreparedQuery;
    DirectNumericId: LongInt;
    DirectIdHasHash: Boolean;
    DirectIdDigits: LongInt;
    AllowDirectIdPrefix: Boolean;
  end;
  PGalleryParsedQuery = ^TGalleryParsedQuery;

  TGallerySearchScratch = record
    GenCounter: Word;
    CacheCap: LongInt;
    Parsed: PGalleryParsedQuery;
    CacheScores: PLongInt;
    CacheGens: PWord;
  end;
  PGallerySearchScratch = ^TGallerySearchScratch;

  TSearchFoldEntry = record
    Mask: QWord;
    Off: LongInt;
    Len: Word;
    Pad: Word;
  end;
  PSearchFoldEntry = ^TSearchFoldEntry;

  TGalleryCorpusSlot = record
    Count: LongInt;
    PoolCount: LongInt;
    RefTotal: LongInt;
    RawIds: PLongInt;
    RawScores: PLongInt;
    RawOffsets: PLongInt;
    RawBytes: PByte;
    Ids: PLongInt;
    Scores: PLongInt;
    Recs: PGalleryFieldRec;
    Pool: PGalleryPoolEntry;
    PoolRefs: PLongInt;
    LowerBytes: PByte;
    OrigBytes: PByte;
    FoldPool: PSearchFoldEntry;
    FoldBytes: PByte;
  end;
  PGalleryCorpusSlot = ^TGalleryCorpusSlot;

const
  META_GALLERY_SCRATCH_POOL_SIZE = 4;

var
  FSlots: array[0..META_GALLERY_MAX_CORPORA - 1] of TGalleryCorpusSlot;
  FSlotsInitialized: Boolean = False;
{$ifdef DARWIN}
  FSlotsInitState: LongInt = 0;
{$endif}
  FScratchPool: array[0..META_GALLERY_SCRATCH_POOL_SIZE - 1] of TGallerySearchScratch;
  FScratchInUse: array[0..META_GALLERY_SCRATCH_POOL_SIZE - 1] of LongInt;

procedure RawZeroBytes(Dst: Pointer; Bytes: PtrUInt); inline;
{$if not (defined(ANDROID) or defined(UNIX) or defined(DARWIN))}
var
  I: PtrUInt;
  P: PByte;
{$endif}
begin
  if (Dst = nil) or (Bytes = 0) then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, 0, Bytes);
{$else}
  P := PByte(Dst);
  for I := 0 to Bytes - 1 do
    P[I] := 0;
{$endif}
end;

procedure RawCopyBytes(Dst: Pointer; Src: Pointer; Bytes: PtrUInt); inline;
{$if not (defined(ANDROID) or defined(UNIX) or defined(DARWIN))}
var
  I: PtrUInt;
  D, S: PByte;
{$endif}
begin
  if (Dst = nil) or (Src = nil) or (Bytes = 0) then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(Dst, Src, Bytes);
{$else}
  D := PByte(Dst);
  S := PByte(Src);
  for I := 0 to Bytes - 1 do
    D[I] := S[I];
{$endif}
end;

function MetaRoundPos(V: Double): LongInt; inline;
begin
  if V <= 0.0 then
    Exit(0);
  Result := LongInt(Trunc(V + 0.5));
end;

function SafeDivBySmallCount(Numer, CountVal: LongInt): LongInt; inline;
begin
  if CountVal <= 1 then
    Exit(Numer);
  case CountVal of
    2: Result := Numer div 2;
    3: Result := Numer div 3;
    4: Result := Numer div 4;
    5: Result := Numer div 5;
    6: Result := Numer div 6;
    7: Result := Numer div 7;
    8: Result := Numer div 8;
    9: Result := Numer div 9;
    10: Result := Numer div 10;
  else
    Result := Trunc(Double(Numer) / Double(CountVal));
  end;
end;

procedure EnsureSlots;
begin
{$ifdef DARWIN}
  if c_atomic_load_acq_i32(@FSlotsInitState) = 2 then
    Exit;
  while c_atomic_cas_i32(@FSlotsInitState, 1, 0) <> 0 do
  begin
    if c_atomic_load_acq_i32(@FSlotsInitState) = 2 then
      Exit;
  end;
{$else}
  if FSlotsInitialized then
    Exit;
{$endif}
  RawZeroBytes(@FSlots[0], SizeOf(FSlots));
  RawZeroBytes(@FScratchPool[0], SizeOf(FScratchPool));
  RawZeroBytes(@FScratchInUse[0], SizeOf(FScratchInUse));
  FSlotsInitialized := True;
{$ifdef DARWIN}
  c_atomic_store_rel_i32(@FSlotsInitState, 2);
{$endif}
end;

procedure MetaGalleryEnsureInitialized;
begin
  EnsureSlots;
end;

function RawAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_malloc(Bytes);
{$else}
  GetMem(Result, Bytes);
{$endif}
end;

procedure RawFree(var P: Pointer); inline;
begin
  if P <> nil then
  begin
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
    c_free(P);
{$else}
    FreeMem(P);
{$endif}
    P := nil;
  end;
end;

procedure FreeSlotRaw(Slot: PGalleryCorpusSlot);
var
  P: Pointer;
begin
  P := Slot^.RawIds; RawFree(P); Slot^.RawIds := nil;
  P := Slot^.RawScores; RawFree(P); Slot^.RawScores := nil;
  P := Slot^.RawOffsets; RawFree(P); Slot^.RawOffsets := nil;
  P := Slot^.RawBytes; RawFree(P); Slot^.RawBytes := nil;
end;

procedure FreeSearchScratchFields(var S: TGallerySearchScratch);
var
  P: Pointer;
begin
  P := S.Parsed; RawFree(P); S.Parsed := nil;
  P := S.CacheScores; RawFree(P); S.CacheScores := nil;
  P := S.CacheGens; RawFree(P); S.CacheGens := nil;
  S.CacheCap := 0;
  S.GenCounter := 0;
end;

function PrepareSearchScratch(S: PGallerySearchScratch; PoolCount: LongInt): Boolean;
var
  NewCap: LongInt;
  P: Pointer;
begin
  if S = nil then
    Exit(False);
  if S^.Parsed = nil then
  begin
    S^.Parsed := PGalleryParsedQuery(RawAlloc(SizeOf(TGalleryParsedQuery)));
    if S^.Parsed = nil then
      Exit(False);
  end;
  if PoolCount > S^.CacheCap then
  begin
    NewCap := PoolCount;
    if NewCap < 512 then
      NewCap := 512;
    P := S^.CacheScores; RawFree(P); S^.CacheScores := nil;
    P := S^.CacheGens; RawFree(P); S^.CacheGens := nil;
    S^.CacheCap := 0;
    S^.CacheScores := PLongInt(RawAlloc(PtrUInt(NewCap) * META_GALLERY_CACHE_SLOTS * SizeOf(LongInt)));
    S^.CacheGens := PWord(RawAlloc(PtrUInt(NewCap) * META_GALLERY_CACHE_SLOTS * SizeOf(Word)));
    if (S^.CacheScores = nil) or (S^.CacheGens = nil) then
    begin
      P := S^.CacheScores; RawFree(P); S^.CacheScores := nil;
      P := S^.CacheGens; RawFree(P); S^.CacheGens := nil;
      Exit(False);
    end;
    RawZeroBytes(S^.CacheGens, PtrUInt(NewCap) * META_GALLERY_CACHE_SLOTS * SizeOf(Word));
    S^.CacheCap := NewCap;
    S^.GenCounter := 0;
  end;
  Result := True;
end;

function AcquireSearchScratch(PoolCount: LongInt; out PoolIdx: LongInt): PGallerySearchScratch;
var
  I: LongInt;
  Temp: PGallerySearchScratch;
  P: Pointer;
begin
  PoolIdx := -1;
  for I := 0 to META_GALLERY_SCRATCH_POOL_SIZE - 1 do
  begin
    if MetaCas32(FScratchInUse[I], 1, 0) = 0 then
    begin
      MetaReadFence;
      if PrepareSearchScratch(@FScratchPool[I], PoolCount) then
      begin
        PoolIdx := I;
        Exit(@FScratchPool[I]);
      end;
      MetaFullFence;
      MetaXchg32(FScratchInUse[I], 0);
      Exit(nil);
    end;
  end;
  Temp := PGallerySearchScratch(RawAlloc(SizeOf(TGallerySearchScratch)));
  if Temp = nil then
    Exit(nil);
  RawZeroBytes(Temp, SizeOf(TGallerySearchScratch));
  if not PrepareSearchScratch(Temp, PoolCount) then
  begin
    FreeSearchScratchFields(Temp^);
    P := Temp;
    RawFree(P);
    Exit(nil);
  end;
  Result := Temp;
end;

procedure ReleaseSearchScratch(S: PGallerySearchScratch; PoolIdx: LongInt);
var
  P: Pointer;
begin
  if PoolIdx >= 0 then
  begin
    MetaFullFence;
    MetaXchg32(FScratchInUse[PoolIdx], 0);
    Exit;
  end;
  if S <> nil then
  begin
    FreeSearchScratchFields(S^);
    P := S;
    RawFree(P);
  end;
end;

procedure MetaGalleryClearCorpus(CorpusId: LongInt);
var
  Slot: PGalleryCorpusSlot;
  P: Pointer;
begin
  EnsureSlots;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit;
  Slot := @FSlots[CorpusId];
  Slot^.Count := 0;
  Slot^.PoolCount := 0;
  Slot^.RefTotal := 0;
  FreeSlotRaw(Slot);
  P := Slot^.Ids; RawFree(P); Slot^.Ids := nil;
  P := Slot^.Scores; RawFree(P); Slot^.Scores := nil;
  P := Slot^.Recs; RawFree(P); Slot^.Recs := nil;
  P := Slot^.Pool; RawFree(P); Slot^.Pool := nil;
  P := Slot^.PoolRefs; RawFree(P); Slot^.PoolRefs := nil;
  P := Slot^.LowerBytes; RawFree(P); Slot^.LowerBytes := nil;
  P := Slot^.OrigBytes; RawFree(P); Slot^.OrigBytes := nil;
  P := Slot^.FoldPool; RawFree(P); Slot^.FoldPool := nil;
  P := Slot^.FoldBytes; RawFree(P); Slot^.FoldBytes := nil;
end;

procedure MetaGalleryClearAll;
var
  I: LongInt;
begin
  for I := 0 to META_GALLERY_MAX_CORPORA - 1 do
    MetaGalleryClearCorpus(I);
  for I := 0 to META_GALLERY_SCRATCH_POOL_SIZE - 1 do
  begin
    if MetaCas32(FScratchInUse[I], 1, 0) = 0 then
    begin
      MetaReadFence;
      FreeSearchScratchFields(FScratchPool[I]);
      MetaFullFence;
      MetaXchg32(FScratchInUse[I], 0);
    end;
  end;
end;

function MetaGalleryCorpusCount(CorpusId: LongInt): LongInt;
begin
  EnsureSlots;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit(0);
  Result := FSlots[CorpusId].Count;
end;

function MetaGalleryGetSlotReadOnly(
  CorpusId: LongInt;
  out View: TMetaGalleryReadOnlyView
): Boolean;
var
  Slot: PGalleryCorpusSlot;
begin
  RawZeroBytes(@View, SizeOf(View));
  EnsureSlots;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit(False);
  Slot := @FSlots[CorpusId];
  if (Slot^.Count <= 0) or (Slot^.Ids = nil) or (Slot^.Recs = nil) or
     (Slot^.Pool = nil) or (Slot^.PoolRefs = nil) or
     (Slot^.LowerBytes = nil) or (Slot^.OrigBytes = nil) then
    Exit(False);
  View.Count := Slot^.Count;
  View.PoolCount := Slot^.PoolCount;
  View.RefTotal := Slot^.RefTotal;
  View.Ids := Slot^.Ids;
  View.Scores := Slot^.Scores;
  View.Recs := Slot^.Recs;
  View.Pool := Slot^.Pool;
  View.PoolRefs := Slot^.PoolRefs;
  View.LowerBytes := Slot^.LowerBytes;
  View.OrigBytes := Slot^.OrigBytes;
  Result := True;
end;

function MetaGalleryPrepareBuffers(
  CorpusId: LongInt;
  ItemCount: LongInt;
  Utf8BytesLen: LongInt;
  out OutIds: PLongInt;
  out OutScores: PLongInt;
  out OutOffsets: PLongInt;
  out OutUtf8Bytes: PByte
): Boolean;
var
  Slot: PGalleryCorpusSlot;
  OffsetCount: PtrUInt;
begin
  EnsureSlots;
  MetaFuzzyCoreEnsureLuts;
  OutIds := nil;
  OutScores := nil;
  OutOffsets := nil;
  OutUtf8Bytes := nil;

  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit(False);
  MetaGalleryClearCorpus(CorpusId);

  if (ItemCount <= 0) or (Utf8BytesLen < 0) or (ItemCount > 2000000) then
    Exit(False);

  OffsetCount := PtrUInt(ItemCount) * META_GALLERY_FIELD_COUNT + 1;
  Slot := @FSlots[CorpusId];
  Slot^.RawIds := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.RawScores := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.RawOffsets := PLongInt(RawAlloc(OffsetCount * SizeOf(LongInt)));
  Slot^.RawBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));

  if (Slot^.RawIds = nil) or (Slot^.RawScores = nil) or
     (Slot^.RawOffsets = nil) or (Slot^.RawBytes = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(False);
  end;

  OutIds := Slot^.RawIds;
  OutScores := Slot^.RawScores;
  OutOffsets := Slot^.RawOffsets;
  OutUtf8Bytes := Slot^.RawBytes;
  Result := True;
end;

function CountPipeItemsInRange(RawBytes: PByte; StartOff, EndOff: LongInt): LongInt;
var
  Pos, SegEnd, TStart, TEnd, Cnt: LongInt;
begin
  Cnt := 0;
  Pos := StartOff;
  while Pos < EndOff do
  begin
    SegEnd := Pos;
    while (SegEnd < EndOff) and (RawBytes[SegEnd] <> Ord('|')) do
      Inc(SegEnd);
    TStart := Pos;
    while (TStart < SegEnd) and (RawBytes[TStart] <= 32) do
      Inc(TStart);
    TEnd := SegEnd;
    while (TEnd > TStart) and (RawBytes[TEnd - 1] <= 32) do
      Dec(TEnd);
    if TEnd > TStart then
      Inc(Cnt);
    Pos := SegEnd + 1;
  end;
  Result := Cnt;
end;

function HashEntityLower(FieldIdx: Byte; RawBytes: PByte; StartOff, Len: LongInt): DWord; inline;
var
  H: DWord;
  I: LongInt;
begin
  H := DWord(2166136261) xor DWord(FieldIdx);
  H := H * DWord(16777619);
  for I := 0 to Len - 1 do
  begin
    H := H xor DWord(MetaFuzzyLowerByte(RawBytes[StartOff + I]));
    H := H * DWord(16777619);
  end;
  Result := H;
end;

function LowerSegmentEquals(LowerBuf: PByte; PoolOff: LongInt; RawBuf: PByte; RawOff, Len: LongInt): Boolean; inline;
var
  I: LongInt;
begin
  for I := 0 to Len - 1 do
  begin
    if LowerBuf[PoolOff + I] <> MetaFuzzyLowerByte(RawBuf[RawOff + I]) then
      Exit(False);
  end;
  Result := True;
end;

function MetaGalleryFinalizeBuffers(
  CorpusId: LongInt;
  ItemCount: LongInt;
  Utf8BytesLen: LongInt
): LongInt;
var
  Slot: PGalleryCorpusSlot;
  I, F, OffIdx, Off, NextOff, FLen, TotalRefs, RefCursor, PoolCursor, OutOff, FoldOutOff: LongInt;
  Pos, SegEnd, TStart, TEnd, SegLen, K, FieldRefCnt, FieldMaxLen: LongInt;
  RawFoldLen, FoldStart, FoldEnd, FoldLen: LongInt;
  HashCap, HashMask, Bucket, ExistingId, PoolId: LongInt;
  HashBuckets: PLongInt;
  HashRaw: Pointer;
  Rec: PGalleryFieldRec;
  PE: PGalleryPoolEntry;
  FE: PSearchFoldEntry;
  DstLower, DstRaw: PByte;
  UnionM, FieldM, ItemM, FoldM: QWord;
  HVal: DWord;
begin
  EnsureSlots;
  MetaFuzzyCoreEnsureLuts;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit(0);
  Slot := @FSlots[CorpusId];
  if (ItemCount <= 0) or (Slot^.RawIds = nil) or (Slot^.RawScores = nil) or
     (Slot^.RawOffsets = nil) or (Slot^.RawBytes = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  TotalRefs := 0;
  for K := 0 to ItemCount * META_GALLERY_FIELD_COUNT do
  begin
    Off := Slot^.RawOffsets[K];
    if (Off < 0) or (Off > Utf8BytesLen) or ((K > 0) and (Off < Slot^.RawOffsets[K - 1])) then
    begin
      MetaGalleryClearCorpus(CorpusId);
      Exit(0);
    end;
  end;
  for I := 0 to ItemCount - 1 do
  begin
    for F := 0 to META_GALLERY_FIELD_COUNT - 1 do
    begin
      OffIdx := I * META_GALLERY_FIELD_COUNT + F;
      Off := Slot^.RawOffsets[OffIdx];
      NextOff := Slot^.RawOffsets[OffIdx + 1];
      if (Off >= 0) and (NextOff > Off) and (NextOff <= Utf8BytesLen) then
      begin
        if NextOff - Off > META_FIELD_MAX_BYTES then
          NextOff := Off + META_FIELD_MAX_BYTES;
        Inc(TotalRefs, CountPipeItemsInRange(Slot^.RawBytes, Off, NextOff));
      end;
    end;
  end;

  HashCap := 256;
  while (HashCap < TotalRefs * 2) and (HashCap < 1048576) do
    HashCap := HashCap shl 1;
  HashMask := HashCap - 1;

  Slot^.Ids := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.Scores := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.Recs := PGalleryFieldRec(RawAlloc(PtrUInt(ItemCount) * SizeOf(TGalleryFieldRec)));
  Slot^.Pool := PGalleryPoolEntry(RawAlloc(PtrUInt(TotalRefs) * SizeOf(TGalleryPoolEntry)));
  Slot^.PoolRefs := PLongInt(RawAlloc(PtrUInt(TotalRefs) * SizeOf(LongInt)));
  Slot^.LowerBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));
  Slot^.OrigBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));
  Slot^.FoldPool := PSearchFoldEntry(RawAlloc(PtrUInt(TotalRefs) * SizeOf(TSearchFoldEntry)));
  Slot^.FoldBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));
  HashRaw := RawAlloc(PtrUInt(HashCap) * SizeOf(LongInt));
  HashBuckets := PLongInt(HashRaw);

  if (Slot^.Ids = nil) or (Slot^.Scores = nil) or (Slot^.Recs = nil) or
     (Slot^.Pool = nil) or (Slot^.PoolRefs = nil) or (Slot^.LowerBytes = nil) or
     (Slot^.OrigBytes = nil) or (Slot^.FoldPool = nil) or (Slot^.FoldBytes = nil) or
     (HashBuckets = nil) then
  begin
    RawFree(HashRaw);
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  for I := 0 to HashCap - 1 do
    HashBuckets[I] := -1;

  RefCursor := 0;
  PoolCursor := 0;
  OutOff := 0;
  FoldOutOff := 0;

  for I := 0 to ItemCount - 1 do
  begin
    Slot^.Ids[I] := Slot^.RawIds[I];
    Slot^.Scores[I] := Slot^.RawScores[I];

    Rec := @Slot^.Recs[I];
    UnionM := 0;
    for F := 0 to META_GALLERY_FIELD_COUNT - 1 do
    begin
      OffIdx := I * META_GALLERY_FIELD_COUNT + F;
      Off := Slot^.RawOffsets[OffIdx];
      NextOff := Slot^.RawOffsets[OffIdx + 1];
      if (Off < 0) or (NextOff <= Off) or (NextOff > Utf8BytesLen) then
      begin
        Rec^.FieldMask[F] := 0;
        Rec^.RefStart[F] := RefCursor;
        Rec^.RefCount[F] := 0;
        Rec^.MaxItemLen[F] := 0;
        Continue;
      end;

      FLen := NextOff - Off;
      if FLen > META_FIELD_MAX_BYTES then
      begin
        FLen := META_FIELD_MAX_BYTES;
        NextOff := Off + FLen;
      end;

      Rec^.RefStart[F] := RefCursor;
      FieldRefCnt := 0;
      FieldMaxLen := 0;
      FieldM := 0;

      Pos := Off;
      while Pos < NextOff do
      begin
        SegEnd := Pos;
        while (SegEnd < NextOff) and (Slot^.RawBytes[SegEnd] <> Ord('|')) do
          Inc(SegEnd);
        TStart := Pos;
        while (TStart < SegEnd) and (Slot^.RawBytes[TStart] <= 32) do
          Inc(TStart);
        TEnd := SegEnd;
        while (TEnd > TStart) and (Slot^.RawBytes[TEnd - 1] <= 32) do
          Dec(TEnd);
        SegLen := TEnd - TStart;
        if (SegLen > 0) and (RefCursor < TotalRefs) then
        begin
          if SegLen > 65535 then
            SegLen := 65535;

          PoolId := -1;
          if PoolCursor < HashCap - 1 then
          begin
            HVal := HashEntityLower(Byte(F), Slot^.RawBytes, TStart, SegLen);
            Bucket := LongInt(HVal and DWord(HashMask));
            while True do
            begin
              ExistingId := HashBuckets[Bucket];
              if ExistingId < 0 then
                Break;
              PE := @Slot^.Pool[ExistingId];
              if (PE^.FieldIdx = Byte(F)) and (LongInt(PE^.Len) = SegLen) and
                 LowerSegmentEquals(Slot^.LowerBytes, PE^.Off, Slot^.RawBytes, TStart, SegLen) then
              begin
                PoolId := ExistingId;
                Break;
              end;
              Bucket := (Bucket + 1) and HashMask;
            end;
          end
          else
            Bucket := -1;

          if PoolId < 0 then
          begin
            if OutOff + SegLen > Utf8BytesLen then
              Break;
            PoolId := PoolCursor;
            DstLower := @Slot^.LowerBytes[OutOff];
            DstRaw := @Slot^.OrigBytes[OutOff];
            for K := 0 to SegLen - 1 do
            begin
              DstRaw[K] := Slot^.RawBytes[TStart + K];
              DstLower[K] := MetaFuzzyLowerByte(Slot^.RawBytes[TStart + K]);
            end;
            ItemM := MetaFuzzyComputeMask(DstLower, SegLen);
            PE := @Slot^.Pool[PoolId];
            PE^.Mask := ItemM;
            PE^.Off := OutOff;
            PE^.Len := Word(SegLen);
            PE^.FieldIdx := Byte(F);
            PE^.Reserved := 0;

            RawFoldLen := MetaFuzzyFoldUtf8Lower(
              @Slot^.RawBytes[TStart],
              SegLen,
              @Slot^.FoldBytes[FoldOutOff],
              Utf8BytesLen - FoldOutOff
            );
            FoldStart := FoldOutOff;
            FoldEnd := FoldOutOff + RawFoldLen;
            while (FoldStart < FoldEnd) and (Slot^.FoldBytes[FoldStart] <= 32) do
              Inc(FoldStart);
            while (FoldEnd > FoldStart) and (Slot^.FoldBytes[FoldEnd - 1] <= 32) do
              Dec(FoldEnd);
            FoldLen := FoldEnd - FoldStart;
            if FoldLen > 0 then
              FoldM := MetaFuzzyComputeMask(@Slot^.FoldBytes[FoldStart], FoldLen)
            else
              FoldM := 0;
            FE := @Slot^.FoldPool[PoolId];
            FE^.Mask := FoldM;
            FE^.Off := FoldStart;
            FE^.Len := Word(FoldLen);
            FE^.Pad := 0;

            if Bucket >= 0 then
              HashBuckets[Bucket] := PoolId;
            Inc(OutOff, SegLen);
            Inc(FoldOutOff, RawFoldLen);
            Inc(PoolCursor);
          end
          else
          begin
            FoldM := Slot^.FoldPool[PoolId].Mask;
            FoldLen := LongInt(Slot^.FoldPool[PoolId].Len);
          end;

          Slot^.PoolRefs[RefCursor] := PoolId;
          FieldM := FieldM or FoldM;
          if FoldLen > FieldMaxLen then
            FieldMaxLen := FoldLen;
          Inc(RefCursor);
          Inc(FieldRefCnt);
        end;
        Pos := SegEnd + 1;
      end;

      Rec^.FieldMask[F] := FieldM;
      Rec^.RefCount[F] := Word(FieldRefCnt);
      Rec^.MaxItemLen[F] := Word(FieldMaxLen);
      UnionM := UnionM or FieldM;
    end;
    Rec^.UnionMask := UnionM;
  end;

  RawFree(HashRaw);
  FreeSlotRaw(Slot);

  Slot^.PoolCount := PoolCursor;
  Slot^.RefTotal := RefCursor;
  Slot^.Count := ItemCount;
  Result := ItemCount;
end;

function MetaGalleryLoadCorpus(
  CorpusId: LongInt;
  Ids: PLongInt;
  Scores: PLongInt;
  Offsets: PLongInt;
  ItemCount: LongInt;
  Utf8Bytes: PByte;
  Utf8BytesLen: LongInt
): LongInt;
var
  DstIds, DstScores, DstOffsets: PLongInt;
  DstBytes: PByte;
  OffsetCount: PtrUInt;
begin
  if (Ids = nil) or (Scores = nil) or (Offsets = nil) or (Utf8Bytes = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;
  if not MetaGalleryPrepareBuffers(CorpusId, ItemCount, Utf8BytesLen, DstIds, DstScores, DstOffsets, DstBytes) then
    Exit(0);

  OffsetCount := PtrUInt(ItemCount) * META_GALLERY_FIELD_COUNT + 1;
  RawCopyBytes(DstIds, Ids, PtrUInt(ItemCount) * SizeOf(LongInt));
  RawCopyBytes(DstScores, Scores, PtrUInt(ItemCount) * SizeOf(LongInt));
  RawCopyBytes(DstOffsets, Offsets, OffsetCount * SizeOf(LongInt));
  if Utf8BytesLen > 0 then
    RawCopyBytes(DstBytes, Utf8Bytes, PtrUInt(Utf8BytesLen));

  Result := MetaGalleryFinalizeBuffers(CorpusId, ItemCount, Utf8BytesLen);
end;

function PrefixEqualsLit(Ptr: PByte; Len: LongInt; Lit: PAnsiChar; LitLen: LongInt): Boolean;
var
  I: LongInt;
begin
  if Len <> LitLen then
    Exit(False);
  for I := 0 to Len - 1 do
  begin
    if MetaFuzzyLowerByte(Ptr[I]) <> Byte(Lit[I]) then
      Exit(False);
  end;
  Result := True;
end;

function ResolveQualifierFieldMask(Ptr: PByte; Len: LongInt): Byte;
begin
  if PrefixEqualsLit(Ptr, Len, 'title', 5) or PrefixEqualsLit(Ptr, Len, 't', 1) then
    Exit(1 shl META_GF_TITLE);
  if PrefixEqualsLit(Ptr, Len, 'artist', 6) or PrefixEqualsLit(Ptr, Len, 'a', 1) then
    Exit(1 shl META_GF_ARTIST);
  if PrefixEqualsLit(Ptr, Len, 'group', 5) or PrefixEqualsLit(Ptr, Len, 'g', 1) or PrefixEqualsLit(Ptr, Len, 'circle', 6) then
    Exit(1 shl META_GF_GROUP);
  if PrefixEqualsLit(Ptr, Len, 'parody', 6) or PrefixEqualsLit(Ptr, Len, 'p', 1) then
    Exit(1 shl META_GF_PARODY);
  if PrefixEqualsLit(Ptr, Len, 'character', 9) or PrefixEqualsLit(Ptr, Len, 'ch', 2) or PrefixEqualsLit(Ptr, Len, 'c', 1) then
    Exit(1 shl META_GF_CHARACTER);
  if PrefixEqualsLit(Ptr, Len, 'category', 8) or PrefixEqualsLit(Ptr, Len, 'cat', 3) or PrefixEqualsLit(Ptr, Len, 'type', 4) then
    Exit(1 shl META_GF_CATEGORY);
  if PrefixEqualsLit(Ptr, Len, 'language', 8) or PrefixEqualsLit(Ptr, Len, 'lang', 4) or PrefixEqualsLit(Ptr, Len, 'l', 1) then
    Exit(1 shl META_GF_LANGUAGE);
  if PrefixEqualsLit(Ptr, Len, 'tag', 3) then
    Exit(1 shl META_GF_TAG);
  Result := 0;
end;

function NextCacheGen(Scratch: PGallerySearchScratch): Word; inline;
begin
  if Scratch^.GenCounter >= 65500 then
  begin
    RawZeroBytes(Scratch^.CacheGens, PtrUInt(Scratch^.CacheCap) * META_GALLERY_CACHE_SLOTS * SizeOf(Word));
    Scratch^.GenCounter := 0;
  end;
  Inc(Scratch^.GenCounter);
  Result := Scratch^.GenCounter;
end;

function IsQuerySpaceAt(Buf: PByte; Pos, Len: LongInt; out Step: LongInt): Boolean; inline;
begin
  if Buf[Pos] <= 32 then
  begin
    Step := 1;
    Exit(True);
  end;
  if (Buf[Pos] = $E3) and (Pos + 2 < Len) and (Buf[Pos + 1] = $80) and (Buf[Pos + 2] = $80) then
  begin
    Step := 3;
    Exit(True);
  end;
  Step := 0;
  Result := False;
end;

function ParseGalleryQuery(
  Slot: PGalleryCorpusSlot;
  QueryUtf8: PByte;
  QueryLen: LongInt;
  Parsed: PGalleryParsedQuery
): Boolean;
var
  I, ValStart, ValEnd, ColonPos, PrefixLen, PhraseLen, K, SlotIdx, SpStep: LongInt;
  Negated, Qualified: Boolean;
  FMask, KindVal: Byte;
  FreeBuf: array[0..META_GALLERY_MAX_QUERY_LEN - 1] of Byte;
  ClausePtr: ^TGalleryQueryClause;
begin
  Parsed^.ClauseCount := 0;
  Parsed^.NegCount := 0;
  Parsed^.QualCount := 0;
  Parsed^.FreeCount := 0;
  Parsed^.HasFreePhrase := False;
  Parsed^.DirectNumericId := -1;
  Parsed^.DirectIdHasHash := False;
  Parsed^.DirectIdDigits := 0;
  Parsed^.AllowDirectIdPrefix := False;

  if (QueryUtf8 = nil) or (QueryLen <= 0) then
    Exit(False);

  PhraseLen := 0;
  I := 0;
  while I < QueryLen do
  begin
    while (I < QueryLen) and IsQuerySpaceAt(QueryUtf8, I, QueryLen, SpStep) do
      Inc(I, SpStep);
    if I >= QueryLen then
      Break;

    Negated := False;
    if (QueryUtf8[I] = Ord('-')) and (I + 1 < QueryLen) and
       (not IsQuerySpaceAt(QueryUtf8, I + 1, QueryLen, SpStep)) then
    begin
      Negated := True;
      Inc(I);
    end;

    Qualified := False;
    FMask := META_FIELD_ALL_MASK;

    ColonPos := -1;
    K := I;
    while (K < QueryLen) and (not IsQuerySpaceAt(QueryUtf8, K, QueryLen, SpStep)) and (QueryUtf8[K] <> Ord('"')) do
    begin
      if QueryUtf8[K] = Ord(':') then
      begin
        ColonPos := K;
        Break;
      end;
      Inc(K);
    end;

    if (ColonPos > I) and (ColonPos + 1 < QueryLen) then
    begin
      PrefixLen := ColonPos - I;
      FMask := ResolveQualifierFieldMask(@QueryUtf8[I], PrefixLen);
      if FMask <> 0 then
      begin
        Qualified := True;
        I := ColonPos + 1;
      end
      else
        FMask := META_FIELD_ALL_MASK;
    end;

    if (I < QueryLen) and (QueryUtf8[I] = Ord('"')) then
    begin
      Inc(I);
      ValStart := I;
      while (I < QueryLen) and (QueryUtf8[I] <> Ord('"')) do
        Inc(I);
      ValEnd := I;
      if (I < QueryLen) and (QueryUtf8[I] = Ord('"')) then
        Inc(I);
    end
    else
    begin
      ValStart := I;
      while (I < QueryLen) and (not IsQuerySpaceAt(QueryUtf8, I, QueryLen, SpStep)) do
        Inc(I);
      ValEnd := I;
    end;

    if ValEnd <= ValStart then
      Continue;

    if Negated then
      KindVal := META_CLAUSE_NEG
    else if Qualified then
      KindVal := META_CLAUSE_QUAL
    else
      KindVal := META_CLAUSE_FREE;

    if KindVal = META_CLAUSE_FREE then
    begin
      if (PhraseLen > 0) and (PhraseLen < META_GALLERY_MAX_QUERY_LEN) then
      begin
        FreeBuf[PhraseLen] := 32;
        Inc(PhraseLen);
      end;
      for K := ValStart to ValEnd - 1 do
      begin
        if PhraseLen >= META_GALLERY_MAX_QUERY_LEN then
          Break;
        FreeBuf[PhraseLen] := QueryUtf8[K];
        Inc(PhraseLen);
      end;
    end;

    if (KindVal = META_CLAUSE_FREE) and (ValEnd - ValStart = 1) and MetaFuzzyIsWordSep(QueryUtf8[ValStart]) then
      Continue;

    if Parsed^.ClauseCount >= META_GALLERY_MAX_CLAUSES then
      Continue;

    SlotIdx := Parsed^.ClauseCount;
    ClausePtr := @Parsed^.Clauses[SlotIdx];
    if not MetaFuzzyPrepareQuery(@QueryUtf8[ValStart], ValEnd - ValStart, ClausePtr^.PQ) then
      Continue;

    ClausePtr^.Kind := KindVal;
    ClausePtr^.FieldMask := FMask;
    ClausePtr^.CacheGenId := Word(SlotIdx);
    Inc(Parsed^.ClauseCount);

    if KindVal = META_CLAUSE_NEG then
    begin
      Parsed^.NegIdx[Parsed^.NegCount] := Byte(SlotIdx);
      Inc(Parsed^.NegCount);
    end
    else if KindVal = META_CLAUSE_QUAL then
    begin
      Parsed^.QualIdx[Parsed^.QualCount] := Byte(SlotIdx);
      Inc(Parsed^.QualCount);
    end
    else
    begin
      Parsed^.FreeIdx[Parsed^.FreeCount] := Byte(SlotIdx);
      Inc(Parsed^.FreeCount);
    end;
  end;

  if PhraseLen > 0 then
  begin
    if Parsed^.FreeCount = 1 then
    begin
      Parsed^.HasFreePhrase := True;
      Parsed^.FreePhraseGenId := Parsed^.Clauses[Parsed^.FreeIdx[0]].CacheGenId;
      if (Parsed^.QualCount = 0) and (Parsed^.NegCount = 0) and
         (Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.NumericId > 0) then
      begin
        Parsed^.DirectNumericId := Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.NumericId;
        Parsed^.DirectIdHasHash := (Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.Len > 1) and
          (Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.Buf[0] = Ord('#'));
        if Parsed^.DirectIdHasHash then
          Parsed^.DirectIdDigits := Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.Len - 1
        else
          Parsed^.DirectIdDigits := Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.Len;
        Parsed^.AllowDirectIdPrefix := (Parsed^.DirectIdDigits > 0) and
          (Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ.Buf[Ord(Parsed^.DirectIdHasHash)] <> Ord('0')) and
          (Parsed^.DirectIdHasHash or (Parsed^.DirectIdDigits >= 3));
      end;
    end
    else
    begin
      Parsed^.HasFreePhrase := MetaFuzzyPrepareQuery(@FreeBuf[0], PhraseLen, Parsed^.FreePhrasePQ);
      Parsed^.FreePhraseGenId := Word(META_GALLERY_MAX_CLAUSES);
      if Parsed^.HasFreePhrase and (Parsed^.QualCount = 0) and (Parsed^.NegCount = 0) and
         (Parsed^.FreePhrasePQ.NumericId > 0) then
      begin
        Parsed^.DirectNumericId := Parsed^.FreePhrasePQ.NumericId;
        Parsed^.DirectIdHasHash := (Parsed^.FreePhrasePQ.Len > 1) and
          (Parsed^.FreePhrasePQ.Buf[0] = Ord('#'));
        if Parsed^.DirectIdHasHash then
          Parsed^.DirectIdDigits := Parsed^.FreePhrasePQ.Len - 1
        else
          Parsed^.DirectIdDigits := Parsed^.FreePhrasePQ.Len;
        Parsed^.AllowDirectIdPrefix := (Parsed^.DirectIdDigits > 0) and
          (Parsed^.FreePhrasePQ.Buf[Ord(Parsed^.DirectIdHasHash)] <> Ord('0')) and
          (Parsed^.DirectIdHasHash or (Parsed^.DirectIdDigits >= 3));
      end;
    end;
  end;

  Result := (Parsed^.QualCount > 0) or (Parsed^.FreeCount > 0) or (Parsed^.NegCount > 0);
end;

function ScoreFieldMemoized(
  Slot: PGalleryCorpusSlot;
  Rec: PGalleryFieldRec;
  constref PQ: TMetaPreparedQuery;
  FieldIdx: LongInt;
  GenId: Word;
  CacheScores: PLongInt;
  CacheGens: PWord;
  MinRawExclusive: LongInt
): LongInt;
var
  StartIdx, EndIdx, K, PoolId, ItemLen, Profile, BestScore, ScoreVal: LongInt;
  FE: PSearchFoldEntry;
  ItemLower: PByte;
begin
  StartIdx := Rec^.RefStart[FieldIdx];
  EndIdx := StartIdx + LongInt(Rec^.RefCount[FieldIdx]) - 1;
  if EndIdx < StartIdx then
    Exit(0);

  if (FieldIdx = META_GF_TITLE) or (FieldIdx = META_GF_PARODY) then
    Profile := META_PROFILE_LONG_GALLERY
  else
  begin
    Profile := META_PROFILE_GALLERY_ENTITY;
    if (PQ.Len >= 4) and (LongInt(Rec^.MaxItemLen[FieldIdx]) + 2 < PQ.Len) then
      Exit(0);
  end;

  BestScore := 0;
  for K := StartIdx to EndIdx do
  begin
    PoolId := Slot^.PoolRefs[K];
    if CacheGens[PoolId] = GenId then
    begin
      ScoreVal := CacheScores[PoolId];
    end
    else
    begin
      FE := @Slot^.FoldPool[PoolId];
      ItemLen := LongInt(FE^.Len);
      if not MetaFuzzyPrefilterPass(PQ, FE^.Mask, ItemLen, Profile) then
      begin
        ScoreVal := 0;
        CacheScores[PoolId] := 0;
        CacheGens[PoolId] := GenId;
      end
      else
      begin
        ItemLower := @Slot^.FoldBytes[FE^.Off];
        if (ItemLen = PQ.Len) and MetaFuzzyBytesEqualSepNorm(@PQ.Buf[0], ItemLower, ItemLen) then
        begin
          ScoreVal := META_TIER_EXACT;
          CacheScores[PoolId] := ScoreVal;
          CacheGens[PoolId] := GenId;
        end
        else
        begin
          ScoreVal := MetaHybridScoreCandidate(PQ, ItemLower, ItemLen, nil, Profile, MinRawExclusive);
          if (MinRawExclusive = 0) or (ScoreVal > MinRawExclusive) then
          begin
            CacheScores[PoolId] := ScoreVal;
            CacheGens[PoolId] := GenId;
          end;
        end;
      end;
    end;

    if ScoreVal > BestScore then
    begin
      BestScore := ScoreVal;
      if BestScore >= META_TIER_EXACT then
        Exit(BestScore);
    end;
  end;

  Result := BestScore;
end;

function MatchesExclusionClause(
  Slot: PGalleryCorpusSlot;
  Rec: PGalleryFieldRec;
  constref Clause: TGalleryQueryClause;
  CacheScores: PLongInt;
  CacheGens: PWord;
  QueryGen: Word
): Boolean;
var
  OrdIdx, F, RawScore, Threshold: LongInt;
begin
  if Clause.FieldMask = META_FIELD_ALL_MASK then
  begin
    if not MetaFuzzyPrefilterPass(Clause.PQ, Rec^.UnionMask, 64, META_PROFILE_LONG_GALLERY) then
      Exit(False);
  end;

  if Clause.PQ.TokenCount >= 2 then
    Threshold := 705000
  else
    Threshold := 780000;

  for OrdIdx := 0 to META_GALLERY_FIELD_COUNT - 1 do
  begin
    F := META_FIELD_EVAL_ORDER[OrdIdx];
    if (Clause.FieldMask and (1 shl F)) = 0 then
      Continue;
    if Rec^.RefCount[F] = 0 then
      Continue;
    if not MetaFuzzyPrefilterPass(Clause.PQ, Rec^.FieldMask[F], LongInt(Rec^.MaxItemLen[F]), META_PROFILE_LONG_GALLERY) then
      Continue;
    if F = META_GF_TITLE then
      RawScore := ScoreFieldMemoized(Slot, Rec, Clause.PQ, F, QueryGen, CacheScores, CacheGens, Threshold - 1)
    else
      RawScore := ScoreFieldMemoized(Slot, Rec, Clause.PQ, F, QueryGen, CacheScores, CacheGens, 0);
    if RawScore >= Threshold then
      Exit(True);
  end;

  Result := False;
end;

function ScoreQueryAcrossFields(
  Slot: PGalleryCorpusSlot;
  Rec: PGalleryFieldRec;
  constref PQ: TMetaPreparedQuery;
  FieldMaskBits: Byte;
  GenId: Word;
  CacheScores: PLongInt;
  CacheGens: PWord;
  ApplyTitlePhraseBonus: Boolean;
  out MatchedFieldIdx: LongInt
): LongInt;
var
  OrdIdx, F, RawScore, WeightedScore, BestWeighted, MaxFieldWeighted, MinRaw: LongInt;
begin
  BestWeighted := 0;
  MatchedFieldIdx := -1;

  for OrdIdx := 0 to META_GALLERY_FIELD_COUNT - 1 do
  begin
    F := META_FIELD_EVAL_ORDER[OrdIdx];
    if (FieldMaskBits and (1 shl F)) = 0 then
      Continue;
    if Rec^.RefCount[F] = 0 then
      Continue;
    MaxFieldWeighted := LongInt((Int64(META_TIER_EXACT) * META_FIELD_WEIGHT_PCT[F]) div 100);
    if ApplyTitlePhraseBonus and (F = META_GF_TITLE) then
      MaxFieldWeighted := 1200000;
    if MaxFieldWeighted <= BestWeighted then
      Continue;
    if not MetaFuzzyPrefilterPass(PQ, Rec^.FieldMask[F], LongInt(Rec^.MaxItemLen[F]), META_PROFILE_LONG_GALLERY) then
      Continue;

    if (F = META_GF_TITLE) and (BestWeighted > 0) and (not ApplyTitlePhraseBonus) then
      MinRaw := LongInt((Int64(BestWeighted) * 100) div META_TITLE_WEIGHT_PCT)
    else
      MinRaw := 0;

    RawScore := ScoreFieldMemoized(Slot, Rec, PQ, F, GenId, CacheScores, CacheGens, MinRaw);
    if RawScore <= 0 then
      Continue;

    WeightedScore := LongInt((Int64(RawScore) * META_FIELD_WEIGHT_PCT[F]) div 100);
    if ApplyTitlePhraseBonus and (F = META_GF_TITLE) and (RawScore >= 790000) then
    begin
      Inc(WeightedScore, 60000);
      if WeightedScore > 1200000 then
        WeightedScore := 1200000;
    end;
    if WeightedScore > BestWeighted then
    begin
      BestWeighted := WeightedScore;
      MatchedFieldIdx := F;
    end;
  end;

  Result := BestWeighted;
end;

function PopCntByte(V: Byte): LongInt; inline;
var
  C: LongInt;
begin
  C := 0;
  while V <> 0 do
  begin
    V := V and (V - 1);
    Inc(C);
  end;
  Result := C;
end;

function MatchNumericIdPrefixDigits(TargetPrefix, CandId: LongInt): LongInt; inline;
var
  Tmp, Digits: LongInt;
begin
  if (TargetPrefix <= 0) or (CandId <= TargetPrefix) then
    Exit(0);
  Tmp := CandId;
  Digits := 0;
  while Tmp > 0 do
  begin
    Inc(Digits);
    Tmp := Tmp div 10;
  end;
  Tmp := CandId;
  while Tmp > TargetPrefix do
    Tmp := Tmp div 10;
  if Tmp = TargetPrefix then
    Result := Digits
  else
    Result := 0;
end;

function ComputeGalleryRelativeMinBase(TopEffectiveBase: LongInt): LongInt; inline;
var
  DeltaFloor, CappedTop: LongInt;
begin
  CappedTop := TopEffectiveBase;
  if CappedTop > 1025000 then
    CappedTop := 1025000;
  if CappedTop >= 850000 then
  begin
    DeltaFloor := CappedTop - 300000;
    if DeltaFloor > 680000 then
      Exit(DeltaFloor)
    else
      Exit(680000);
  end;
  if CappedTop >= 700000 then
    Exit(580000);
  Result := META_GALLERY_MIN_BASE_SCORE;
end;

function MetaGallerySearchCorpus(
  CorpusId: LongInt;
  QueryUtf8: PByte;
  QueryLen: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt;
var
  Slot: PGalleryCorpusSlot;
  Parsed: PGalleryParsedQuery;
  CacheScores: PLongInt;
  CacheGens: PWord;
  Scratch: PGallerySearchScratch;
  PoolIdx: LongInt;
  QueryGen: Word;
  Heap: array[0..META_GALLERY_MAX_RESULTS - 1] of TMetaTopHeapEntry;
  HeapSize, HeapCap, OutCount, I, CIdx, ClauseSlot, BaseScore, TotalScore, RecencyBoost: LongInt;
  QualSum, SinglePhraseScore, CrossScore, ClauseScore, MinClauseScore, AvgClause, MatchedClauses, MissedClauses, DistinctCount, HitFieldIdx: LongInt;
  IdPrefixDigits, IdPrefixScore, TopEffectiveBase, EffectiveBase, FinalMinBase, EntryBase: LongInt;
  DistinctFieldsMask: Byte;
  Rec: PGalleryFieldRec;
  Entry: TMetaTopHeapEntry;
  IdVal: LongInt;
  Excluded, FailedQual: Boolean;
  PhrasePQPtr: PMetaPreparedQuery;
begin
  EnsureSlots;
  MetaFuzzyCoreEnsureLuts;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) or
     (QueryUtf8 = nil) or (OutIds = nil) or (Limit <= 0) then
    Exit(0);

  Slot := @FSlots[CorpusId];
  if (Slot^.Count <= 0) or (Slot^.Recs = nil) or (Slot^.PoolCount <= 0) or
     (Slot^.FoldPool = nil) or (Slot^.FoldBytes = nil) then
    Exit(0);

  if Limit > META_GALLERY_MAX_RESULTS then
    Limit := META_GALLERY_MAX_RESULTS;
  HeapCap := Limit;
  if HeapCap < META_GALLERY_MIN_HEAP_CAP then
    HeapCap := META_GALLERY_MIN_HEAP_CAP;
  if HeapCap > META_GALLERY_MAX_RESULTS then
    HeapCap := META_GALLERY_MAX_RESULTS;

  Scratch := AcquireSearchScratch(Slot^.PoolCount, PoolIdx);
  if Scratch = nil then
    Exit(0);

  Parsed := Scratch^.Parsed;
  CacheScores := Scratch^.CacheScores;
  CacheGens := Scratch^.CacheGens;

  if not ParseGalleryQuery(Slot, QueryUtf8, QueryLen, Parsed) then
  begin
    ReleaseSearchScratch(Scratch, PoolIdx);
    Exit(0);
  end;

  QueryGen := NextCacheGen(Scratch);

  if Parsed^.FreeCount = 1 then
    PhrasePQPtr := @Parsed^.Clauses[Parsed^.FreeIdx[0]].PQ
  else
    PhrasePQPtr := @Parsed^.FreePhrasePQ;

  HeapSize := 0;
  Heap[0].Score := 0;
  TopEffectiveBase := 0;

  for I := 0 to Slot^.Count - 1 do
  begin
    IdVal := Slot^.Ids[I];
    Rec := @Slot^.Recs[I];

    Excluded := False;
    for CIdx := 0 to Parsed^.NegCount - 1 do
    begin
      ClauseSlot := Parsed^.NegIdx[CIdx];
      if MatchesExclusionClause(
        Slot,
        Rec,
        Parsed^.Clauses[ClauseSlot],
        @CacheScores[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
        @CacheGens[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
        QueryGen
      ) then
      begin
        Excluded := True;
        Break;
      end;
    end;
    if Excluded then
      Continue;

    RecencyBoost := Slot^.Scores[I];
    if RecencyBoost < 0 then RecencyBoost := 0;
    if RecencyBoost > META_MAX_TIE_BOOST then RecencyBoost := META_MAX_TIE_BOOST;

    IdPrefixScore := 0;
    if (Parsed^.DirectNumericId > 0) and (IdVal = Parsed^.DirectNumericId) then
    begin
      BaseScore := META_DIRECT_ID_SCORE;
    end
    else if Parsed^.AllowDirectIdPrefix and Parsed^.DirectIdHasHash then
    begin
      IdPrefixDigits := MatchNumericIdPrefixDigits(Parsed^.DirectNumericId, IdVal);
      if IdPrefixDigits > 0 then
        BaseScore := 950000 + MetaRoundPos(45000.0 * (Double(Parsed^.DirectIdDigits) / Double(IdPrefixDigits)))
      else
        BaseScore := 0;
    end
    else if (Parsed^.QualCount = 0) and (Parsed^.FreeCount = 0) then
    begin
      BaseScore := 600000;
    end
    else
    begin
      if Parsed^.AllowDirectIdPrefix then
      begin
        IdPrefixDigits := MatchNumericIdPrefixDigits(Parsed^.DirectNumericId, IdVal);
        if IdPrefixDigits > 0 then
          IdPrefixScore := 860000 + MetaRoundPos(60000.0 * (Double(Parsed^.DirectIdDigits) / Double(IdPrefixDigits)));
      end;

      FailedQual := False;
      QualSum := 0;
      for CIdx := 0 to Parsed^.QualCount - 1 do
      begin
        ClauseSlot := Parsed^.QualIdx[CIdx];
        ClauseScore := ScoreQueryAcrossFields(
          Slot,
          Rec,
          Parsed^.Clauses[ClauseSlot].PQ,
          Parsed^.Clauses[ClauseSlot].FieldMask,
          QueryGen,
          @CacheScores[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
          @CacheGens[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
          False,
          HitFieldIdx
        );
        if ClauseScore <= 0 then
        begin
          FailedQual := True;
          Break;
        end;
        Inc(QualSum, ClauseScore);
      end;
      if FailedQual then
        Continue;

      BaseScore := 0;
      if Parsed^.FreeCount > 0 then
      begin
        SinglePhraseScore := 0;
        CrossScore := 0;

        if Parsed^.FreeCount = 1 then
        begin
          if Parsed^.HasFreePhrase and
             MetaFuzzyPrefilterPass(PhrasePQPtr^, Rec^.UnionMask, 64, META_PROFILE_LONG_GALLERY) then
          begin
            SinglePhraseScore := ScoreQueryAcrossFields(
              Slot,
              Rec,
              PhrasePQPtr^,
              META_FIELD_ALL_MASK,
              QueryGen,
              @CacheScores[PtrInt(Parsed^.FreePhraseGenId) * PtrInt(Slot^.PoolCount)],
              @CacheGens[PtrInt(Parsed^.FreePhraseGenId) * PtrInt(Slot^.PoolCount)],
              False,
              HitFieldIdx
            );
          end;
        end
        else
        begin
          MatchedClauses := 0;
          MissedClauses := 0;
          DistinctFieldsMask := 0;
          ClauseScore := 0;
          MinClauseScore := High(LongInt);
          for CIdx := 0 to Parsed^.FreeCount - 1 do
          begin
            ClauseSlot := Parsed^.FreeIdx[CIdx];
            if not MetaFuzzyPrefilterPass(Parsed^.Clauses[ClauseSlot].PQ, Rec^.UnionMask, 64, META_PROFILE_LONG_GALLERY) then
            begin
              if Parsed^.FreeCount <= 4 then
                Break;
              Inc(MissedClauses);
              if MissedClauses > 1 then
                Break;
              Continue;
            end;
            BaseScore := ScoreQueryAcrossFields(
              Slot,
              Rec,
              Parsed^.Clauses[ClauseSlot].PQ,
              META_FIELD_ALL_MASK,
              QueryGen,
              @CacheScores[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
              @CacheGens[PtrInt(Parsed^.Clauses[ClauseSlot].CacheGenId) * PtrInt(Slot^.PoolCount)],
              False,
              HitFieldIdx
            );
            if BaseScore > 0 then
            begin
              Inc(MatchedClauses);
              Inc(ClauseScore, BaseScore);
              if BaseScore < MinClauseScore then
                MinClauseScore := BaseScore;
              if HitFieldIdx >= 0 then
                DistinctFieldsMask := DistinctFieldsMask or Byte(1 shl HitFieldIdx);
            end
            else
            begin
              if Parsed^.FreeCount <= 4 then
                Break;
              Inc(MissedClauses);
              if MissedClauses > 1 then
                Break;
            end;
          end;

          if MatchedClauses = Parsed^.FreeCount then
          begin
            AvgClause := SafeDivBySmallCount(ClauseScore, Parsed^.FreeCount);
            if MinClauseScore < 685000 then
            begin
              CrossScore := MinClauseScore + ((AvgClause - MinClauseScore) div 4);
              if CrossScore > 675000 then
                CrossScore := 675000;
            end
            else
            begin
              CrossScore := AvgClause;
              DistinctCount := PopCntByte(DistinctFieldsMask);
              if DistinctCount >= 2 then
              begin
                Inc(CrossScore, (DistinctCount - 1) * 8000);
                if (DistinctCount - 1) * 8000 > 24000 then
                  CrossScore := AvgClause + 24000;
              end;
            end;
          end
          else if (Parsed^.FreeCount >= 5) and
                  (MatchedClauses >= Parsed^.FreeCount - 1) and
                  (Int64(ClauseScore) >= Int64(MatchedClauses) * 680000) then
          begin
            CrossScore := LongInt((Int64(SafeDivBySmallCount(ClauseScore, Parsed^.FreeCount)) * 88) div 100);
            if (MinClauseScore < 685000) and (CrossScore > 675000) then
              CrossScore := 675000;
          end;

          if Parsed^.HasFreePhrase and
             ((Parsed^.FreeCount <= 4) or (MatchedClauses > 0)) and
             MetaFuzzyPrefilterPass(PhrasePQPtr^, Rec^.UnionMask, 64, META_PROFILE_LONG_GALLERY) then
          begin
            SinglePhraseScore := ScoreQueryAcrossFields(
              Slot,
              Rec,
              PhrasePQPtr^,
              META_FIELD_ALL_MASK,
              QueryGen,
              @CacheScores[PtrInt(Parsed^.FreePhraseGenId) * PtrInt(Slot^.PoolCount)],
              @CacheGens[PtrInt(Parsed^.FreePhraseGenId) * PtrInt(Slot^.PoolCount)],
              True,
              HitFieldIdx
            );
          end;
        end;

        if CrossScore > SinglePhraseScore then
          BaseScore := CrossScore
        else
          BaseScore := SinglePhraseScore;

        if IdPrefixScore > BaseScore then
          BaseScore := IdPrefixScore;

        if BaseScore <= 0 then
          Continue;

        if Parsed^.QualCount > 0 then
          BaseScore := SafeDivBySmallCount(QualSum + BaseScore, Parsed^.QualCount + 1);
      end
      else
      begin
        BaseScore := SafeDivBySmallCount(QualSum, Parsed^.QualCount);
      end;
    end;

    if BaseScore < META_GALLERY_MIN_BASE_SCORE then
      Continue;

    EffectiveBase := BaseScore;
    if EffectiveBase > 1025000 then
      EffectiveBase := 1025000;
    if EffectiveBase > TopEffectiveBase then
      TopEffectiveBase := EffectiveBase;

    if BaseScore < ComputeGalleryRelativeMinBase(TopEffectiveBase) then
      Continue;

    TotalScore := BaseScore + RecencyBoost;
    if (HeapSize = HeapCap) and (TotalScore < Heap[0].Score) then
      Continue;

    Entry.Score := TotalScore;
    Entry.TieA := RecencyBoost;
    Entry.TieB := I;
    Entry.Id := IdVal;
    MetaHeapPushTopK(@Heap[0], HeapSize, HeapCap, Entry);
  end;

  MetaHeapSortDesc(@Heap[0], HeapSize);
  FinalMinBase := ComputeGalleryRelativeMinBase(TopEffectiveBase);
  OutCount := 0;
  for I := 0 to HeapSize - 1 do
  begin
    EntryBase := Heap[I].Score - Heap[I].TieA;
    if EntryBase < FinalMinBase then
      Continue;
    OutIds[OutCount] := Heap[I].Id;
    Inc(OutCount);
    if OutCount >= Limit then
      Break;
  end;
  ReleaseSearchScratch(Scratch, PoolIdx);
  Result := OutCount;
end;

end.
