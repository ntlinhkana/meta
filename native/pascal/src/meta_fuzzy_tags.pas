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

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

type
  THeapEntry = record
    Score: LongInt;
    Count: LongInt;
    TagId: LongInt;
  end;

var
  FTagCount: LongInt = 0;
  FNameBytesLen: LongInt = 0;
  FTagIds: PLongInt = nil;
  FTagTypes: PByte = nil;
  FTagCounts: PLongInt = nil;
  FNameOffsets: PLongInt = nil;
  FNameBytes: PByte = nil;
  FNameMasks: PDWord = nil;

function RawAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX)}
  Result := c_malloc(Bytes);
{$else}
  GetMem(Result, Bytes);
{$endif}
end;

procedure RawFree(var P: Pointer); inline;
begin
  if P <> nil then
  begin
{$if defined(ANDROID) or defined(UNIX)}
    c_free(P);
{$else}
    FreeMem(P);
{$endif}
    P := nil;
  end;
end;

function AsciiLower(B: Byte): Byte; inline;
begin
  if (B >= Ord('A')) and (B <= Ord('Z')) then
    Result := B + 32
  else
    Result := B;
end;

function CharMaskBit(B: Byte): DWord; inline;
begin
  if (B >= Ord('a')) and (B <= Ord('z')) then
    Result := DWord(1) shl (B - Ord('a'))
  else if (B >= Ord('0')) and (B <= Ord('9')) then
    Result := DWord(1) shl 26
  else
    Result := 0;
end;

function IsWordSep(B: Byte): Boolean; inline;
begin
  Result :=
    (B = Ord(' ')) or
    (B = Ord('-')) or
    (B = Ord('_')) or
    (B = Ord('/')) or
    (B = Ord('(')) or
    (B = Ord('.'));
end;

function ComputeBitmask(Buf: PByte; Len: LongInt): DWord; inline;
var
  I: LongInt;
  M: DWord;
begin
  M := 0;
  for I := 0 to Len - 1 do
    M := M or CharMaskBit(Buf[I]);
  Result := M;
end;

procedure MetaFuzzyClear;
var
  P: Pointer;
begin
  FTagCount := 0;
  FNameBytesLen := 0;
  P := FTagIds; RawFree(P); FTagIds := nil;
  P := FTagTypes; RawFree(P); FTagTypes := nil;
  P := FTagCounts; RawFree(P); FTagCounts := nil;
  P := FNameOffsets; RawFree(P); FNameOffsets := nil;
  P := FNameBytes; RawFree(P); FNameBytes := nil;
  P := FNameMasks; RawFree(P); FNameMasks := nil;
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

  FTagIds := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FTagTypes := PByte(RawAlloc(PtrUInt(TagCount)));
  FTagCounts := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FNameOffsets := PLongInt(RawAlloc(PtrUInt(TagCount + 1) * SizeOf(LongInt)));
  FNameBytes := PByte(RawAlloc(PtrUInt(NameBytesLen)));
  FNameMasks := PDWord(RawAlloc(PtrUInt(TagCount) * SizeOf(DWord)));

  if (FTagIds = nil) or (FTagTypes = nil) or (FTagCounts = nil) or
     (FNameOffsets = nil) or (FNameBytes = nil) or (FNameMasks = nil) then
  begin
    MetaFuzzyClear;
    Exit(False);
  end;

  OutIds := FTagIds;
  OutTypes := FTagTypes;
  OutCounts := FTagCounts;
  OutOffsets := FNameOffsets;
  OutNameBytes := FNameBytes;
  Result := True;
end;

function MetaFuzzyFinalizeBuffers(TagCount: LongInt; NameBytesLen: LongInt): LongInt;
var
  I, StartOff, EndOff, SegLen: LongInt;
begin
  if (TagCount <= 0) or (NameBytesLen < 0) or (FTagIds = nil) or (FNameOffsets = nil) or
     (FNameBytes = nil) or (FNameMasks = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  for I := 0 to NameBytesLen - 1 do
    FNameBytes[I] := AsciiLower(FNameBytes[I]);

  for I := 0 to TagCount - 1 do
  begin
    StartOff := FNameOffsets[I];
    EndOff := FNameOffsets[I + 1];
    if (StartOff < 0) or (EndOff < StartOff) or (EndOff > NameBytesLen) then
    begin
      FNameOffsets[I] := 0;
      FNameOffsets[I + 1] := 0;
      FNameMasks[I] := 0;
    end
    else
    begin
      SegLen := EndOff - StartOff;
      if SegLen > 0 then
        FNameMasks[I] := ComputeBitmask(@FNameBytes[StartOff], SegLen)
      else
        FNameMasks[I] := 0;
    end;
  end;

  FTagCount := TagCount;
  FNameBytesLen := NameBytesLen;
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

  Move(Ids^, DstIds^, SizeInt(TagCount) * SizeOf(LongInt));
  Move(Types^, DstTypes^, SizeInt(TagCount));
  Move(Counts^, DstCounts^, SizeInt(TagCount) * SizeOf(LongInt));
  Move(NameOffsets^, DstOffsets^, SizeInt(TagCount + 1) * SizeOf(LongInt));
  if NameBytesLen > 0 then
    Move(NameBytes^, DstNameBytes^, SizeInt(NameBytesLen));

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

function FindSubstringPos(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt; inline;
var
  I, MaxStart: LongInt;
  FirstByte: Byte;
begin
  if (QueryLen <= 0) or (QueryLen > NameLen) then
    Exit(-1);
  FirstByte := QueryPtr[0];
  MaxStart := NameLen - QueryLen;
  for I := 0 to MaxStart do
  begin
    if (NamePtr[I] = FirstByte) and BytesEqualAt(@NamePtr[I], QueryPtr, QueryLen) then
      Exit(I);
  end;
  Result := -1;
end;

function IsWithinOneEdit(A: PByte; ALen: LongInt; B: PByte; BLen: LongInt): Boolean; inline;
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
      if (I + 1 < ALen) and (J + 1 < BLen) and (A[I + 1] = B[J]) and (A[I] = B[J + 1]) then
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

function MatchSubsequenceScore(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt; inline;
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
      if (Ni = 0) or IsWordSep(NamePtr[Ni - 1]) then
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

function MatchOneEditWordOrPrefix(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt; inline;
var
  WordStart, I, WordLen, PrefixLen: LongInt;
begin
  if QueryLen < 4 then
    Exit(0);

  if IsWithinOneEdit(NamePtr, NameLen, QueryPtr, QueryLen) then
    Exit(4200);

  if NameLen > QueryLen then
  begin
    PrefixLen := QueryLen;
    if IsWithinOneEdit(NamePtr, PrefixLen, QueryPtr, QueryLen) then
      Exit(3750);
    if (QueryLen + 1 <= NameLen) and IsWithinOneEdit(NamePtr, QueryLen + 1, QueryPtr, QueryLen) then
      Exit(3650);
  end;

  WordStart := 0;
  I := 0;
  while I <= NameLen do
  begin
    if (I = NameLen) or IsWordSep(NamePtr[I]) then
    begin
      WordLen := I - WordStart;
      if (WordLen >= 3) and (Abs(WordLen - QueryLen) <= 1) then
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

function ScoreCandidate(
  NamePtr: PByte;
  NameLen: LongInt;
  QueryPtr: PByte;
  QueryLen: LongInt;
  AllBitsPresent: Boolean
): LongInt; inline;
var
  SubPos, Penalty, SubseqScore, TypoScore: LongInt;
begin
  if (NameLen <= 0) or (QueryLen <= 0) then
    Exit(0);

  if AllBitsPresent then
  begin
    if (NameLen = QueryLen) and BytesEqualAt(NamePtr, QueryPtr, QueryLen) then
      Exit(10000);

    if (NameLen > QueryLen) and BytesEqualAt(NamePtr, QueryPtr, QueryLen) then
    begin
      Penalty := NameLen - QueryLen;
      if Penalty > 400 then
        Penalty := 400;
      Exit(8500 - Penalty);
    end;

    SubPos := FindSubstringPos(NamePtr, NameLen, QueryPtr, QueryLen);
    if SubPos > 0 then
    begin
      Penalty := SubPos * 10 + (NameLen - QueryLen);
      if Penalty > 500 then
        Penalty := 500;
      if IsWordSep(NamePtr[SubPos - 1]) then
        Exit(7000 - Penalty)
      else
        Exit(5500 - Penalty);
    end;

    TypoScore := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen);
    SubseqScore := MatchSubsequenceScore(NamePtr, NameLen, QueryPtr, QueryLen);
    if TypoScore >= SubseqScore then
      Exit(TypoScore)
    else
      Exit(SubseqScore);
  end
  else
    Result := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen);
end;

function EntryIsBetter(const A, B: THeapEntry): Boolean; inline;
begin
  if A.Score <> B.Score then
    Exit(A.Score > B.Score);
  if A.Count <> B.Count then
    Exit(A.Count > B.Count);
  Result := A.TagId < B.TagId;
end;

procedure HeapSiftDown(var Heap: array of THeapEntry; HeapSize, StartIdx: LongInt); inline;
var
  Idx, Left, Right, Worst: LongInt;
  Tmp: THeapEntry;
begin
  Idx := StartIdx;
  while True do
  begin
    Left := (Idx shl 1) + 1;
    if Left >= HeapSize then
      Break;
    Right := Left + 1;
    Worst := Left;
    if (Right < HeapSize) and EntryIsBetter(Heap[Left], Heap[Right]) then
      Worst := Right;
    if EntryIsBetter(Heap[Idx], Heap[Worst]) then
    begin
      Tmp := Heap[Idx];
      Heap[Idx] := Heap[Worst];
      Heap[Worst] := Tmp;
      Idx := Worst;
    end
    else
      Break;
  end;
end;

procedure HeapSiftUp(var Heap: array of THeapEntry; Idx: LongInt); inline;
var
  Parent: LongInt;
  Tmp: THeapEntry;
begin
  while Idx > 0 do
  begin
    Parent := (Idx - 1) shr 1;
    if EntryIsBetter(Heap[Parent], Heap[Idx]) then
    begin
      Tmp := Heap[Parent];
      Heap[Parent] := Heap[Idx];
      Heap[Idx] := Tmp;
      Idx := Parent;
    end
    else
      Break;
  end;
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
  TrimStart, TrimEnd, CleanLen, ResultCount: LongInt;
  I, StartOff, EndOff, NameLen, Score, HeapSize, MaxResults: LongInt;
  QMask, MissMask: DWord;
  AllBitsPresent, AllowTypo: Boolean;
  Heap: array[0..META_FUZZY_MAX_RESULTS - 1] of THeapEntry;
  Cand: THeapEntry;
begin
  if (FTagCount <= 0) or (FTagIds = nil) or (FTagTypes = nil) or (FTagCounts = nil) or
     (FNameOffsets = nil) or (FNameBytes = nil) or (FNameMasks = nil) or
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
    QBuf[I] := AsciiLower(QueryUtf8[TrimStart + I]);

  MaxResults := Limit;
  if MaxResults > META_FUZZY_MAX_RESULTS then
    MaxResults := META_FUZZY_MAX_RESULTS;

  QMask := ComputeBitmask(@QBuf[0], CleanLen);
  AllowTypo := CleanLen >= 4;
  HeapSize := 0;

  for I := 0 to FTagCount - 1 do
  begin
    if (TypeFilter >= 0) and (FTagTypes[I] <> Byte(TypeFilter)) then
      Continue;
    if (MinCount > 0) and (FTagCounts[I] < MinCount) then
      Continue;

    MissMask := QMask and (not FNameMasks[I]);
    if MissMask <> 0 then
    begin
      if (not AllowTypo) or ((MissMask and (MissMask - 1)) <> 0) then
        Continue;
      AllBitsPresent := False;
    end
    else
      AllBitsPresent := True;

    StartOff := FNameOffsets[I];
    EndOff := FNameOffsets[I + 1];
    NameLen := EndOff - StartOff;
    if (NameLen <= 0) or (StartOff < 0) or (EndOff > FNameBytesLen) then
      Continue;

    Score := ScoreCandidate(@FNameBytes[StartOff], NameLen, @QBuf[0], CleanLen, AllBitsPresent);
    if Score <= 0 then
      Continue;

    Cand.Score := Score;
    Cand.Count := FTagCounts[I];
    Cand.TagId := FTagIds[I];

    if HeapSize < MaxResults then
    begin
      Heap[HeapSize] := Cand;
      HeapSiftUp(Heap, HeapSize);
      Inc(HeapSize);
    end
    else if EntryIsBetter(Cand, Heap[0]) then
    begin
      Heap[0] := Cand;
      HeapSiftDown(Heap, HeapSize, 0);
    end;
  end;

  ResultCount := HeapSize;
  for I := ResultCount - 1 downto 0 do
  begin
    OutIds[I] := Heap[0].TagId;
    Dec(HeapSize);
    if HeapSize > 0 then
    begin
      Heap[0] := Heap[HeapSize];
      HeapSiftDown(Heap, HeapSize, 0);
    end;
  end;

  Result := ResultCount;
end;

end.
