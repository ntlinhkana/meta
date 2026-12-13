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

const
  BUCKET_COUNT = 9;
  OTHER_BUCKET = 8;
  SCAN_ORDER: array[0..BUCKET_COUNT - 1] of LongInt = (3, 4, 1, 2, 5, 6, 7, 0, 8);

type
  TTagHotRec = packed record
    Mask: QWord;
    NameOff: LongInt;
    NameLen: Word;
    FirstChar: Byte;
    SecondChar: Byte;
  end;
  PTagHotRec = ^TTagHotRec;

var
  FTagCount: LongInt = 0;
  FNameBytesLen: LongInt = 0;

  FRawIds: PLongInt = nil;
  FRawTypes: PByte = nil;
  FRawCounts: PLongInt = nil;
  FRawOffsets: PLongInt = nil;
  FRawNameBytes: PByte = nil;

  FHotRecs: PTagHotRec = nil;
  FOrderedIds: PLongInt = nil;
  FOrderedCounts: PLongInt = nil;
  FOrderedTypes: PByte = nil;
  FOrderedNameBytes: PByte = nil;
  FTypeStarts: array[0..BUCKET_COUNT - 1] of LongInt;
  FTypeEnds: array[0..BUCKET_COUNT - 1] of LongInt;

  FLutsReady: Boolean = False;
  FAsciiLowerLut: array[0..255] of Byte;
  FWordSepLut: array[0..255] of Byte;
  FCharMaskLut: array[0..255] of QWord;

procedure EnsureLuts;
var
  I: LongInt;
  B: Byte;
begin
  if FLutsReady then
    Exit;
  for I := 0 to 255 do
  begin
    B := Byte(I);
    if (B >= Ord('A')) and (B <= Ord('Z')) then
      FAsciiLowerLut[I] := B + 32
    else
      FAsciiLowerLut[I] := B;

    if (B = Ord(' ')) or (B = Ord('-')) or (B = Ord('_')) or
       (B = Ord('/')) or (B = Ord('(')) or (B = Ord('.')) then
      FWordSepLut[I] := 1
    else
      FWordSepLut[I] := 0;

    if (B >= Ord('a')) and (B <= Ord('z')) then
      FCharMaskLut[I] := QWord(1) shl (B - Ord('a'))
    else if (B >= Ord('A')) and (B <= Ord('Z')) then
      FCharMaskLut[I] := QWord(1) shl (B - Ord('A'))
    else if (B >= Ord('0')) and (B <= Ord('9')) then
      FCharMaskLut[I] := QWord(1) shl (26 + (B - Ord('0')))
    else if (B > 32) and (FWordSepLut[I] = 0) then
      FCharMaskLut[I] := QWord(1) shl (36 + ((LongInt(B) * 17) mod 28))
    else
      FCharMaskLut[I] := 0;
  end;
  FLutsReady := True;
end;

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
  FNameBytesLen := 0;
  FreeRawStaging;
  P := FHotRecs; RawFree(P); FHotRecs := nil;
  P := FOrderedIds; RawFree(P); FOrderedIds := nil;
  P := FOrderedCounts; RawFree(P); FOrderedCounts := nil;
  P := FOrderedTypes; RawFree(P); FOrderedTypes := nil;
  P := FOrderedNameBytes; RawFree(P); FOrderedNameBytes := nil;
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

function ComputeBitmask(Buf: PByte; Len: LongInt): QWord; inline;
var
  I: LongInt;
  M: QWord;
begin
  M := 0;
  for I := 0 to Len - 1 do
    M := M or FCharMaskLut[Buf[I]];
  Result := M;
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
  EnsureLuts;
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

function MetaFuzzyFinalizeBuffers(TagCount: LongInt; NameBytesLen: LongInt): LongInt;
var
  BucketCounts, BucketWrite: array[0..BUCKET_COUNT - 1] of LongInt;
  Order: PLongInt;
  OrderPtr: Pointer;
  I, B, RawIdx, StartOff, EndOff, SegLen, WriteByteOff, K: LongInt;
  TVal: Byte;
  Rec: PTagHotRec;
begin
  EnsureLuts;
  if (TagCount <= 0) or (NameBytesLen < 0) or (FRawIds = nil) or (FRawTypes = nil) or
     (FRawCounts = nil) or (FRawOffsets = nil) or (FRawNameBytes = nil) then
  begin
    MetaFuzzyClear;
    Exit(0);
  end;

  FHotRecs := PTagHotRec(RawAlloc(PtrUInt(TagCount) * SizeOf(TTagHotRec)));
  FOrderedIds := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FOrderedCounts := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));
  FOrderedTypes := PByte(RawAlloc(PtrUInt(TagCount)));
  FOrderedNameBytes := PByte(RawAlloc(PtrUInt(NameBytesLen) + 8));
  Order := PLongInt(RawAlloc(PtrUInt(TagCount) * SizeOf(LongInt)));

  if (FHotRecs = nil) or (FOrderedIds = nil) or (FOrderedCounts = nil) or
     (FOrderedTypes = nil) or (FOrderedNameBytes = nil) or (Order = nil) then
  begin
    OrderPtr := Order;
    RawFree(OrderPtr);
    MetaFuzzyClear;
    Exit(0);
  end;

  for B := 0 to BUCKET_COUNT - 1 do
    BucketCounts[B] := 0;

  for I := 0 to TagCount - 1 do
  begin
    TVal := FRawTypes[I];
    if TVal < OTHER_BUCKET then
      Inc(BucketCounts[TVal])
    else
      Inc(BucketCounts[OTHER_BUCKET]);
  end;

  WriteByteOff := 0;
  for B := 0 to BUCKET_COUNT - 1 do
  begin
    FTypeStarts[B] := WriteByteOff;
    BucketWrite[B] := WriteByteOff;
    Inc(WriteByteOff, BucketCounts[B]);
    FTypeEnds[B] := WriteByteOff;
  end;

  for I := 0 to TagCount - 1 do
  begin
    TVal := FRawTypes[I];
    if TVal < OTHER_BUCKET then
      B := TVal
    else
      B := OTHER_BUCKET;
    Order[BucketWrite[B]] := I;
    Inc(BucketWrite[B]);
  end;

  for B := 0 to BUCKET_COUNT - 1 do
  begin
    if FTypeEnds[B] - FTypeStarts[B] > 1 then
      SortBucketByCountDesc(Order, FTypeStarts[B], FTypeEnds[B] - 1, FRawCounts, FRawIds);
  end;

  WriteByteOff := 0;
  for I := 0 to TagCount - 1 do
  begin
    RawIdx := Order[I];
    FOrderedIds[I] := FRawIds[RawIdx];
    FOrderedCounts[I] := FRawCounts[RawIdx];
    FOrderedTypes[I] := FRawTypes[RawIdx];

    StartOff := FRawOffsets[RawIdx];
    EndOff := FRawOffsets[RawIdx + 1];
    Rec := @FHotRecs[I];
    if (StartOff < 0) or (EndOff <= StartOff) or (EndOff > NameBytesLen) then
    begin
      Rec^.Mask := 0;
      Rec^.NameOff := 0;
      Rec^.NameLen := 0;
      Rec^.FirstChar := 0;
      Rec^.SecondChar := 0;
    end
    else
    begin
      SegLen := EndOff - StartOff;
      if SegLen > 65535 then
        SegLen := 65535;
      Rec^.NameOff := WriteByteOff;
      Rec^.NameLen := Word(SegLen);
      for K := 0 to SegLen - 1 do
        FOrderedNameBytes[WriteByteOff + K] := FAsciiLowerLut[FRawNameBytes[StartOff + K]];
      Rec^.FirstChar := FOrderedNameBytes[WriteByteOff];
      if SegLen >= 2 then
        Rec^.SecondChar := FOrderedNameBytes[WriteByteOff + 1]
      else
        Rec^.SecondChar := 0;
      Rec^.Mask := ComputeBitmask(@FOrderedNameBytes[WriteByteOff], SegLen);
      Inc(WriteByteOff, SegLen);
    end;
  end;

  for K := 0 to 7 do
    FOrderedNameBytes[WriteByteOff + K] := 0;

  OrderPtr := Order;
  RawFree(OrderPtr);
  FreeRawStaging;

  FTagCount := TagCount;
  FNameBytesLen := WriteByteOff;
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

function ScoreSubstringMatch(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt; MinScore: LongInt): LongInt;
var
  I, MaxStart, K, FirstMidPos, Penalty: LongInt;
  FirstByte, LastByte: Byte;
  Matched: Boolean;
begin
  if (QueryLen <= 0) or (QueryLen >= NameLen) then
    Exit(0);
  FirstByte := QueryPtr[0];
  LastByte := QueryPtr[QueryLen - 1];
  MaxStart := NameLen - QueryLen;
  FirstMidPos := -1;

  for I := 1 to MaxStart do
  begin
    if (NamePtr[I] = FirstByte) and (NamePtr[I + QueryLen - 1] = LastByte) then
    begin
      Matched := True;
      for K := 1 to QueryLen - 2 do
      begin
        if NamePtr[I + K] <> QueryPtr[K] then
        begin
          Matched := False;
          Break;
        end;
      end;
      if Matched then
      begin
        if FWordSepLut[NamePtr[I - 1]] <> 0 then
        begin
          Penalty := I * 10 + (NameLen - QueryLen);
          if Penalty > 500 then
            Penalty := 500;
          Exit(7000 - Penalty);
        end
        else if FirstMidPos < 0 then
        begin
          if MinScore > 5500 then
            Continue;
          FirstMidPos := I;
        end;
      end;
    end;
  end;

  if FirstMidPos > 0 then
  begin
    Penalty := FirstMidPos * 10 + (NameLen - QueryLen);
    if Penalty > 500 then
      Penalty := 500;
    Exit(5500 - Penalty);
  end;
  Result := 0;
end;

function IsWithinOneEdit(A: PByte; ALen: LongInt; B: PByte; BLen: LongInt): Boolean;
var
  Diff, I, J, Edits: LongInt;
  A0, A1, B0, B1: Byte;
begin
  Diff := ALen - BLen;
  if (Diff > 1) or (Diff < -1) then
    Exit(False);
  if (ALen >= 2) and (BLen >= 2) then
  begin
    A0 := A[0]; A1 := A[1];
    B0 := B[0]; B1 := B[1];
    if (A0 <> B0) and (A1 <> B1) and (A0 <> B1) and (A1 <> B0) then
      Exit(False);
  end;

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

function MatchSubsequenceScore(NamePtr: PByte; NameLen: LongInt; QueryPtr: PByte; QueryLen: LongInt): LongInt;
var
  Ni, Qi, FirstPos, PrevPos, Consecutive, WordStarts, Gaps: LongInt;
  Score: LongInt;
  CurQ: Byte;
begin
  if (QueryLen < 2) or (QueryLen > NameLen) then
    Exit(0);
  Qi := 0;
  CurQ := QueryPtr[0];
  FirstPos := -1;
  PrevPos := -2;
  Consecutive := 0;
  WordStarts := 0;
  Gaps := 0;

  for Ni := 0 to NameLen - 1 do
  begin
    if NamePtr[Ni] = CurQ then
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
      if (Ni = 0) or (FWordSepLut[NamePtr[Ni - 1]] <> 0) then
        Inc(WordStarts);
      PrevPos := Ni;
      Inc(Qi);
      if Qi = QueryLen then
        Break;
      CurQ := QueryPtr[Qi];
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

function MatchOneEditWordOrPrefix(
  NamePtr: PByte;
  NameLen: LongInt;
  QueryPtr: PByte;
  QueryLen: LongInt;
  AllBitsPresent: Boolean
): LongInt;
var
  WordStart, I, WordLen: LongInt;
begin
  if (QueryLen < 4) or (NameLen < QueryLen - 1) then
    Exit(0);

  if (Abs(NameLen - QueryLen) <= 1) and (AllBitsPresent or (NameLen <= QueryLen)) then
  begin
    if IsWithinOneEdit(NamePtr, NameLen, QueryPtr, QueryLen) then
      Exit(4200);
  end;

  if NameLen > QueryLen then
  begin
    if IsWithinOneEdit(NamePtr, QueryLen, QueryPtr, QueryLen) then
      Exit(3750);
    if (QueryLen >= 5) and IsWithinOneEdit(NamePtr, QueryLen - 1, QueryPtr, QueryLen) then
      Exit(3700);
    if AllBitsPresent and (QueryLen + 1 <= NameLen) and IsWithinOneEdit(NamePtr, QueryLen + 1, QueryPtr, QueryLen) then
      Exit(3650);
  end
  else if (QueryLen >= 5) and (NameLen = QueryLen) then
  begin
    if IsWithinOneEdit(NamePtr, QueryLen - 1, QueryPtr, QueryLen) then
      Exit(3700);
  end;

  WordStart := 0;
  I := 0;
  while I <= NameLen do
  begin
    if (I = NameLen) or (FWordSepLut[NamePtr[I]] <> 0) then
    begin
      WordLen := I - WordStart;
      if (WordLen >= 3) and (Abs(WordLen - QueryLen) <= 1) and (AllBitsPresent or (WordLen <= QueryLen)) then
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
  MinScore: LongInt
): LongInt;
var
  SubScore, Penalty, SubseqScore, TypoScore: LongInt;
begin
  if AllBitsPresent then
  begin
    if NameLen >= QueryLen then
    begin
      if (NamePtr[0] = QueryPtr[0]) and BytesEqualAt(NamePtr, QueryPtr, QueryLen) then
      begin
        if NameLen = QueryLen then
          Exit(10000);
        Penalty := NameLen - QueryLen;
        if Penalty > 400 then
          Penalty := 400;
        Exit(8500 - Penalty);
      end;

      if MinScore <= 7000 then
      begin
        SubScore := ScoreSubstringMatch(NamePtr, NameLen, QueryPtr, QueryLen, MinScore);
        if SubScore > 0 then
          Exit(SubScore);
      end;
    end;

    if MinScore > 4950 then
      Exit(0);

    if MinScore <= 4200 then
      TypoScore := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen, True)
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
    if MinScore > 4200 then
      Exit(0);
    Result := MatchOneEditWordOrPrefix(NamePtr, NameLen, QueryPtr, QueryLen, False);
  end;
end;

function HeapKeyIsBetter(KeyA: QWord; IdA: LongInt; KeyB: QWord; IdB: LongInt): Boolean; inline;
begin
  if KeyA <> KeyB then
    Exit(KeyA > KeyB);
  Result := IdA < IdB;
end;

procedure HeapSiftUp(Keys: PQWord; Ids: PLongInt; Idx: LongInt);
var
  Parent: LongInt;
  CandKey: QWord;
  CandId: LongInt;
begin
  CandKey := Keys[Idx];
  CandId := Ids[Idx];
  while Idx > 0 do
  begin
    Parent := (Idx - 1) shr 1;
    if HeapKeyIsBetter(Keys[Parent], Ids[Parent], CandKey, CandId) then
    begin
      Keys[Idx] := Keys[Parent];
      Ids[Idx] := Ids[Parent];
      Idx := Parent;
    end
    else
      Break;
  end;
  Keys[Idx] := CandKey;
  Ids[Idx] := CandId;
end;

procedure HeapSiftDown(Keys: PQWord; Ids: PLongInt; HeapSize, StartIdx: LongInt);
var
  Idx, Left, Right, Worst: LongInt;
  CandKey: QWord;
  CandId: LongInt;
begin
  Idx := StartIdx;
  CandKey := Keys[Idx];
  CandId := Ids[Idx];
  while True do
  begin
    Left := (Idx shl 1) + 1;
    if Left >= HeapSize then
      Break;
    Right := Left + 1;
    Worst := Left;
    if (Right < HeapSize) and HeapKeyIsBetter(Keys[Left], Ids[Left], Keys[Right], Ids[Right]) then
      Worst := Right;
    if HeapKeyIsBetter(CandKey, CandId, Keys[Worst], Ids[Worst]) then
    begin
      Keys[Idx] := Keys[Worst];
      Ids[Idx] := Ids[Worst];
      Idx := Worst;
    end
    else
      Break;
  end;
  Keys[Idx] := CandKey;
  Ids[Idx] := CandId;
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
  HeapKeys: array[0..META_FUZZY_MAX_RESULTS - 1] of QWord;
  HeapIds: array[0..META_FUZZY_MAX_RESULTS - 1] of LongInt;
  TrimStart, TrimEnd, CleanLen, ResultCount, MaxResults, HeapSize: LongInt;
  MinScore, MinReqLen, BucketStep, BucketId, StartIdx, EndIdx, I: LongInt;
  NameLen, Score, TagCount, TagId, Penalty: LongInt;
  QMask, MissMask, CandKey, CountPart: QWord;
  Q0, Q1: Byte;
  AllowTypoBase, AllowTypoNow, AllBitsPresent, CheckExactType: Boolean;
  HotRecs: PTagHotRec;
  CurRec: PTagHotRec;
  OrderedCounts, OrderedIds: PLongInt;
  OrderedTypes, OrderedNames: PByte;
  PHeapKeys: PQWord;
  PHeapIds: PLongInt;
begin
  HotRecs := FHotRecs;
  OrderedCounts := FOrderedCounts;
  OrderedIds := FOrderedIds;
  OrderedTypes := FOrderedTypes;
  OrderedNames := FOrderedNameBytes;

  if (FTagCount <= 0) or (HotRecs = nil) or (OrderedCounts = nil) or (OrderedIds = nil) or
     (OrderedTypes = nil) or (OrderedNames = nil) or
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
    QBuf[I] := FAsciiLowerLut[QueryUtf8[TrimStart + I]];

  Q0 := QBuf[0];
  if CleanLen >= 2 then
    Q1 := QBuf[1]
  else
    Q1 := 0;

  MaxResults := Limit;
  if MaxResults > META_FUZZY_MAX_RESULTS then
    MaxResults := META_FUZZY_MAX_RESULTS;

  QMask := ComputeBitmask(@QBuf[0], CleanLen);
  AllowTypoBase := CleanLen >= 4;
  AllowTypoNow := AllowTypoBase;
  if AllowTypoNow then
    MinReqLen := CleanLen - 1
  else
    MinReqLen := CleanLen;

  HeapSize := 0;
  MinScore := 0;
  PHeapKeys := @HeapKeys[0];
  PHeapIds := @HeapIds[0];

  CheckExactType := TypeFilter >= OTHER_BUCKET;

  for BucketStep := 0 to BUCKET_COUNT - 1 do
  begin
    if TypeFilter >= 0 then
    begin
      if BucketStep > 0 then
        Break;
      if TypeFilter < OTHER_BUCKET then
        BucketId := TypeFilter
      else
        BucketId := OTHER_BUCKET;
    end
    else
      BucketId := SCAN_ORDER[BucketStep];

    StartIdx := FTypeStarts[BucketId];
    EndIdx := FTypeEnds[BucketId];
    if StartIdx >= EndIdx then
      Continue;

    CurRec := @HotRecs[StartIdx];
    for I := StartIdx to EndIdx - 1 do
    begin
      TagCount := OrderedCounts[I];
      if (MinCount > 0) and (TagCount < MinCount) then
        Break;

      if CheckExactType and (OrderedTypes[I] <> Byte(TypeFilter)) then
      begin
        Inc(CurRec);
        Continue;
      end;

      NameLen := CurRec^.NameLen;
      if NameLen < MinReqLen then
      begin
        Inc(CurRec);
        Continue;
      end;

      MissMask := QMask and (not CurRec^.Mask);
      if MissMask <> 0 then
      begin
        if (not AllowTypoNow) or ((MissMask and (MissMask - 1)) <> 0) then
        begin
          Inc(CurRec);
          Continue;
        end;
        AllBitsPresent := False;
      end
      else
        AllBitsPresent := True;

      if MinScore > 7000 then
      begin
        if (not AllBitsPresent) or (NameLen < CleanLen) or (CurRec^.FirstChar <> Q0) or
           ((CleanLen >= 2) and (CurRec^.SecondChar <> Q1)) then
        begin
          Inc(CurRec);
          Continue;
        end;
        if (MinScore >= 8500) and (NameLen <> CleanLen) then
        begin
          Inc(CurRec);
          Continue;
        end;
        if BytesEqualAt(@OrderedNames[CurRec^.NameOff], @QBuf[0], CleanLen) then
        begin
          if NameLen = CleanLen then
            Score := 10000
          else
          begin
            Penalty := NameLen - CleanLen;
            if Penalty > 400 then
              Penalty := 400;
            Score := 8500 - Penalty;
          end;
        end
        else
          Score := 0;
      end
      else
        Score := ScoreCandidateSlow(@OrderedNames[CurRec^.NameOff], NameLen, @QBuf[0], CleanLen, AllBitsPresent, MinScore);

      Inc(CurRec);
      if Score <= 0 then
        Continue;
      if (HeapSize = MaxResults) and (Score < MinScore) then
        Continue;

      if TagCount < 0 then
        CountPart := 0
      else
        CountPart := QWord(DWord(TagCount));
      CandKey := (QWord(DWord(Score)) shl 32) or CountPart;
      TagId := OrderedIds[I];

      if HeapSize < MaxResults then
      begin
        PHeapKeys[HeapSize] := CandKey;
        PHeapIds[HeapSize] := TagId;
        HeapSiftUp(PHeapKeys, PHeapIds, HeapSize);
        Inc(HeapSize);
        if HeapSize = MaxResults then
        begin
          MinScore := LongInt(PHeapKeys[0] shr 32);
          if MinScore > 4200 then
          begin
            AllowTypoNow := False;
            MinReqLen := CleanLen;
          end;
        end;
      end
      else if HeapKeyIsBetter(CandKey, TagId, PHeapKeys[0], PHeapIds[0]) then
      begin
        PHeapKeys[0] := CandKey;
        PHeapIds[0] := TagId;
        HeapSiftDown(PHeapKeys, PHeapIds, HeapSize, 0);
        MinScore := LongInt(PHeapKeys[0] shr 32);
        if AllowTypoNow and (MinScore > 4200) then
        begin
          AllowTypoNow := False;
          MinReqLen := CleanLen;
        end;
      end;
    end;
  end;

  ResultCount := HeapSize;
  for I := ResultCount - 1 downto 0 do
  begin
    OutIds[I] := PHeapIds[0];
    Dec(HeapSize);
    if HeapSize > 0 then
    begin
      PHeapKeys[0] := PHeapKeys[HeapSize];
      PHeapIds[0] := PHeapIds[HeapSize];
      HeapSiftDown(PHeapKeys, PHeapIds, HeapSize, 0);
    end;
  end;

  Result := ResultCount;
end;

end.
