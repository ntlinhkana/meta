unit meta_fuzzy_tags;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_FUZZY_MAX_RESULTS = 512;
  META_FUZZY_MAX_QUERY_LEN = 128;

procedure MetaFuzzyClear;
function MetaFuzzyCount: LongInt;
function MetaFuzzyPrepareBuffers(
  TagCount: LongInt;
  NameBytesLen: LongInt;
  out OutIds: PLongInt;
  out OutTypes: PByte;
  out OutCounts: PLongInt;
  out OutOffsets: PLongInt;
  out OutNameBytes: PByte
): Boolean;
function MetaFuzzyFinalizeBuffers(TagCount: LongInt; NameBytesLen: LongInt): LongInt;
function MetaFuzzyLoad(
  Ids: PLongInt;
  Types: PByte;
  Counts: PLongInt;
  NameOffsets: PLongInt;
  TagCount: LongInt;
  NameBytes: PByte;
  NameBytesLen: LongInt
): LongInt;
function MetaFuzzySearch(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt;
function MetaFuzzySearchScored(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt;
  OutBaseScores: PLongInt
): LongInt;
function MetaFuzzyLookupGlobalCount(
  TagTypeId: Byte;
  LowerPtr: PByte;
  NameLen: LongInt;
  NameMask: QWord
): LongInt;

implementation

uses
  meta_fuzzy_core;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; Val: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
function c_memcmp(A: Pointer; B: Pointer; N: PtrUInt): LongInt; cdecl; external 'c' name 'memcmp';
{$endif}

const
  BUCKET_COUNT = 9;
  OTHER_BUCKET = 8;
  SCAN_ORDER: array[0..BUCKET_COUNT - 1] of LongInt = (3, 4, 1, 2, 5, 6, 7, 0, 8);

type
  TTagHotRec = record
    Mask: QWord;
    NameOff: LongInt;
    NameLen: Word;
    FirstChar: Byte;
    SecondChar: Byte;
  end;
  PTagHotRec = ^TTagHotRec;

var
  FTagCount: LongInt = 0;

  FRawIds: PLongInt = nil;
  FRawTypes: PByte = nil;
  FRawCounts: PLongInt = nil;
  FRawOffsets: PLongInt = nil;
  FRawNameBytes: PByte = nil;

  FHotRecs: PTagHotRec = nil;
  FOrderedIds: PLongInt = nil;
  FOrderedCounts: PLongInt = nil;
  FOrderedTypes: PByte = nil;
  FOrderedLowerBytes: PByte = nil;
  FHashSlots: PLongInt = nil;
  FHashMask: LongInt = 0;
  FTypeStarts: array[0..BUCKET_COUNT - 1] of LongInt;
  FTypeEnds: array[0..BUCKET_COUNT - 1] of LongInt;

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

procedure RawFillByte(Dst: Pointer; Bytes: PtrUInt; Val: Byte); inline;
{$if not (defined(ANDROID) or defined(UNIX) or defined(DARWIN))}
var
  I: PtrUInt;
  P: PByte;
{$endif}
begin
  if (Dst = nil) or (Bytes = 0) then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, LongInt(Val), Bytes);
{$else}
  P := PByte(Dst);
  for I := 0 to Bytes - 1 do
    P[I] := Val;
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

function RawBytesEqual(A, B: PByte; Len: LongInt): Boolean; inline;
{$if not (defined(ANDROID) or defined(UNIX) or defined(DARWIN))}
var
  I: LongInt;
{$endif}
begin
  if Len <= 0 then
    Exit(True);
  if (A = nil) or (B = nil) then
    Exit(False);
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_memcmp(A, B, PtrUInt(Len)) = 0;
{$else}
  for I := 0 to Len - 1 do
    if A[I] <> B[I] then
      Exit(False);
  Result := True;
{$endif}
end;

procedure FreeRawStaging;
var
  P: Pointer;
begin
  P := FRawIds; RawFree(P); FRawIds := nil;
  P := FRawTypes; RawFree(P); FRawTypes := nil;
  P := FRawCounts; RawFree(P); FRawCounts := nil;
  P := FRawOffsets; RawFree(P); FRawOffsets := nil;
  P := FRawNameBytes; RawFree(P); FRawNameBytes := nil;
end;

procedure MetaFuzzyClear;
var
  P: Pointer;
  B: LongInt;
begin
  FTagCount := 0;
  FreeRawStaging;
  P := FHotRecs; RawFree(P); FHotRecs := nil;
  P := FOrderedIds; RawFree(P); FOrderedIds := nil;
  P := FOrderedCounts; RawFree(P); FOrderedCounts := nil;
  P := FOrderedTypes; RawFree(P); FOrderedTypes := nil;
  P := FOrderedLowerBytes; RawFree(P); FOrderedLowerBytes := nil;
  P := FHashSlots; RawFree(P); FHashSlots := nil;
  FHashMask := 0;
  for B := 0 to BUCKET_COUNT - 1 do
  begin
    FTypeStarts[B] := 0;
    FTypeEnds[B] := 0;
  end;
end;

function MetaFuzzyCount: LongInt;
begin
  Result := FTagCount;
end;

function HashTypeAndLower(TagTypeId: Byte; LowerPtr: PByte; NameLen: LongInt): Cardinal; inline;
var
  H: Cardinal;
  K: LongInt;
begin
  H := Cardinal(2166136261);
  H := (H xor Cardinal(TagTypeId)) * Cardinal(16777619);
  for K := 0 to NameLen - 1 do
    H := (H xor Cardinal(LowerPtr[K])) * Cardinal(16777619);
  Result := H;
end;

function RawIndexIsBefore(IdxA, IdxB: LongInt; Counts, Ids: PLongInt): Boolean; inline;
var
  CA, CB: LongInt;
begin
  CA := Counts[IdxA];
  CB := Counts[IdxB];
  if CA <> CB then
    Exit(CA > CB);
  Result := Ids[IdxA] < Ids[IdxB];
end;

procedure SortBucketByCountDesc(Order: PLongInt; LoIdx, HiIdx: LongInt; Counts, Ids: PLongInt);
var
  StackLo, StackHi: array[0..63] of LongInt;
  Top, Lo, Hi, I, J, Mid, Pivot, Tmp, KeyIdx, LeftLen, RightLen: LongInt;
begin
  if HiIdx <= LoIdx then
    Exit;
  Top := 0;
  StackLo[0] := LoIdx;
  StackHi[0] := HiIdx;
  Inc(Top);

  while Top > 0 do
  begin
    Dec(Top);
    Lo := StackLo[Top];
    Hi := StackHi[Top];

    while Hi - Lo > 16 do
    begin
      Mid := Lo + ((Hi - Lo) shr 1);
      if RawIndexIsBefore(Order[Mid], Order[Lo], Counts, Ids) then
      begin
        Tmp := Order[Lo]; Order[Lo] := Order[Mid]; Order[Mid] := Tmp;
      end;
      if RawIndexIsBefore(Order[Hi], Order[Lo], Counts, Ids) then
      begin
        Tmp := Order[Lo]; Order[Lo] := Order[Hi]; Order[Hi] := Tmp;
      end;
      if RawIndexIsBefore(Order[Hi], Order[Mid], Counts, Ids) then
      begin
        Tmp := Order[Mid]; Order[Mid] := Order[Hi]; Order[Hi] := Tmp;
      end;

      Pivot := Order[Mid];
      I := Lo;
      J := Hi;
      while I <= J do
      begin
        while RawIndexIsBefore(Order[I], Pivot, Counts, Ids) do
          Inc(I);
        while RawIndexIsBefore(Pivot, Order[J], Counts, Ids) do
          Dec(J);
        if I <= J then
        begin
          Tmp := Order[I]; Order[I] := Order[J]; Order[J] := Tmp;
          Inc(I);
          Dec(J);
        end;
      end;

      LeftLen := J - Lo;
      RightLen := Hi - I;
      if LeftLen > RightLen then
      begin
        if (Lo < J) and (Top < 64) then
        begin
          StackLo[Top] := Lo;
          StackHi[Top] := J;
          Inc(Top);
        end;
        Lo := I;
      end
      else
      begin
        if (I < Hi) and (Top < 64) then
        begin
          StackLo[Top] := I;
          StackHi[Top] := Hi;
          Inc(Top);
        end;
        Hi := J;
      end;
    end;

    for I := Lo + 1 to Hi do
    begin
      KeyIdx := Order[I];
      J := I - 1;
      while (J >= Lo) and RawIndexIsBefore(KeyIdx, Order[J], Counts, Ids) do
      begin
        Order[J + 1] := Order[J];
        Dec(J);
      end;
      Order[J + 1] := KeyIdx;
    end;
  end;
end;

function MetaFuzzyPrepareBuffers(
  TagCount: LongInt;
  NameBytesLen: LongInt;
  out OutIds: PLongInt;
  out OutTypes: PByte;
  out OutCounts: PLongInt;
  out OutOffsets: PLongInt;
  out OutNameBytes: PByte
): Boolean;
begin
  MetaFuzzyCoreEnsureLuts;
  OutIds := nil;
  OutTypes := nil;
  OutCounts := nil;
  OutOffsets := nil;
  OutNameBytes := nil;
  MetaFuzzyClear;

  if (TagCount <= 0) or (NameBytesLen < 0) or (TagCount > 2000000) then
    Exit(False);

  FRawIds := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FRawTypes := PByte(RawAlloc(PtrUInt(TagCount)));
  FRawCounts := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FRawOffsets := PLongInt(RawAlloc(PtrUInt(TagCount + 1) * SizeOf(LongInt)));
  FRawNameBytes := PByte(RawAlloc(PtrUInt(NameBytesLen)));

  if (FRawIds = nil) or (FRawTypes = nil) or (FRawCounts = nil) or
     (FRawOffsets = nil) or (FRawNameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(False);
  end;

  OutIds := FRawIds;
  OutTypes := FRawTypes;
  OutCounts := FRawCounts;
  OutOffsets := FRawOffsets;
  OutNameBytes := FRawNameBytes;
  Result := True;
end;

function MetaFuzzyFinalizeBuffers(TagCount: LongInt; NameBytesLen: LongInt): LongInt;
var
  BucketCounts, WriteCursors: array[0..BUCKET_COUNT - 1] of LongInt;
  Order: PLongInt;
  I, B, RawIdx, Off, NextOff, NLen, FoldedLen, OutOff, K, TVal: LongInt;
  Rec: PTagHotRec;
  DstLower, SrcPtr: PByte;
  P: Pointer;
begin
  MetaFuzzyCoreEnsureLuts;
  if (TagCount <= 0) or (TagCount > 2000000) or (FRawIds = nil) or (FRawTypes = nil) or
     (FRawCounts = nil) or (FRawOffsets = nil) or (FRawNameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  for I := 0 to TagCount do
  begin
    Off := FRawOffsets[I];
    if (Off < 0) or (Off > NameBytesLen) or ((I > 0) and (Off < FRawOffsets[I - 1])) then
    begin
      MetaFuzzyClear;
      Exit(0);
    end;
  end;

  for B := 0 to BUCKET_COUNT - 1 do
    BucketCounts[B] := 0;

  for I := 0 to TagCount - 1 do
  begin
    TVal := LongInt(FRawTypes[I]);
    if (TVal >= 0) and (TVal < OTHER_BUCKET) then
      B := TVal
    else
      B := OTHER_BUCKET;
    Inc(BucketCounts[B]);
  end;

  OutOff := 0;
  for B := 0 to BUCKET_COUNT - 1 do
  begin
    FTypeStarts[B] := OutOff;
    WriteCursors[B] := OutOff;
    Inc(OutOff, BucketCounts[B]);
    FTypeEnds[B] := OutOff;
  end;

  Order := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  if Order = nil then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  for I := 0 to TagCount - 1 do
  begin
    TVal := LongInt(FRawTypes[I]);
    if (TVal >= 0) and (TVal < OTHER_BUCKET) then
      B := TVal
    else
      B := OTHER_BUCKET;
    Order[WriteCursors[B]] := I;
    Inc(WriteCursors[B]);
  end;

  for B := 0 to BUCKET_COUNT - 1 do
  begin
    if FTypeEnds[B] - FTypeStarts[B] > 1 then
      SortBucketByCountDesc(Order, FTypeStarts[B], FTypeEnds[B] - 1, FRawCounts, FRawIds);
  end;

  FHotRecs := PTagHotRec(RawAlloc(PtrUInt(TagCount) * SizeOf(TTagHotRec)));
  FOrderedIds := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FOrderedCounts := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FOrderedTypes := PByte(RawAlloc(PtrUInt(TagCount)));
  FOrderedLowerBytes := PByte(RawAlloc(PtrUInt(NameBytesLen)));

  if (FHotRecs = nil) or (FOrderedIds = nil) or (FOrderedCounts = nil) or
     (FOrderedTypes = nil) or (FOrderedLowerBytes = nil) then
  begin
    P := Order; RawFree(P);
    MetaFuzzyClear;
    Exit(0);
  end;

  OutOff := 0;
  for I := 0 to TagCount - 1 do
  begin
    RawIdx := Order[I];
    FOrderedIds[I] := FRawIds[RawIdx];
    FOrderedCounts[I] := FRawCounts[RawIdx];
    FOrderedTypes[I] := FRawTypes[RawIdx];

    Off := FRawOffsets[RawIdx];
    NextOff := FRawOffsets[RawIdx + 1];
    if (Off < 0) or (NextOff < Off) or (NextOff > NameBytesLen) then
      NLen := 0
    else
      NLen := NextOff - Off;
    if NLen > 65535 then
      NLen := 65535;

    Rec := @FHotRecs[I];
    Rec^.NameOff := OutOff;
    if (NLen > 0) and (OutOff < NameBytesLen) then
    begin
      SrcPtr := @FRawNameBytes[Off];
      DstLower := @FOrderedLowerBytes[OutOff];
      FoldedLen := MetaFuzzyFoldUtf8Lower(SrcPtr, NLen, DstLower, NameBytesLen - OutOff);
      if FoldedLen > 65535 then
        FoldedLen := 65535;
      Rec^.NameLen := Word(FoldedLen);
      if FoldedLen > 0 then
      begin
        Rec^.Mask := MetaFuzzyComputeMask(DstLower, FoldedLen);
        Rec^.FirstChar := DstLower[0];
        if FoldedLen >= 2 then
          Rec^.SecondChar := DstLower[1]
        else
          Rec^.SecondChar := 0;
        Inc(OutOff, FoldedLen);
      end
      else
      begin
        Rec^.Mask := 0;
        Rec^.FirstChar := 0;
        Rec^.SecondChar := 0;
      end;
    end
    else
    begin
      Rec^.NameLen := 0;
      Rec^.Mask := 0;
      Rec^.FirstChar := 0;
      Rec^.SecondChar := 0;
    end;
  end;

  P := Order; RawFree(P);
  FreeRawStaging;
  FTagCount := TagCount;

  { Build O(1) open-addressing hash index for global IDF count lookups }
  K := 16;
  while (K < TagCount * 2) and (K < (1 shl 22)) do
    K := K shl 1;
  FHashSlots := PLongInt(RawAlloc(PtrUInt(K) * SizeOf(LongInt)));
  if FHashSlots <> nil then
  begin
    FHashMask := K - 1;
    RawFillByte(FHashSlots, PtrUInt(K) * SizeOf(LongInt), $FF);
    for I := 0 to TagCount - 1 do
    begin
      if I >= K - 1 then
        Break;
      Rec := @FHotRecs[I];
      NLen := LongInt(Rec^.NameLen);
      if NLen <= 0 then
        Continue;
      Off := LongInt(HashTypeAndLower(FOrderedTypes[I], @FOrderedLowerBytes[Rec^.NameOff], NLen)) and FHashMask;
      while FHashSlots[Off] >= 0 do
        Off := (Off + 1) and FHashMask;
      FHashSlots[Off] := I;
    end;
  end
  else
    FHashMask := 0;

  Result := FTagCount;
end;

function MetaFuzzyLoad(
  Ids: PLongInt;
  Types: PByte;
  Counts: PLongInt;
  NameOffsets: PLongInt;
  TagCount: LongInt;
  NameBytes: PByte;
  NameBytesLen: LongInt
): LongInt;
var
  DstIds, DstCounts, DstOffsets: PLongInt;
  DstTypes, DstNameBytes: PByte;
begin
  if (Ids = nil) or (Types = nil) or (Counts = nil) or (NameOffsets = nil) or (NameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;
  if not MetaFuzzyPrepareBuffers(TagCount, NameBytesLen, DstIds, DstTypes, DstCounts, DstOffsets, DstNameBytes) then
    Exit(0);

  RawCopyBytes(DstIds, Ids, PtrUInt(TagCount) * SizeOf(LongInt));
  RawCopyBytes(DstTypes, Types, PtrUInt(TagCount));
  RawCopyBytes(DstCounts, Counts, PtrUInt(TagCount) * SizeOf(LongInt));
  RawCopyBytes(DstOffsets, NameOffsets, PtrUInt(TagCount + 1) * SizeOf(LongInt));
  if NameBytesLen > 0 then
    RawCopyBytes(DstNameBytes, NameBytes, PtrUInt(NameBytesLen));

  Result := MetaFuzzyFinalizeBuffers(TagCount, NameBytesLen);
end;

procedure ScanTagBucket(
  constref PQ: TMetaPreparedQuery;
  StartIdx, EndIdx, TypeFilter, MinCount, Limit: LongInt;
  Heap: PMetaTopHeapEntry;
  var HeapSize: LongInt
);
var
  HotRecs: PTagHotRec;
  OrderedCounts, OrderedIds: PLongInt;
  OrderedTypes, OrderedLower: PByte;
  CheckExactType: Boolean;
  I, CandLen, BaseScore, PopBoost, TotalScore, MinBaseNeeded: LongInt;
  Rec: PTagHotRec;
  Entry: TMetaTopHeapEntry;
begin
  HotRecs := FHotRecs;
  OrderedCounts := FOrderedCounts;
  OrderedIds := FOrderedIds;
  OrderedTypes := FOrderedTypes;
  OrderedLower := FOrderedLowerBytes;
  CheckExactType := TypeFilter >= OTHER_BUCKET;

  for I := StartIdx to EndIdx - 1 do
  begin
    if (MinCount > 0) and (OrderedCounts[I] < MinCount) then
      Break;
    if CheckExactType and (LongInt(OrderedTypes[I]) <> TypeFilter) then
      Continue;

    Rec := @HotRecs[I];
    CandLen := LongInt(Rec^.NameLen);
    if not MetaFuzzyPrefilterPass(PQ, Rec^.Mask, CandLen, META_PROFILE_SHORT_TAG) then
      Continue;

    PopBoost := MetaFuzzyLogPopBoost(OrderedCounts[I]);
    if HeapSize = Limit then
    begin
      MinBaseNeeded := Heap[0].Score - PopBoost - 1;
      if MinBaseNeeded < 0 then
        MinBaseNeeded := 0;
    end
    else
      MinBaseNeeded := 0;

    BaseScore := MetaHybridScoreCandidate(
      PQ,
      @OrderedLower[Rec^.NameOff],
      CandLen,
      nil,
      META_PROFILE_SHORT_TAG,
      MinBaseNeeded
    );
    if BaseScore <= 0 then
      Continue;

    TotalScore := BaseScore + PopBoost;
    if (HeapSize = Limit) and (TotalScore < Heap[0].Score) then
      Continue;

    Entry.Score := TotalScore;
    Entry.TieA := OrderedCounts[I];
    Entry.TieB := OrderedIds[I];
    Entry.Id := OrderedIds[I];
    MetaHeapPushTopK(Heap, HeapSize, Limit, Entry);
  end;
end;

function MetaFuzzySearchScored(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt;
  OutBaseScores: PLongInt
): LongInt;
var
  PQ: TMetaPreparedQuery;
  Heap: array[0..META_FUZZY_MAX_RESULTS - 1] of TMetaTopHeapEntry;
  HeapSize, BIdx, Bucket, TargetBucket, StartIdx, EndIdx, I, BaseScore: LongInt;
begin
  MetaFuzzyCoreEnsureLuts;
  if (FTagCount <= 0) or (FHotRecs = nil) or (QueryUtf8 = nil) or (OutIds = nil) or (Limit <= 0) then
    Exit(0);

  if Limit > META_FUZZY_MAX_RESULTS then
    Limit := META_FUZZY_MAX_RESULTS;

  if not MetaFuzzyPrepareQuery(QueryUtf8, QueryLen, PQ) then
    Exit(0);

  HeapSize := 0;

  if TypeFilter >= 0 then
  begin
    TargetBucket := TypeFilter;
    if TargetBucket >= OTHER_BUCKET then
      TargetBucket := OTHER_BUCKET;
    StartIdx := FTypeStarts[TargetBucket];
    EndIdx := FTypeEnds[TargetBucket];
    if StartIdx < EndIdx then
      ScanTagBucket(PQ, StartIdx, EndIdx, TypeFilter, MinCount, Limit, @Heap[0], HeapSize);
  end
  else
  begin
    for BIdx := 0 to BUCKET_COUNT - 1 do
    begin
      Bucket := SCAN_ORDER[BIdx];
      StartIdx := FTypeStarts[Bucket];
      EndIdx := FTypeEnds[Bucket];
      if StartIdx < EndIdx then
        ScanTagBucket(PQ, StartIdx, EndIdx, TypeFilter, MinCount, Limit, @Heap[0], HeapSize);
    end;
  end;

  MetaHeapSortDesc(@Heap[0], HeapSize);
  for I := 0 to HeapSize - 1 do
  begin
    OutIds[I] := Heap[I].Id;
    if OutBaseScores <> nil then
    begin
      BaseScore := Heap[I].Score - MetaFuzzyLogPopBoost(Heap[I].TieA);
      if BaseScore < 0 then
        BaseScore := 0;
      OutBaseScores[I] := BaseScore;
    end;
  end;
  Result := HeapSize;
end;

function MetaFuzzySearch(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt;
begin
  Result := MetaFuzzySearchScored(QueryUtf8, QueryLen, TypeFilter, MinCount, Limit, OutIds, nil);
end;

function LookupExactTypeCount(
  TagTypeId: Byte;
  LowerPtr: PByte;
  NameLen: LongInt;
  NameMask: QWord
): LongInt;
var
  Slot, Idx, Probes: LongInt;
  Rec: PTagHotRec;
begin
  Result := -1;
  if (FTagCount <= 0) or (FHashSlots = nil) or (FHotRecs = nil) or
     (FHashMask <= 0) or (LowerPtr = nil) or (NameLen <= 0) or (NameLen > 65535) then
    Exit(-1);

  Slot := LongInt(HashTypeAndLower(TagTypeId, LowerPtr, NameLen)) and FHashMask;
  Probes := 0;
  while Probes <= FHashMask do
  begin
    Idx := FHashSlots[Slot];
    if Idx < 0 then
      Exit(-1);
    Rec := @FHotRecs[Idx];
    if (FOrderedTypes[Idx] = TagTypeId) and
       (LongInt(Rec^.NameLen) = NameLen) and
       (Rec^.Mask = NameMask) and
       RawBytesEqual(@FOrderedLowerBytes[Rec^.NameOff], LowerPtr, NameLen) then
      Exit(FOrderedCounts[Idx]);
    Slot := (Slot + 1) and FHashMask;
    Inc(Probes);
  end;
end;

function MetaFuzzyLookupGlobalCount(
  TagTypeId: Byte;
  LowerPtr: PByte;
  NameLen: LongInt;
  NameMask: QWord
): LongInt;
var
  FoldBuf: array[0..255] of Byte;
  LookupPtr: PByte;
  LookupLen: LongInt;
  LookupMask: QWord;
begin
  if (FTagCount <= 0) or (LowerPtr = nil) or (NameLen <= 0) then
    Exit(-1);
  MetaFuzzyCoreEnsureLuts;
  if NameLen <= SizeOf(FoldBuf) then
  begin
    LookupLen := MetaFuzzyFoldUtf8Lower(LowerPtr, NameLen, @FoldBuf[0], SizeOf(FoldBuf));
    if LookupLen <= 0 then
      Exit(-1);
    LookupPtr := @FoldBuf[0];
    LookupMask := MetaFuzzyComputeMask(LookupPtr, LookupLen);
  end
  else
  begin
    LookupPtr := LowerPtr;
    LookupLen := NameLen;
    LookupMask := NameMask;
  end;
  Result := LookupExactTypeCount(TagTypeId, LookupPtr, LookupLen, LookupMask);
  if (Result < 0) and (TagTypeId <> 3) then
    Result := LookupExactTypeCount(3, LookupPtr, LookupLen, LookupMask);
end;

end.
