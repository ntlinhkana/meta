unit meta_fuzzy_tags;

{$mode objfpc}{$H+}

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

implementation

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; C: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
{$endif}

const
  NUM_TYPE_BUCKETS = 8;
  MAX_QUERY_TOKENS = 3;
  STRONG_COLLISION_SCORE = 8100;

  ASCII_LOWER_LUT: array[0..255] of Byte = (
    0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
    16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
    32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47,
    48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63,
    64, 97, 98, 99, 100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111,
    112, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122, 91, 92, 93, 94, 95,
    96, 97, 98, 99, 100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111,
    112, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122, 123, 124, 125, 126, 127,
    128, 129, 130, 131, 132, 133, 134, 135, 136, 137, 138, 139, 140, 141, 142, 143,
    144, 145, 146, 147, 148, 149, 150, 151, 152, 153, 154, 155, 156, 157, 158, 159,
    160, 161, 162, 163, 164, 165, 166, 167, 168, 169, 170, 171, 172, 173, 174, 175,
    176, 177, 178, 179, 180, 181, 182, 183, 184, 185, 186, 187, 188, 189, 190, 191,
    192, 193, 194, 195, 196, 197, 198, 199, 200, 201, 202, 203, 204, 205, 206, 207,
    208, 209, 210, 211, 212, 213, 214, 215, 216, 217, 218, 219, 220, 221, 222, 223,
    224, 225, 226, 227, 228, 229, 230, 231, 232, 233, 234, 235, 236, 237, 238, 239,
    240, 241, 242, 243, 244, 245, 246, 247, 248, 249, 250, 251, 252, 253, 254, 255
  );

  WORD_SEP_LUT: array[0..255] of Byte = (
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 1, 1,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
  );

  CHAR_BIT_IDX_LUT: array[0..255] of ShortInt = (
    -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
    -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
    -1, 36, 37, 38, 39, 40, 41, 42, -1, 43, 44, 45, 46, -1, -1, -1,
    26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 47, 48, 49, 50, 51, 52,
    53, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
    15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 54, 55, 56, 57, -1,
    58, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
    15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 59, 60, 61, 62, 63,
    36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51,
    52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 36, 37, 38, 39,
    40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55,
    56, 57, 58, 59, 60, 61, 62, 63, 36, 37, 38, 39, 40, 41, 42, 43,
    44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59,
    60, 61, 62, 63, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47,
    48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63,
    36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51
  );

type
  PQWord = ^QWord;
  THeapKeyArray = array[0..META_FUZZY_MAX_RESULTS - 1] of QWord;
  THeapIdArray = array[0..META_FUZZY_MAX_RESULTS - 1] of LongInt;
  THeapTypeArray = array[0..META_FUZZY_MAX_RESULTS - 1] of Byte;
  TTokenSliceArray = array[0..MAX_QUERY_TOKENS - 1] of LongInt;

var
  FTagCount: LongInt = 0;
  FNameBytesLen: LongInt = 0;
  FRawIds: PLongInt = nil;
  FRawTypes: PByte = nil;
  FRawCounts: PLongInt = nil;
  FRawOffsets: PLongInt = nil;
  FRawNameBytes: PByte = nil;

  FTagIds: PLongInt = nil;
  FTagTypes: PByte = nil;
  FTagCounts: PLongInt = nil;
  FNameOffsets: PLongInt = nil;
  FNameLens: PLongInt = nil;
  FNameBytes: PByte = nil;
  FNameMasks: PQWord = nil;
  FBucketStarts: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;
  FBucketEnds: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;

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

procedure RawCopy(Src: Pointer; Dst: Pointer; Bytes: SizeInt); inline;
begin
  if Bytes <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(Dst, Src, PtrUInt(Bytes));
{$else}
  Move(Src^, Dst^, Bytes);
{$endif}
end;

function AbsI(X: LongInt): LongInt; inline;
begin
  if X < 0 then
    Result := -X
  else
    Result := X;
end;

function ClampBucket(RawType: Byte): LongInt; inline;
begin
  if RawType < NUM_TYPE_BUCKETS then
    Result := LongInt(RawType)
  else
    Result := NUM_TYPE_BUCKETS - 1;
end;

function ComputeBitmask64(Buf: PByte; Len: LongInt): QWord; inline;
var
  I: LongInt;
  BitIdx: ShortInt;
  M: QWord;
begin
  M := 0;
  for I := 0 to Len - 1 do
  begin
    BitIdx := CHAR_BIT_IDX_LUT[Buf[I]];
    if BitIdx >= 0 then
      M := M or (QWord(1) shl BitIdx);
  end;
  Result := M;
end;

procedure ClearRawStaging;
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
  FNameBytesLen := 0;
  ClearRawStaging;
  P := FTagIds; RawFree(P); FTagIds := nil;
  P := FTagTypes; RawFree(P); FTagTypes := nil;
  P := FTagCounts; RawFree(P); FTagCounts := nil;
  P := FNameOffsets; RawFree(P); FNameOffsets := nil;
  P := FNameLens; RawFree(P); FNameLens := nil;
  P := FNameBytes; RawFree(P); FNameBytes := nil;
  P := FNameMasks; RawFree(P); FNameMasks := nil;
  for B := 0 to NUM_TYPE_BUCKETS - 1 do
  begin
    FBucketStarts[B] := 0;
    FBucketEnds[B] := 0;
  end;
end;

function MetaFuzzyCount: LongInt;
begin
  Result := FTagCount;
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
  OutIds := nil;
  OutTypes := nil;
  OutCounts := nil;
  OutOffsets := nil;
  OutNameBytes := nil;
  MetaFuzzyClear;

  if (TagCount <= 0) or (NameBytesLen < 0) or (TagCount > 5000000) then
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

function RawIndexIsAfter(AIdx, BIdx: LongInt; RawCounts, RawIds: PLongInt): Boolean; inline;
var
  CA, CB: LongInt;
begin
  CA := RawCounts[AIdx];
  CB := RawCounts[BIdx];
  if CA <> CB then
    Exit(CA < CB);
  Result := RawIds[AIdx] > RawIds[BIdx];
end;

procedure SortBucketIndicesDesc(Indices: PLongInt; StartIdx, Count: LongInt; RawCounts, RawIds: PLongInt);
var
  HeapSize, Root, Child, SwapIdx, I, Tmp: LongInt;
begin
  if Count <= 1 then
    Exit;

  for I := (Count div 2) - 1 downto 0 do
  begin
    Root := I;
    while True do
    begin
      Child := (Root shl 1) + 1;
      if Child >= Count then
        Break;
      SwapIdx := Root;
      if RawIndexIsAfter(Indices[StartIdx + Child], Indices[StartIdx + SwapIdx], RawCounts, RawIds) then
        SwapIdx := Child;
      if (Child + 1 < Count) and
         RawIndexIsAfter(Indices[StartIdx + Child + 1], Indices[StartIdx + SwapIdx], RawCounts, RawIds) then
        SwapIdx := Child + 1;
      if SwapIdx = Root then
        Break;
      Tmp := Indices[StartIdx + Root];
      Indices[StartIdx + Root] := Indices[StartIdx + SwapIdx];
      Indices[StartIdx + SwapIdx] := Tmp;
      Root := SwapIdx;
    end;
  end;

  HeapSize := Count;
  while HeapSize > 1 do
  begin
    Dec(HeapSize);
    Tmp := Indices[StartIdx];
    Indices[StartIdx] := Indices[StartIdx + HeapSize];
    Indices[StartIdx + HeapSize] := Tmp;

    Root := 0;
    while True do
    begin
      Child := (Root shl 1) + 1;
      if Child >= HeapSize then
        Break;
      SwapIdx := Root;
      if RawIndexIsAfter(Indices[StartIdx + Child], Indices[StartIdx + SwapIdx], RawCounts, RawIds) then
        SwapIdx := Child;
      if (Child + 1 < HeapSize) and
         RawIndexIsAfter(Indices[StartIdx + Child + 1], Indices[StartIdx + SwapIdx], RawCounts, RawIds) then
        SwapIdx := Child + 1;
      if SwapIdx = Root then
        Break;
      Tmp := Indices[StartIdx + Root];
      Indices[StartIdx + Root] := Indices[StartIdx + SwapIdx];
      Indices[StartIdx + SwapIdx] := Tmp;
      Root := SwapIdx;
    end;
  end;
end;

function MetaFuzzyFinalizeBuffers(TagCount: LongInt; NameBytesLen: LongInt): LongInt;
var
  BucketCounts: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;
  BucketCursor: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;
  Order: PLongInt;
  OrderPtr: Pointer;
  I, B, Src, StartOff, EndOff, SegLen, Cursor, K: LongInt;
  LB: Byte;
  BitIdx: ShortInt;
  Mask: QWord;
begin
  if (TagCount <= 0) or (NameBytesLen < 0) or (FRawIds = nil) or (FRawTypes = nil) or
     (FRawCounts = nil) or (FRawOffsets = nil) or (FRawNameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  FTagIds := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FTagTypes := PByte(RawAlloc(PtrUInt(TagCount)));
  FTagCounts := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FNameOffsets := PLongInt(RawAlloc(PtrUInt(TagCount + 1) * SizeOf(LongInt)));
  FNameLens := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FNameBytes := PByte(RawAlloc(PtrUInt(NameBytesLen)));
  FNameMasks := PQWord(RawAlloc(PtrUInt(TagCount) * SizeOf(QWord)));
  Order := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));

  if (FTagIds = nil) or (FTagTypes = nil) or (FTagCounts = nil) or
     (FNameOffsets = nil) or (FNameLens = nil) or (FNameBytes = nil) or
     (FNameMasks = nil) or (Order = nil) then
  begin
    OrderPtr := Order;
    RawFree(OrderPtr);
    MetaFuzzyClear;
    Exit(0);
  end;

  for B := 0 to NUM_TYPE_BUCKETS - 1 do
    BucketCounts[B] := 0;

  for I := 0 to TagCount - 1 do
    Inc(BucketCounts[ClampBucket(FRawTypes[I])]);

  Cursor := 0;
  for B := 0 to NUM_TYPE_BUCKETS - 1 do
  begin
    FBucketStarts[B] := Cursor;
    BucketCursor[B] := Cursor;
    Inc(Cursor, BucketCounts[B]);
    FBucketEnds[B] := Cursor;
  end;

  for I := 0 to TagCount - 1 do
  begin
    B := ClampBucket(FRawTypes[I]);
    Order[BucketCursor[B]] := I;
    Inc(BucketCursor[B]);
  end;

  for B := 0 to NUM_TYPE_BUCKETS - 1 do
    SortBucketIndicesDesc(Order, FBucketStarts[B], BucketCounts[B], FRawCounts, FRawIds);

  Cursor := 0;
  for I := 0 to TagCount - 1 do
  begin
    Src := Order[I];
    FTagIds[I] := FRawIds[Src];
    FTagTypes[I] := FRawTypes[Src];
    FTagCounts[I] := FRawCounts[Src];
    FNameOffsets[I] := Cursor;

    StartOff := FRawOffsets[Src];
    EndOff := FRawOffsets[Src + 1];
    if (StartOff < 0) or (EndOff < StartOff) or (EndOff > NameBytesLen) then
    begin
      FNameLens[I] := 0;
      FNameMasks[I] := 0;
    end
    else
    begin
      SegLen := EndOff - StartOff;
      if Cursor + SegLen > NameBytesLen then
        SegLen := NameBytesLen - Cursor;
      if SegLen > 0 then
      begin
        Mask := 0;
        for K := 0 to SegLen - 1 do
        begin
          LB := ASCII_LOWER_LUT[FRawNameBytes[StartOff + K]];
          FNameBytes[Cursor + K] := LB;
          BitIdx := CHAR_BIT_IDX_LUT[LB];
          if BitIdx >= 0 then
            Mask := Mask or (QWord(1) shl BitIdx);
        end;
        FNameLens[I] := SegLen;
        FNameMasks[I] := Mask;
        Inc(Cursor, SegLen);
      end
      else
      begin
        FNameLens[I] := 0;
        FNameMasks[I] := 0;
      end;
    end;
  end;
  FNameOffsets[TagCount] := Cursor;

  OrderPtr := Order;
  RawFree(OrderPtr);
  ClearRawStaging;

  FTagCount := TagCount;
  FNameBytesLen := Cursor;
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
  if (TagCount <= 0) or (Ids = nil) or (Types = nil) or (Counts = nil) or
     (NameOffsets = nil) or (NameBytes = nil) or (NameBytesLen < 0) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  if not MetaFuzzyPrepareBuffers(TagCount, NameBytesLen, DstIds, DstTypes, DstCounts, DstOffsets, DstNameBytes) then
    Exit(0);

  RawCopy(Ids, DstIds, SizeInt(TagCount) * SizeOf(LongInt));
  RawCopy(Types, DstTypes, SizeInt(TagCount));
  RawCopy(Counts, DstCounts, SizeInt(TagCount) * SizeOf(LongInt));
  RawCopy(NameOffsets, DstOffsets, SizeInt(TagCount + 1) * SizeOf(LongInt));
  if NameBytesLen > 0 then
    RawCopy(NameBytes, DstNameBytes, SizeInt(NameBytesLen));

  Result := MetaFuzzyFinalizeBuffers(TagCount, NameBytesLen);
end;

function BytesEqualAt(A: PByte; B: PByte; Len: LongInt): Boolean; inline;
var
  I: LongInt;
begin
  for I := 0 to Len - 1 do
  begin
    if A[I] <> B[I] then
      Exit(False);
  end;
  Result := True;
end;

function FindSubstringPos(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt;
var
  I, MaxStart, FirstMidWord: LongInt;
  FirstByte: Byte;
begin
  if (QueryLen <= 0) or (QueryLen > NameLen) then
    Exit(-1);
  FirstByte := QueryPtr[0];
  MaxStart := NameLen - QueryLen;
  FirstMidWord := -1;
  for I := 0 to MaxStart do
  begin
    if (NamePtr[I] = FirstByte) and BytesEqualAt(@NamePtr[I], QueryPtr, QueryLen) then
    begin
      if (I = 0) or (WORD_SEP_LUT[NamePtr[I - 1]] <> 0) then
        Exit(I);
      if FirstMidWord < 0 then
        FirstMidWord := I;
    end;
  end;
  Result := FirstMidWord;
end;

function IsWithinOneEdit(A: PByte; ALen: LongInt; B: PByte; BLen: LongInt): Boolean;
var
  Diff, I, J, Edits: LongInt;
begin
  Diff := ALen - BLen;
  if (Diff > 1) or (Diff < -1) then
    Exit(False);
  I := 0;
  J := 0;
  Edits := 0;
  while (I < ALen) and (J < BLen) do
  begin
    if A[I] = B[J] then
    begin
      Inc(I);
      Inc(J);
    end
    else
    begin
      Inc(Edits);
      if Edits > 1 then
        Exit(False);
      if (ALen = BLen) and (I + 1 < ALen) and (A[I + 1] = B[J]) and (A[I] = B[J + 1]) then
      begin
        Inc(I, 2);
        Inc(J, 2);
      end
      else if ALen > BLen then
        Inc(I)
      else if BLen > ALen then
        Inc(J)
      else
      begin
        Inc(I);
        Inc(J);
      end;
    end;
  end;
  if (I < ALen) or (J < BLen) then
    Inc(Edits);
  Result := Edits <= 1;
end;

function MatchMultiTokenScore(
  NamePtr: PByte;
  NameLen: LongInt;
  QueryPtr: PByte;
  QueryLen: LongInt;
  TokenCount: LongInt;
  const TokOff, TokLen: TTokenSliceArray
): LongInt;
var
  T, Pos, BoundaryHits, TotalPos, Base, Penalty: LongInt;
begin
  if TokenCount < 2 then
    Exit(0);
  BoundaryHits := 0;
  TotalPos := 0;
  for T := 0 to TokenCount - 1 do
  begin
    Pos := FindSubstringPos(NamePtr, NameLen, @QueryPtr[TokOff[T]], TokLen[T]);
    if Pos < 0 then
      Exit(0);
    Inc(TotalPos, Pos);
    if (Pos = 0) or (WORD_SEP_LUT[NamePtr[Pos - 1]] <> 0) then
      Inc(BoundaryHits);
  end;
  if BoundaryHits = TokenCount then
    Base := 6400
  else
    Base := 5100;
  Penalty := TotalPos * 4 + AbsI(NameLen - QueryLen) * 2;
  if Penalty > 400 then
    Penalty := 400;
  Result := Base - Penalty;
  if Result < 4500 then
    Result := 4500;
end;

function MatchSubsequenceScore(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt;
var
  Ni, Qi, FirstPos, PrevPos, Consecutive, WordStarts, Gaps: LongInt;
  Score: LongInt;
begin
  if (QueryLen < 2) or (QueryLen > NameLen) then
    Exit(0);
  Qi := 0;
  FirstPos := -1;
  PrevPos := -2;
  Consecutive := 0;
  WordStarts := 0;
  Gaps := 0;

  for Ni := 0 to NameLen - 1 do
  begin
    if NamePtr[Ni] = QueryPtr[Qi] then
    begin
      if FirstPos < 0 then
        FirstPos := Ni
      else
      begin
        if Ni = PrevPos + 1 then
          Inc(Consecutive)
        else
          Inc(Gaps, Ni - PrevPos - 1);
      end;
      if (Ni = 0) or (WORD_SEP_LUT[NamePtr[Ni - 1]] <> 0) then
        Inc(WordStarts);
      PrevPos := Ni;
      Inc(Qi);
      if Qi = QueryLen then
        Break;
    end;
  end;

  if Qi < QueryLen then
    Exit(0);

  if WordStarts = QueryLen then
    Score := 4700
  else
    Score := 3200;

  Inc(Score, Consecutive * 80);
  Inc(Score, WordStarts * 90);
  Dec(Score, FirstPos * 12);
  Dec(Score, Gaps * 18);
  if Score < 1800 then
    Score := 1800;
  if Score > 4950 then
    Score := 4950;
  Result := Score;
end;

function MatchOneEditWordOrPrefix(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt;
var
  WordStart, I, WordLen: LongInt;
begin
  if QueryLen < 4 then
    Exit(0);

  if IsWithinOneEdit(NamePtr, NameLen, QueryPtr, QueryLen) then
    Exit(4200);

  if NameLen > QueryLen then
  begin
    if IsWithinOneEdit(NamePtr, QueryLen, QueryPtr, QueryLen) then
      Exit(3750);
    if (QueryLen + 1 <= NameLen) and IsWithinOneEdit(NamePtr, QueryLen + 1, QueryPtr, QueryLen) then
      Exit(3650);
  end;

  if (QueryLen >= 5) and (NameLen >= QueryLen - 1) then
  begin
    if IsWithinOneEdit(NamePtr, QueryLen - 1, QueryPtr, QueryLen) then
      Exit(3620);
  end;

  WordStart := 0;
  I := 0;
  while I <= NameLen do
  begin
    if (I = NameLen) or (WORD_SEP_LUT[NamePtr[I]] <> 0) then
    begin
      WordLen := I - WordStart;
      if (WordLen >= 3) and (AbsI(WordLen - QueryLen) <= 1) then
      begin
        if IsWithinOneEdit(@NamePtr[WordStart], WordLen, QueryPtr, QueryLen) then
          Exit(3600);
      end;
      WordStart := I + 1;
    end;
    Inc(I);
  end;

  Result := 0;
end;

function ScoreCandidateSlow(
  NamePtr: PByte;
  NameLen: LongInt;
  QueryPtr: PByte;
  QueryLen: LongInt;
  AllBitsPresent: Boolean;
  MinScoreFloor: LongInt;
  TokenCount: LongInt;
  const TokOff, TokLen: TTokenSliceArray
): LongInt;
var
  SubPos, Penalty, MultiScore, TypoScore, SubseqScore: LongInt;
begin
  if AllBitsPresent then
  begin
    if MinScoreFloor <= 7000 then
    begin
      SubPos := FindSubstringPos(NamePtr, NameLen, QueryPtr, QueryLen);
      if SubPos > 0 then
      begin
        Penalty := SubPos * 10 + (NameLen - QueryLen);
        if Penalty > 500 then
          Penalty := 500;
        if WORD_SEP_LUT[NamePtr[SubPos - 1]] <> 0 then
          Exit(7000 - Penalty)
        else
          Exit(5500 - Penalty);
      end;
    end;

    if (TokenCount >= 2) and (MinScoreFloor <= 6400) then
    begin
      MultiScore := MatchMultiTokenScore(NamePtr, NameLen, QueryPtr, QueryLen, TokenCount, TokOff, TokLen);
      if MultiScore > 0 then
        Exit(MultiScore);
    end;

    if MinScoreFloor > 4950 then
      Exit(0);

    if MinScoreFloor <= 4200 then
      TypoScore := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen)
    else
      TypoScore := 0;

    SubseqScore := MatchSubsequenceScore(NamePtr, NameLen, QueryPtr, QueryLen);
    if TypoScore >= SubseqScore then
      Exit(TypoScore)
    else
      Exit(SubseqScore);
  end
  else
  begin
    if MinScoreFloor > 4200 then
      Exit(0);
    Result := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen);
  end;
end;

function PackHeapKey(Score, Count: LongInt): QWord; inline;
var
  SafeCount: DWord;
begin
  if Count < 0 then
    SafeCount := 0
  else
    SafeCount := DWord(Count);
  Result := (QWord(DWord(Score)) shl 32) or QWord(SafeCount);
end;

function KeyIsBetter(KeyA: QWord; IdA: LongInt; KeyB: QWord; IdB: LongInt): Boolean; inline;
begin
  if KeyA <> KeyB then
    Exit(KeyA > KeyB);
  Result := IdA < IdB;
end;

procedure HeapSiftDown(
  var Keys: THeapKeyArray;
  var Ids: THeapIdArray;
  var Types: THeapTypeArray;
  HeapSize, StartIdx: LongInt
);
var
  Idx, Left, Right, Worst: LongInt;
  TmpKey: QWord;
  TmpId: LongInt;
  TmpType: Byte;
begin
  Idx := StartIdx;
  while True do
  begin
    Left := (Idx shl 1) + 1;
    if Left >= HeapSize then
      Break;
    Right := Left + 1;
    Worst := Left;
    if (Right < HeapSize) and KeyIsBetter(Keys[Left], Ids[Left], Keys[Right], Ids[Right]) then
      Worst := Right;
    if KeyIsBetter(Keys[Idx], Ids[Idx], Keys[Worst], Ids[Worst]) then
    begin
      TmpKey := Keys[Idx]; Keys[Idx] := Keys[Worst]; Keys[Worst] := TmpKey;
      TmpId := Ids[Idx]; Ids[Idx] := Ids[Worst]; Ids[Worst] := TmpId;
      TmpType := Types[Idx]; Types[Idx] := Types[Worst]; Types[Worst] := TmpType;
      Idx := Worst;
    end
    else
      Break;
  end;
end;

procedure HeapSiftUp(
  var Keys: THeapKeyArray;
  var Ids: THeapIdArray;
  var Types: THeapTypeArray;
  Idx: LongInt
);
var
  Parent: LongInt;
  TmpKey: QWord;
  TmpId: LongInt;
  TmpType: Byte;
begin
  while Idx > 0 do
  begin
    Parent := (Idx - 1) shr 1;
    if KeyIsBetter(Keys[Parent], Ids[Parent], Keys[Idx], Ids[Idx]) then
    begin
      TmpKey := Keys[Parent]; Keys[Parent] := Keys[Idx]; Keys[Idx] := TmpKey;
      TmpId := Ids[Parent]; Ids[Parent] := Ids[Idx]; Ids[Idx] := TmpId;
      TmpType := Types[Parent]; Types[Parent] := Types[Idx]; Types[Idx] := TmpType;
      Idx := Parent;
    end
    else
      Break;
  end;
end;

function SplitQueryTokens(
  QBuf: PByte;
  CleanLen: LongInt;
  out TokOff, TokLen: TTokenSliceArray
): LongInt;
var
  I, StartPos, Count: LongInt;
begin
  Count := 0;
  StartPos := 0;
  I := 0;
  while I <= CleanLen do
  begin
    if (I = CleanLen) or (WORD_SEP_LUT[QBuf[I]] <> 0) then
    begin
      if I > StartPos then
      begin
        if Count < MAX_QUERY_TOKENS then
        begin
          TokOff[Count] := StartPos;
          TokLen[Count] := I - StartPos;
          Inc(Count);
        end
        else
          Exit(0);
      end;
      StartPos := I + 1;
    end;
    Inc(I);
  end;
  Result := Count;
end;

function MetaFuzzySearch(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  TypeFilter: LongInt;
  MinCount: LongInt;
  Limit: LongInt;
  OutIds: PLongInt
): LongInt;
var
  QBuf: array[0..META_FUZZY_MAX_QUERY_LEN - 1] of Byte;
  TokOff, TokLen: TTokenSliceArray;
  TokenCount: LongInt;
  TrimStart, TrimEnd, CleanLen, ResultCount: LongInt;
  B, StartBucket, EndBucket, RangeStart, RangeEnd: LongInt;
  I, NameLen, Score, Penalty, HeapSize, MaxResults, MinHeapScore: LongInt;
  TagCount, TagId: LongInt;
  TagType: Byte;
  QMask, MissMask, CandKey: QWord;
  AllBitsPresent, AllowTypo, UseCrossTypeDiversity: Boolean;
  PIds, PCounts, POffsets, PLens: PLongInt;
  PTypes, PNameBase, NamePtr: PByte;
  PMasks: PQWord;
  HeapKeys: THeapKeyArray;
  HeapIds: THeapIdArray;
  HeapTypes: THeapTypeArray;
  BestCrossKeys: array[0..NUM_TYPE_BUCKETS - 1] of QWord;
  BestCrossIds: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;
  BestCrossPresent: array[0..NUM_TYPE_BUCKETS - 1] of Boolean;
  TypeCountsInHeap: array[0..NUM_TYPE_BUCKETS - 1] of LongInt;
  J, ReplaceIdx, ExistingBucket: LongInt;
  AlreadyInHeap: Boolean;
begin
  if (FTagCount <= 0) or (FTagIds = nil) or (FTagTypes = nil) or (FTagCounts = nil) or
     (FNameOffsets = nil) or (FNameLens = nil) or (FNameBytes = nil) or (FNameMasks = nil) or
     (OutIds = nil) or (Limit <= 0) or (QueryUtf8 = nil) or (QueryLen <= 0) then
    Exit(0);

  TrimStart := 0;
  TrimEnd := QueryLen - 1;
  while (TrimStart <= TrimEnd) and (QueryUtf8[TrimStart] <= 32) do
    Inc(TrimStart);
  while (TrimEnd >= TrimStart) and (QueryUtf8[TrimEnd] <= 32) do
    Dec(TrimEnd);
  if TrimStart > TrimEnd then
    Exit(0);

  CleanLen := TrimEnd - TrimStart + 1;
  if CleanLen > META_FUZZY_MAX_QUERY_LEN then
    CleanLen := META_FUZZY_MAX_QUERY_LEN;
  for I := 0 to CleanLen - 1 do
    QBuf[I] := ASCII_LOWER_LUT[QueryUtf8[TrimStart + I]];

  MaxResults := Limit;
  if MaxResults > META_FUZZY_MAX_RESULTS then
    MaxResults := META_FUZZY_MAX_RESULTS;

  QMask := ComputeBitmask64(@QBuf[0], CleanLen);
  AllowTypo := CleanLen >= 4;
  TokenCount := SplitQueryTokens(@QBuf[0], CleanLen, TokOff, TokLen);
  HeapSize := 0;
  MinHeapScore := 0;
  UseCrossTypeDiversity := (TypeFilter < 0) and (MaxResults >= 2);

  for B := 0 to NUM_TYPE_BUCKETS - 1 do
  begin
    BestCrossPresent[B] := False;
    BestCrossKeys[B] := 0;
    BestCrossIds[B] := 0;
  end;

  if (TypeFilter >= 0) and (TypeFilter < NUM_TYPE_BUCKETS) then
  begin
    StartBucket := TypeFilter;
    EndBucket := TypeFilter;
  end
  else if TypeFilter >= NUM_TYPE_BUCKETS then
    Exit(0)
  else
  begin
    StartBucket := 0;
    EndBucket := NUM_TYPE_BUCKETS - 1;
  end;

  PIds := FTagIds;
  PTypes := FTagTypes;
  PCounts := FTagCounts;
  POffsets := FNameOffsets;
  PLens := FNameLens;
  PNameBase := FNameBytes;
  PMasks := FNameMasks;

  for B := StartBucket to EndBucket do
  begin
    RangeStart := FBucketStarts[B];
    RangeEnd := FBucketEnds[B];
    for I := RangeStart to RangeEnd - 1 do
    begin
      TagCount := PCounts[I];
      if (MinCount > 0) and (TagCount < MinCount) then
        Break;

      MissMask := QMask and (not PMasks[I]);
      if MissMask <> 0 then
      begin
        if (not AllowTypo) or (MinHeapScore > 4200) or ((MissMask and (MissMask - 1)) <> 0) then
          Continue;
        AllBitsPresent := False;
      end
      else
        AllBitsPresent := True;

      NameLen := PLens[I];
      if NameLen <= 0 then
        Continue;
      NamePtr := @PNameBase[POffsets[I]];

      Score := 0;
      if AllBitsPresent then
      begin
        if (NameLen = CleanLen) and BytesEqualAt(NamePtr, @QBuf[0], CleanLen) then
          Score := 10000
        else if (NameLen > CleanLen) and BytesEqualAt(NamePtr, @QBuf[0], CleanLen) then
        begin
          Penalty := NameLen - CleanLen;
          if Penalty > 400 then
            Penalty := 400;
          Score := 8500 - Penalty;
        end
        else if MinHeapScore <= 7000 then
          Score := ScoreCandidateSlow(NamePtr, NameLen, @QBuf[0], CleanLen, True, MinHeapScore, TokenCount, TokOff, TokLen);
      end
      else
        Score := ScoreCandidateSlow(NamePtr, NameLen, @QBuf[0], CleanLen, False, MinHeapScore, TokenCount, TokOff, TokLen);

      if Score <= 0 then
        Continue;

      TagId := PIds[I];
      TagType := PTypes[I];
      CandKey := PackHeapKey(Score, TagCount);

      if UseCrossTypeDiversity and (Score >= STRONG_COLLISION_SCORE) then
      begin
        if (not BestCrossPresent[B]) or KeyIsBetter(CandKey, TagId, BestCrossKeys[B], BestCrossIds[B]) then
        begin
          BestCrossPresent[B] := True;
          BestCrossKeys[B] := CandKey;
          BestCrossIds[B] := TagId;
        end;
      end;

      if HeapSize < MaxResults then
      begin
        HeapKeys[HeapSize] := CandKey;
        HeapIds[HeapSize] := TagId;
        HeapTypes[HeapSize] := TagType;
        HeapSiftUp(HeapKeys, HeapIds, HeapTypes, HeapSize);
        Inc(HeapSize);
        if HeapSize = MaxResults then
          MinHeapScore := LongInt(HeapKeys[0] shr 32);
      end
      else if KeyIsBetter(CandKey, TagId, HeapKeys[0], HeapIds[0]) then
      begin
        HeapKeys[0] := CandKey;
        HeapIds[0] := TagId;
        HeapTypes[0] := TagType;
        HeapSiftDown(HeapKeys, HeapIds, HeapTypes, HeapSize, 0);
        MinHeapScore := LongInt(HeapKeys[0] shr 32);
      end;
    end;
  end;

  if UseCrossTypeDiversity and (HeapSize = MaxResults) then
  begin
    for B := 0 to NUM_TYPE_BUCKETS - 1 do
      TypeCountsInHeap[B] := 0;
    for J := 0 to HeapSize - 1 do
      Inc(TypeCountsInHeap[ClampBucket(HeapTypes[J])]);

    for B := 0 to NUM_TYPE_BUCKETS - 1 do
    begin
      if not BestCrossPresent[B] then
        Continue;
      AlreadyInHeap := False;
      for J := 0 to HeapSize - 1 do
      begin
        if HeapIds[J] = BestCrossIds[B] then
        begin
          AlreadyInHeap := True;
          Break;
        end;
      end;
      if AlreadyInHeap then
        Continue;

      ReplaceIdx := -1;
      for J := 0 to HeapSize - 1 do
      begin
        ExistingBucket := ClampBucket(HeapTypes[J]);
        if TypeCountsInHeap[ExistingBucket] > 1 then
        begin
          if (ReplaceIdx < 0) or KeyIsBetter(HeapKeys[ReplaceIdx], HeapIds[ReplaceIdx], HeapKeys[J], HeapIds[J]) then
            ReplaceIdx := J;
        end;
      end;

      if ReplaceIdx >= 0 then
      begin
        Dec(TypeCountsInHeap[ClampBucket(HeapTypes[ReplaceIdx])]);
        Inc(TypeCountsInHeap[B]);
        HeapKeys[ReplaceIdx] := BestCrossKeys[B];
        HeapIds[ReplaceIdx] := BestCrossIds[B];
        HeapTypes[ReplaceIdx] := Byte(B);
      end;
    end;

    for J := (HeapSize div 2) - 1 downto 0 do
      HeapSiftDown(HeapKeys, HeapIds, HeapTypes, HeapSize, J);
  end;

  ResultCount := HeapSize;
  for I := ResultCount - 1 downto 0 do
  begin
    OutIds[I] := HeapIds[0];
    Dec(HeapSize);
    if HeapSize > 0 then
    begin
      HeapKeys[0] := HeapKeys[HeapSize];
      HeapIds[0] := HeapIds[HeapSize];
      HeapTypes[0] := HeapTypes[HeapSize];
      HeapSiftDown(HeapKeys, HeapIds, HeapTypes, HeapSize, 0);
    end;
  end;

  Result := ResultCount;
end;

end.
