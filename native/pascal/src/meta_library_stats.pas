unit meta_library_stats;

{$mode objfpc}{$H+}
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

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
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

function StatsAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure StatsFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(UNIX)}
  c_free(P);
{$else}
  FreeMem(P);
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
  Needed := Buf.Len + Extra;
  if Needed <= Buf.Cap then
    Exit(True);
  NewCap := Buf.Cap;
  if NewCap < 1024 then
    NewCap := 1024;
  while NewCap < Needed do
    NewCap := NewCap * 2;
  NewData := PByte(StatsAlloc(PtrUInt(NewCap)));
  if NewData = nil then
    Exit(False);
  if (Buf.Data <> nil) and (Buf.Len > 0) then
    Move(Buf.Data[0], NewData[0], Buf.Len);
  if Buf.Data <> nil then
    StatsFree(Buf.Data);
  Buf.Data := NewData;
  Buf.Cap := NewCap;
  Result := True;
end;

function BufWriteI32(var Buf: TMetaStatsBuffer; V: LongInt): Boolean; inline;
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

function BufWriteU16(var Buf: TMetaStatsBuffer; V: Word): Boolean; inline;
begin
  if not BufEnsure(Buf, 2) then
    Exit(False);
  Buf.Data[Buf.Len] := Byte(V and $FF);
  Buf.Data[Buf.Len + 1] := Byte((V shr 8) and $FF);
  Inc(Buf.Len, 2);
  Result := True;
end;

function BufWriteBytes(var Buf: TMetaStatsBuffer; Src: PByte; Len: LongInt): Boolean; inline;
begin
  if Len <= 0 then
    Exit(True);
  if not BufEnsure(Buf, Len) then
    Exit(False);
  Move(Src[0], Buf.Data[Buf.Len], Len);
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

procedure MergeFieldNameSwapsLinear(
  constref View: TMetaGalleryReadOnlyView;
  FieldIdx: LongInt;
  Counts: PLongInt
);
var
  TwoTokCount, I, SpacePos, Cap, Mask, SlotIdx, ExistingIdx, OtherPoolId: LongInt;
  Entries: PSwapEntry;
  Buckets: PLongInt;
  PEA, PEB: PGalleryPoolEntry;
  H1, H2, CHash: DWord;
begin
  TwoTokCount := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    if (Counts[I] > 0) and (View.Pool[I].FieldIdx = Byte(FieldIdx)) then
    begin
      if FindSingleSpacePos(View.LowerBytes, View.Pool[I].Off, View.Pool[I].Len) > 0 then
        Inc(TwoTokCount);
    end;
  end;
  if TwoTokCount < 2 then
    Exit;

  Cap := 16;
  while Cap < TwoTokCount * 2 do
    Cap := Cap shl 1;
  Mask := Cap - 1;

  Entries := PSwapEntry(StatsAlloc(PtrUInt(TwoTokCount) * SizeOf(TSwapEntry)));
  if Entries = nil then
    Exit;
  Buckets := PLongInt(StatsAlloc(PtrUInt(Cap) * SizeOf(LongInt)));
  if Buckets = nil then
  begin
    StatsFree(Entries);
    Exit;
  end;

  for I := 0 to Cap - 1 do
    Buckets[I] := -1;

  TwoTokCount := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    if (Counts[I] <= 0) or (View.Pool[I].FieldIdx <> Byte(FieldIdx)) then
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
      if (Entries[ExistingIdx].CommHash = CHash) and (Counts[OtherPoolId] > 0) then
      begin
        PEB := @View.Pool[OtherPoolId];
        if (PEB^.Len = PEA^.Len) and (PEB^.Mask = PEA^.Mask) and
           IsTwoTokenSwapEqualFast(
             View.LowerBytes,
             PEA^.Off, PEA^.Len, SpacePos,
             PEB^.Off, PEB^.Len, Entries[ExistingIdx].SpacePos
           ) then
        begin
          if Counts[OtherPoolId] >= Counts[I] then
          begin
            Inc(Counts[OtherPoolId], Counts[I]);
            Counts[I] := 0;
          end
          else
          begin
            Inc(Counts[I], Counts[OtherPoolId]);
            Counts[OtherPoolId] := 0;
            Entries[ExistingIdx].PoolId := I;
            Entries[ExistingIdx].SpacePos := SpacePos;
          end;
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
  Counts: PLongInt;
  I, J, StartIdx, Cnt, PoolId, HeapSize: LongInt;
  Rec: PGalleryFieldRec;
  PEA: PGalleryPoolEntry;
  Heap: array[0..META_STATS_MAX_TOPK - 1] of TMetaTopHeapEntry;
  Entry: TMetaTopHeapEntry;
begin
  FillChar(OutBuf, SizeOf(OutBuf), 0);
  if (FieldIdx < 0) or (FieldIdx >= META_GALLERY_FIELD_COUNT) or (TopK <= 0) then
    Exit(BufWriteI32(OutBuf, 0));
  if TopK > META_STATS_MAX_TOPK then
    TopK := META_STATS_MAX_TOPK;

  if not MetaGalleryGetSlotReadOnly(CorpusId, View) then
    Exit(BufWriteI32(OutBuf, 0));
  if (View.Count <= 0) or (View.PoolCount <= 0) then
    Exit(BufWriteI32(OutBuf, 0));

  Counts := PLongInt(StatsAlloc(PtrUInt(View.PoolCount) * SizeOf(LongInt)));
  if Counts = nil then
    Exit(False);

  FillChar(Counts^, PtrUInt(View.PoolCount) * SizeOf(LongInt), 0);
  for I := 0 to View.Count - 1 do
  begin
    Rec := @View.Recs[I];
    StartIdx := Rec^.RefStart[FieldIdx];
    Cnt := Rec^.RefCount[FieldIdx];
    for J := 0 to Cnt - 1 do
    begin
      PoolId := View.PoolRefs[StartIdx + J];
      if (PoolId >= 0) and (PoolId < View.PoolCount) then
        Inc(Counts[PoolId]);
    end;
  end;

  { O(K_field) commutative-hash Western/Eastern 2-token name-swap merge }
  if MergeNameSwaps and ((FieldIdx = META_GF_ARTIST) or (FieldIdx = META_GF_CHARACTER)) then
    MergeFieldNameSwapsLinear(View, FieldIdx, Counts);

  HeapSize := 0;
  for I := 0 to View.PoolCount - 1 do
  begin
    Cnt := Counts[I];
    if (Cnt <= 0) or (View.Pool[I].FieldIdx <> Byte(FieldIdx)) then
      Continue;
    if (HeapSize = TopK) and (Cnt < Heap[0].Score) then
      Continue;
    Entry.Score := Cnt;
    Entry.TieA := -I;
    Entry.TieB := -I;
    Entry.Id := I;
    MetaHeapPushTopK(@Heap[0], HeapSize, TopK, Entry);
  end;

  MetaHeapSortDesc(@Heap[0], HeapSize);

  if not BufWriteI32(OutBuf, HeapSize) then
  begin
    MetaStatsBufFree(OutBuf);
    StatsFree(Counts);
    Exit(False);
  end;
  for I := 0 to HeapSize - 1 do
  begin
    PEA := @View.Pool[Heap[I].Id];
    if (not BufWriteI32(OutBuf, Heap[I].Score)) or
       (not BufWriteU16(OutBuf, PEA^.Len)) or
       (not BufWriteBytes(OutBuf, View.OrigBytes + PEA^.Off, PEA^.Len)) then
    begin
      MetaStatsBufFree(OutBuf);
      StatsFree(Counts);
      Exit(False);
    end;
  end;

  Result := True;
  StatsFree(Counts);
end;

end.
