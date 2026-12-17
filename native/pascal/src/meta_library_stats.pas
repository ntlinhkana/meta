unit meta_library_stats;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

type
  TMetaStatsBuffer = record
    Data: PByte;
    Len: LongInt;
    Cap: LongInt;
  end;

procedure MetaStatsBufFree(var Buf: TMetaStatsBuffer);
function MetaComputeCorpusEntityHistogram(
  CorpusId: LongInt;
  FieldIdx: LongInt;
  TopK: LongInt;
  MergeNameSwaps: Boolean;
  out OutBuf: TMetaStatsBuffer
): Boolean;

implementation

uses
  meta_fuzzy_core,
  meta_fuzzy_galleries;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; C: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
{$endif}

const
  META_STATS_MAX_TOPK = 256;

type
  TSwapEntry = record
    PoolId: LongInt;
    SpacePos: LongInt;
    CommHash: DWord;
  end;
  PSwapEntry = ^TSwapEntry;

  THistHeapEntry = record
    Count: LongInt;
    PoolId: LongInt;
  end;
  PHistHeapEntry = ^THistHeapEntry;

function StatsAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure StatsFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

procedure RawCopyBytes(Src: Pointer; Dst: Pointer; Len: SizeInt); inline;
var
  I: SizeInt;
  S, D: PByte;
begin
  if Len <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(Dst, Src, PtrUInt(Len));
{$else}
  S := PByte(Src);
  D := PByte(Dst);
  for I := 0 to Len - 1 do
    D[I] := S[I];
{$endif}
end;

procedure RawZeroBytes(Dst: Pointer; Len: PtrUInt); inline;
var
  I: PtrUInt;
  D: PByte;
begin
  if Len = 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, 0, Len);
{$else}
  D := PByte(Dst);
  for I := 0 to Len - 1 do
    D[I] := 0;
{$endif}
end;

procedure MetaStatsBufFree(var Buf: TMetaStatsBuffer);
begin
  if Buf.Data <> nil then
  begin
    StatsFree(Buf.Data);
    Buf.Data := nil;
  end;
  Buf.Len := 0;
  Buf.Cap := 0;
end;

function BufEnsure(var Buf: TMetaStatsBuffer; Extra: LongInt): Boolean;
var
  Needed, NewCap: LongInt;
  NewData: PByte;
begin
  if Extra <= 0 then
    Exit(True);
  if Buf.Len > High(LongInt) - Extra then
    Exit(False);
  Needed := Buf.Len + Extra;
  if Needed <= Buf.Cap then
    Exit(True);
  NewCap := Buf.Cap;
  if NewCap < 1024 then
    NewCap := 1024;
  while NewCap < Needed do
  begin
    if NewCap > High(LongInt) div 2 then
    begin
      NewCap := Needed;
      Break;
    end;
    NewCap := NewCap * 2;
  end;
  NewData := PByte(StatsAlloc(PtrUInt(NewCap)));
  if NewData = nil then
    Exit(False);
  if (Buf.Data <> nil) and (Buf.Len > 0) then
    RawCopyBytes(Buf.Data, NewData, SizeInt(Buf.Len));
  if Buf.Data <> nil then
    StatsFree(Buf.Data);
  Buf.Data := NewData;
  Buf.Cap := NewCap;
  Result := True;
end;

function BufWriteI32(var Buf: TMetaStatsBuffer; V: LongInt): Boolean;
begin
  if not BufEnsure(Buf, 4) then
    Exit(False);
  Buf.Data[Buf.Len] := Byte(V and $FF);
  Buf.Data[Buf.Len + 1] := Byte((V shr 8) and $FF);
  Buf.Data[Buf.Len + 2] := Byte((V shr 16) and $FF);
  Buf.Data[Buf.Len + 3] := Byte((V shr 24) and $FF);
  Inc(Buf.Len, 4);
  Result := True;
end;

function BufWriteU16(var Buf: TMetaStatsBuffer; V: Word): Boolean;
begin
  if not BufEnsure(Buf, 2) then
    Exit(False);
  Buf.Data[Buf.Len] := Byte(V and $FF);
  Buf.Data[Buf.Len + 1] := Byte((V shr 8) and $FF);
  Inc(Buf.Len, 2);
  Result := True;
end;

function BufWriteBytes(var Buf: TMetaStatsBuffer; Src: PByte; Len: LongInt): Boolean;
begin
  if Len <= 0 then
    Exit(True);
  if not BufEnsure(Buf, Len) then
    Exit(False);
  RawCopyBytes(Src, @Buf.Data[Buf.Len], SizeInt(Len));
  Inc(Buf.Len, Len);
  Result := True;
end;

function HashSliceFnv(Buf: PByte; Off, Len: LongInt): DWord; inline;
var
  I: LongInt;
  H: DWord;
begin
  H := 2166136261;
  for I := 0 to Len - 1 do
    H := (H xor DWord(Buf[Off + I])) * 16777619;
  Result := H;
end;

function FindSingleSpacePos(Buf: PByte; Off, Len: LongInt): LongInt; inline;
var
  I, SpacePos: LongInt;
begin
  if Len < 3 then
    Exit(-1);
  SpacePos := -1;
  for I := 0 to Len - 1 do
  begin
    if Buf[Off + I] = Ord(' ') then
    begin
      if SpacePos >= 0 then
        Exit(-1);
      SpacePos := I;
    end;
  end;
  if (SpacePos <= 0) or (SpacePos >= Len - 1) then
    Exit(-1);
  Result := SpacePos;
end;

function IsTwoTokenSwapEqualFast(
  LowerBuf: PByte;
  OffA, LenA, SpaceA, OffB, LenB, SpaceB: LongInt
): Boolean; inline;
var
  Tok1LenA, Tok2LenA, I: LongInt;
begin
  if LenA <> LenB then
    Exit(False);
  Tok1LenA := SpaceA;
  Tok2LenA := LenA - SpaceA - 1;
  if SpaceB <> Tok2LenA then
    Exit(False);
  for I := 0 to Tok2LenA - 1 do
    if LowerBuf[OffA + SpaceA + 1 + I] <> LowerBuf[OffB + I] then
      Exit(False);
  for I := 0 to Tok1LenA - 1 do
    if LowerBuf[OffA + I] <> LowerBuf[OffB + SpaceB + 1 + I] then
      Exit(False);
  Result := True;
end;

function ComparePoolNameAsc(
  constref View: TMetaGalleryReadOnlyView;
  IdA, IdB: LongInt
): LongInt;
var
  PEA, PEB: PGalleryPoolEntry;
  MinLen, I: LongInt;
  BA, BB: Byte;
begin
  if IdA = IdB then
    Exit(0);
  PEA := @View.Pool[IdA];
  PEB := @View.Pool[IdB];
  MinLen := PEA^.Len;
  if PEB^.Len < MinLen then
    MinLen := PEB^.Len;
  for I := 0 to MinLen - 1 do
  begin
    BA := View.OrigBytes[PEA^.Off + I];
    BB := View.OrigBytes[PEB^.Off + I];
    if BA <> BB then
      Exit(LongInt(BA) - LongInt(BB));
  end;
  Result := LongInt(PEA^.Len) - LongInt(PEB^.Len);
end;

function HistEntryIsBetter(
  constref View: TMetaGalleryReadOnlyView;
  const A, B: THistHeapEntry
): Boolean; inline;
begin
  if A.Count <> B.Count then
    Exit(A.Count > B.Count);
  Result := ComparePoolNameAsc(View, A.PoolId, B.PoolId) < 0;
end;

procedure HistHeapPushTopK(
  constref View: TMetaGalleryReadOnlyView;
  Heap: PHistHeapEntry;
  var HeapSize: LongInt;
  MaxK: LongInt;
  const Entry: THistHeapEntry
);
var
  Idx, Parent, Left, Right, Worst: LongInt;
  Tmp: THistHeapEntry;
begin
  if HeapSize < MaxK then
  begin
    Idx := HeapSize;
    Heap[Idx] := Entry;
    Inc(HeapSize);
    while Idx > 0 do
    begin
      Parent := (Idx - 1) shr 1;
      if HistEntryIsBetter(View, Heap[Parent], Heap[Idx]) then
      begin
        Tmp := Heap[Parent];
        Heap[Parent] := Heap[Idx];
        Heap[Idx] := Tmp;
        Idx := Parent;
      end
      else
        Break;
    end;
    Exit;
  end;

  if not HistEntryIsBetter(View, Entry, Heap[0]) then
    Exit;

  Heap[0] := Entry;
  Idx := 0;
  while True do
  begin
    Left := (Idx shl 1) + 1;
    if Left >= HeapSize then
      Break;
    Right := Left + 1;
    Worst := Left;
    if (Right < HeapSize) and HistEntryIsBetter(View, Heap[Left], Heap[Right]) then
      Worst := Right;
    if HistEntryIsBetter(View, Heap[Idx], Heap[Worst]) then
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

procedure HistHeapSortDesc(
  constref View: TMetaGalleryReadOnlyView;
  Heap: PHistHeapEntry;
  HeapSize: LongInt
);
var
  I, J: LongInt;
  Key: THistHeapEntry;
begin
  for I := 1 to HeapSize - 1 do
  begin
    Key := Heap[I];
    J := I - 1;
    while (J >= 0) and HistEntryIsBetter(View, Key, Heap[J]) do
    begin
      Heap[J + 1] := Heap[J];
      Dec(J);
    end;
    Heap[J + 1] := Key;
  end;
end;

function BuildFieldNameSwapCanonicalMap(
  constref View: TMetaGalleryReadOnlyView;
  FieldIdx: LongInt;
  RawCounts: PLongInt;
  Canonical: PLongInt
): Boolean;
var
  TwoTokCount, I, SpacePos, Cap, Mask, SlotIdx, ExistingIdx, OtherPoolId: LongInt;
  Entries: PSwapEntry;
  Buckets: PLongInt;
  PEA, PEB: PGalleryPoolEntry;
  H1, H2, CHash: DWord;
  OtherWins: Boolean;
begin
  Result := False;
  TwoTokCount := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    if (RawCounts[I] > 0) and (View.Pool[I].FieldIdx = Byte(FieldIdx)) then
    begin
      if FindSingleSpacePos(View.LowerBytes, View.Pool[I].Off, View.Pool[I].Len) > 0 then
        Inc(TwoTokCount);
    end;
  end;
  if TwoTokCount < 2 then
    Exit(False);

  Cap := 16;
  while Cap < TwoTokCount * 2 do
    Cap := Cap shl 1;
  Mask := Cap - 1;

  Entries := PSwapEntry(StatsAlloc(PtrUInt(TwoTokCount) * SizeOf(TSwapEntry)));
  if Entries = nil then
    Exit(False);
  Buckets := PLongInt(StatsAlloc(PtrUInt(Cap) * SizeOf(LongInt)));
  if Buckets = nil then
  begin
    StatsFree(Entries);
    Exit(False);
  end;

  for I := 0 to Cap - 1 do
    Buckets[I] := -1;

  TwoTokCount := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    if (RawCounts[I] <= 0) or (View.Pool[I].FieldIdx <> Byte(FieldIdx)) then
      Continue;
    PEA := @View.Pool[I];
    SpacePos := FindSingleSpacePos(View.LowerBytes, PEA^.Off, PEA^.Len);
    if SpacePos <= 0 then
      Continue;

    H1 := HashSliceFnv(View.LowerBytes, PEA^.Off, SpacePos);
    H2 := HashSliceFnv(View.LowerBytes, PEA^.Off + SpacePos + 1, LongInt(PEA^.Len) - SpacePos - 1);
    CHash := (H1 xor H2) xor (DWord(PEA^.Len) * 2654435761);

    SlotIdx := LongInt(CHash) and Mask;
    while True do
    begin
      ExistingIdx := Buckets[SlotIdx];
      if ExistingIdx < 0 then
      begin
        Entries[TwoTokCount].PoolId := I;
        Entries[TwoTokCount].SpacePos := SpacePos;
        Entries[TwoTokCount].CommHash := CHash;
        Buckets[SlotIdx] := TwoTokCount;
        Inc(TwoTokCount);
        Break;
      end;

      OtherPoolId := Entries[ExistingIdx].PoolId;
      if Entries[ExistingIdx].CommHash = CHash then
      begin
        PEB := @View.Pool[OtherPoolId];
        if (PEB^.Len = PEA^.Len) and (PEB^.Mask = PEA^.Mask) and
           IsTwoTokenSwapEqualFast(
             View.LowerBytes,
             PEA^.Off, PEA^.Len, SpacePos,
             PEB^.Off, PEB^.Len, Entries[ExistingIdx].SpacePos
           ) then
        begin
          OtherWins := (RawCounts[OtherPoolId] > RawCounts[I]) or
            ((RawCounts[OtherPoolId] = RawCounts[I]) and (ComparePoolNameAsc(View, OtherPoolId, I) <= 0));
          if OtherWins then
          begin
            Canonical[I] := OtherPoolId;
          end
          else
          begin
            Canonical[OtherPoolId] := I;
            Entries[ExistingIdx].PoolId := I;
            Entries[ExistingIdx].SpacePos := SpacePos;
          end;
          Result := True;
          Break;
        end;
      end;
      SlotIdx := (SlotIdx + 1) and Mask;
    end;
  end;

  StatsFree(Buckets);
  StatsFree(Entries);
end;

function MetaComputeCorpusEntityHistogram(
  CorpusId: LongInt;
  FieldIdx: LongInt;
  TopK: LongInt;
  MergeNameSwaps: Boolean;
  out OutBuf: TMetaStatsBuffer
): Boolean;
var
  View: TMetaGalleryReadOnlyView;
  Counts, Canonical, LastSeen: PLongInt;
  I, J, StartIdx, Cnt, PoolId, RepId, HeapSize: LongInt;
  Rec: PGalleryFieldRec;
  PEA: PGalleryPoolEntry;
  Heap: array[0..META_STATS_MAX_TOPK - 1] of THistHeapEntry;
  Entry: THistHeapEntry;
begin
  RawZeroBytes(@OutBuf, SizeOf(OutBuf));
  if (FieldIdx < 0) or (FieldIdx >= META_GALLERY_FIELD_COUNT) or (TopK <= 0) then
    Exit(BufWriteI32(OutBuf, 0));
  if TopK > META_STATS_MAX_TOPK then
    TopK := META_STATS_MAX_TOPK;

  if not MetaGalleryGetSlotReadOnly(CorpusId, View) then
    Exit(BufWriteI32(OutBuf, 0));
  if (View.Count <= 0) or (View.PoolCount <= 0) then
    Exit(BufWriteI32(OutBuf, 0));

  Counts := PLongInt(StatsAlloc(PtrUInt(View.PoolCount) * SizeOf(LongInt)));
  Canonical := PLongInt(StatsAlloc(PtrUInt(View.PoolCount) * SizeOf(LongInt)));
  LastSeen := PLongInt(StatsAlloc(PtrUInt(View.PoolCount) * SizeOf(LongInt)));
  if (Counts = nil) or (Canonical = nil) or (LastSeen = nil) then
  begin
    StatsFree(Counts);
    StatsFree(Canonical);
    StatsFree(LastSeen);
    Exit(False);
  end;

  for I := 0 to View.PoolCount - 1 do
  begin
    Counts[I] := 0;
    Canonical[I] := I;
    LastSeen[I] := -1;
  end;

  for I := 0 to View.Count - 1 do
  begin
    Rec := @View.Recs[I];
    StartIdx := Rec^.RefStart[FieldIdx];
    Cnt := Rec^.RefCount[FieldIdx];
    for J := 0 to Cnt - 1 do
    begin
      PoolId := View.PoolRefs[StartIdx + J];
      if (PoolId >= 0) and (PoolId < View.PoolCount) and (LastSeen[PoolId] <> I) then
      begin
        LastSeen[PoolId] := I;
        Inc(Counts[PoolId]);
      end;
    end;
  end;

  if MergeNameSwaps and ((FieldIdx = META_GF_ARTIST) or (FieldIdx = META_GF_CHARACTER)) then
  begin
    if BuildFieldNameSwapCanonicalMap(View, FieldIdx, Counts, Canonical) then
    begin
      for I := 0 to View.PoolCount - 1 do
      begin
        Counts[I] := 0;
        LastSeen[I] := -1;
      end;
      for I := 0 to View.Count - 1 do
      begin
        Rec := @View.Recs[I];
        StartIdx := Rec^.RefStart[FieldIdx];
        Cnt := Rec^.RefCount[FieldIdx];
        for J := 0 to Cnt - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + J];
          if (PoolId >= 0) and (PoolId < View.PoolCount) then
          begin
            RepId := Canonical[PoolId];
            if (RepId >= 0) and (RepId < View.PoolCount) and (LastSeen[RepId] <> I) then
            begin
              LastSeen[RepId] := I;
              Inc(Counts[RepId]);
            end;
          end;
        end;
      end;
    end;
  end;

  HeapSize := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    Cnt := Counts[I];
    if (Cnt <= 0) or (View.Pool[I].FieldIdx <> Byte(FieldIdx)) then
      Continue;
    if (HeapSize = TopK) and (Cnt < Heap[0].Count) then
      Continue;
    Entry.Count := Cnt;
    Entry.PoolId := I;
    HistHeapPushTopK(View, @Heap[0], HeapSize, TopK, Entry);
  end;

  HistHeapSortDesc(View, @Heap[0], HeapSize);

  if not BufWriteI32(OutBuf, HeapSize) then
  begin
    MetaStatsBufFree(OutBuf);
    StatsFree(LastSeen);
    StatsFree(Canonical);
    StatsFree(Counts);
    Exit(False);
  end;
  for I := 0 to HeapSize - 1 do
  begin
    PEA := @View.Pool[Heap[I].PoolId];
    if (not BufWriteI32(OutBuf, Heap[I].Count)) or
       (not BufWriteU16(OutBuf, PEA^.Len)) or
       (not BufWriteBytes(OutBuf, View.OrigBytes + PEA^.Off, PEA^.Len)) then
    begin
      MetaStatsBufFree(OutBuf);
      StatsFree(LastSeen);
      StatsFree(Canonical);
      StatsFree(Counts);
      Exit(False);
    end;
  end;

  Result := True;
  StatsFree(LastSeen);
  StatsFree(Canonical);
  StatsFree(Counts);
end;

end.
