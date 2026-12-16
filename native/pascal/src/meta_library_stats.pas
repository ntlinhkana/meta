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
  meta_fuzzy_galleries;

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

const
  META_STATS_MAX_TOPK = 256;

type
  THistCand = record
    PoolId: LongInt;
    Count: LongInt;
  end;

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

function IsTwoTokenSwapEqual(
  LowerBuf: PByte;
  OffA, LenA, OffB, LenB: LongInt
): Boolean;
var
  SpaceA, SpaceB, I, Tok1LenA, Tok2LenA: LongInt;
begin
  Result := False;
  if (LenA < 3) or (LenA <> LenB) then
    Exit(False);
  SpaceA := -1;
  for I := 0 to LenA - 1 do
  begin
    if LowerBuf[OffA + I] = Ord(' ') then
    begin
      if SpaceA >= 0 then
        Exit(False);
      SpaceA := I;
    end;
  end;
  if (SpaceA <= 0) or (SpaceA >= LenA - 1) then
    Exit(False);

  Tok1LenA := SpaceA;
  Tok2LenA := LenA - SpaceA - 1;
  SpaceB := Tok2LenA;
  if LowerBuf[OffB + SpaceB] <> Ord(' ') then
    Exit(False);

  for I := 0 to Tok2LenA - 1 do
    if LowerBuf[OffA + SpaceA + 1 + I] <> LowerBuf[OffB + I] then
      Exit(False);
  for I := 0 to Tok1LenA - 1 do
    if LowerBuf[OffA + I] <> LowerBuf[OffB + SpaceB + 1 + I] then
      Exit(False);
  Result := True;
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
  I, J, StartIdx, Cnt, PoolId, TopCount, WorstPos, WorstCnt: LongInt;
  Rec: PGalleryFieldRec;
  PEA, PEB: PGalleryPoolEntry;
  TopArr: array[0..META_STATS_MAX_TOPK - 1] of THistCand;
  Tmp: THistCand;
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

    { Optional Western/Eastern 2-token name-swap merge on matching bitmasks }
    if MergeNameSwaps and ((FieldIdx = META_GF_ARTIST) or (FieldIdx = META_GF_CHARACTER)) then
    begin
      for I := 0 to View.PoolCount - 1 do
      begin
        if Counts[I] <= 0 then
          Continue;
        PEA := @View.Pool[I];
        if PEA^.FieldIdx <> Byte(FieldIdx) then
          Continue;
        for J := I + 1 to View.PoolCount - 1 do
        begin
          if Counts[J] <= 0 then
            Continue;
          PEB := @View.Pool[J];
          if (PEB^.FieldIdx <> Byte(FieldIdx)) or (PEB^.Len <> PEA^.Len) or (PEB^.Mask <> PEA^.Mask) then
            Continue;
          if IsTwoTokenSwapEqual(View.LowerBytes, PEA^.Off, PEA^.Len, PEB^.Off, PEB^.Len) then
          begin
            if Counts[I] >= Counts[J] then
            begin
              Inc(Counts[I], Counts[J]);
              Counts[J] := 0;
            end
            else
            begin
              Inc(Counts[J], Counts[I]);
              Counts[I] := 0;
              Break;
            end;
          end;
        end;
      end;
    end;

    TopCount := 0;
    for I := 0 to View.PoolCount - 1 do
    begin
      Cnt := Counts[I];
      if Cnt <= 0 then
        Continue;
      if View.Pool[I].FieldIdx <> Byte(FieldIdx) then
        Continue;
      if TopCount < TopK then
      begin
        TopArr[TopCount].PoolId := I;
        TopArr[TopCount].Count := Cnt;
        Inc(TopCount);
      end
      else
      begin
        WorstPos := 0;
        WorstCnt := TopArr[0].Count;
        for J := 1 to TopCount - 1 do
        begin
          if TopArr[J].Count < WorstCnt then
          begin
            WorstCnt := TopArr[J].Count;
            WorstPos := J;
          end;
        end;
        if Cnt > WorstCnt then
        begin
          TopArr[WorstPos].PoolId := I;
          TopArr[WorstPos].Count := Cnt;
        end;
      end;
    end;

    for I := 0 to TopCount - 2 do
      for J := I + 1 to TopCount - 1 do
        if (TopArr[J].Count > TopArr[I].Count) or
           ((TopArr[J].Count = TopArr[I].Count) and (TopArr[J].PoolId < TopArr[I].PoolId)) then
        begin
          Tmp := TopArr[I];
          TopArr[I] := TopArr[J];
          TopArr[J] := Tmp;
        end;

    if not BufWriteI32(OutBuf, TopCount) then
    begin
      MetaStatsBufFree(OutBuf);
      StatsFree(Counts);
      Exit(False);
    end;
    for I := 0 to TopCount - 1 do
    begin
      PEA := @View.Pool[TopArr[I].PoolId];
      if (not BufWriteI32(OutBuf, TopArr[I].Count)) or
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
