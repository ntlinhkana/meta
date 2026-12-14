unit meta_fuzzy_galleries;

{$mode objfpc}{$H+}

interface

const
  META_GALLERY_MAX_CORPORA = 4;
  META_GALLERY_MAX_RESULTS = 512;
  META_GALLERY_MAX_QUERY_LEN = 128;

procedure MetaGalleryClearCorpus(CorpusId: LongInt);
procedure MetaGalleryClearAll;
function MetaGalleryCorpusCount(CorpusId: LongInt): LongInt;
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

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

type
  TGalleryHotRec = packed record
    Mask: QWord;
    TextOff: LongInt;
    TextLen: Word;
    Reserved: Word;
  end;
  PGalleryHotRec = ^TGalleryHotRec;

  TGalleryCorpusSlot = record
    Count: LongInt;
    RawIds: PLongInt;
    RawScores: PLongInt;
    RawOffsets: PLongInt;
    RawBytes: PByte;
    Ids: PLongInt;
    Scores: PLongInt;
    Recs: PGalleryHotRec;
    LowerBytes: PByte;
    OrigBytes: PByte;
  end;
  PGalleryCorpusSlot = ^TGalleryCorpusSlot;

var
  FSlots: array[0..META_GALLERY_MAX_CORPORA - 1] of TGalleryCorpusSlot;
  FSlotsInitialized: Boolean = False;

procedure EnsureSlots;
begin
  if FSlotsInitialized then
    Exit;
  FillChar(FSlots[0], SizeOf(FSlots), 0);
  FSlotsInitialized := True;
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

procedure FreeSlotRaw(Slot: PGalleryCorpusSlot);
var
  P: Pointer;
begin
  P := Slot^.RawIds; RawFree(P); Slot^.RawIds := nil;
  P := Slot^.RawScores; RawFree(P); Slot^.RawScores := nil;
  P := Slot^.RawOffsets; RawFree(P); Slot^.RawOffsets := nil;
  P := Slot^.RawBytes; RawFree(P); Slot^.RawBytes := nil;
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
  FreeSlotRaw(Slot);
  P := Slot^.Ids; RawFree(P); Slot^.Ids := nil;
  P := Slot^.Scores; RawFree(P); Slot^.Scores := nil;
  P := Slot^.Recs; RawFree(P); Slot^.Recs := nil;
  P := Slot^.LowerBytes; RawFree(P); Slot^.LowerBytes := nil;
  P := Slot^.OrigBytes; RawFree(P); Slot^.OrigBytes := nil;
end;

procedure MetaGalleryClearAll;
var
  I: LongInt;
begin
  for I := 0 to META_GALLERY_MAX_CORPORA - 1 do
    MetaGalleryClearCorpus(I);
end;

function MetaGalleryCorpusCount(CorpusId: LongInt): LongInt;
begin
  EnsureSlots;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) then
    Exit(0);
  Result := FSlots[CorpusId].Count;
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

  Slot := @FSlots[CorpusId];
  Slot^.RawIds := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.RawScores := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.RawOffsets := PLongInt(RawAlloc(PtrUInt(ItemCount + 1) * SizeOf(LongInt)));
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

function MetaGalleryFinalizeBuffers(
  CorpusId: LongInt;
  ItemCount: LongInt;
  Utf8BytesLen: LongInt
): LongInt;
var
  Slot: PGalleryCorpusSlot;
  I, Off, NextOff, TLen, OutOff, K: LongInt;
  Rec: PGalleryHotRec;
  SrcPtr, DstLower, DstRaw: PByte;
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

  Slot^.Ids := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.Scores := PLongInt(RawAlloc(PtrUInt(ItemCount) * SizeOf(LongInt)));
  Slot^.Recs := PGalleryHotRec(RawAlloc(PtrUInt(ItemCount) * SizeOf(TGalleryHotRec)));
  Slot^.LowerBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));
  Slot^.OrigBytes := PByte(RawAlloc(PtrUInt(Utf8BytesLen)));

  if (Slot^.Ids = nil) or (Slot^.Scores = nil) or (Slot^.Recs = nil) or
     (Slot^.LowerBytes = nil) or (Slot^.OrigBytes = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;

  OutOff := 0;
  for I := 0 to ItemCount - 1 do
  begin
    Slot^.Ids[I] := Slot^.RawIds[I];
    Slot^.Scores[I] := Slot^.RawScores[I];

    Off := Slot^.RawOffsets[I];
    NextOff := Slot^.RawOffsets[I + 1];
    if (Off < 0) or (NextOff < Off) or (NextOff > Utf8BytesLen) then
      TLen := 0
    else
      TLen := NextOff - Off;
    if TLen > 4096 then
      TLen := 4096;

    Rec := @Slot^.Recs[I];
    Rec^.TextOff := OutOff;
    Rec^.TextLen := Word(TLen);
    Rec^.Reserved := 0;
    if TLen > 0 then
    begin
      SrcPtr := @Slot^.RawBytes[Off];
      DstLower := @Slot^.LowerBytes[OutOff];
      DstRaw := @Slot^.OrigBytes[OutOff];
      for K := 0 to TLen - 1 do
      begin
        DstRaw[K] := SrcPtr[K];
        DstLower[K] := MetaFuzzyLowerByte(SrcPtr[K]);
      end;
      Rec^.Mask := MetaFuzzyComputeMask(DstLower, TLen);
      Inc(OutOff, TLen);
    end
    else
      Rec^.Mask := 0;
  end;

  FreeSlotRaw(Slot);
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
begin
  if (Ids = nil) or (Scores = nil) or (Offsets = nil) or (Utf8Bytes = nil) then
  begin
    MetaGalleryClearCorpus(CorpusId);
    Exit(0);
  end;
  if not MetaGalleryPrepareBuffers(CorpusId, ItemCount, Utf8BytesLen, DstIds, DstScores, DstOffsets, DstBytes) then
    Exit(0);

  Move(Ids^, DstIds^, PtrUInt(ItemCount) * SizeOf(LongInt));
  Move(Scores^, DstScores^, PtrUInt(ItemCount) * SizeOf(LongInt));
  Move(Offsets^, DstOffsets^, PtrUInt(ItemCount + 1) * SizeOf(LongInt));
  if Utf8BytesLen > 0 then
    Move(Utf8Bytes^, DstBytes^, PtrUInt(Utf8BytesLen));

  Result := MetaGalleryFinalizeBuffers(CorpusId, ItemCount, Utf8BytesLen);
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
  PQ: TMetaPreparedQuery;
  Heap: array[0..META_GALLERY_MAX_RESULTS - 1] of TMetaTopHeapEntry;
  HeapSize, I, CandLen, BaseScore, TotalScore, RecencyBoost, MinBaseNeeded: LongInt;
  Rec: PGalleryHotRec;
  Entry: TMetaTopHeapEntry;
  IdVal: LongInt;
begin
  EnsureSlots;
  MetaFuzzyCoreEnsureLuts;
  if (CorpusId < 0) or (CorpusId >= META_GALLERY_MAX_CORPORA) or
     (QueryUtf8 = nil) or (OutIds = nil) or (Limit <= 0) then
    Exit(0);

  Slot := @FSlots[CorpusId];
  if (Slot^.Count <= 0) or (Slot^.Recs = nil) then
    Exit(0);

  if Limit > META_GALLERY_MAX_RESULTS then
    Limit := META_GALLERY_MAX_RESULTS;

  if not MetaFuzzyPrepareQuery(QueryUtf8, QueryLen, PQ) then
    Exit(0);

  HeapSize := 0;

  for I := 0 to Slot^.Count - 1 do
  begin
    IdVal := Slot^.Ids[I];
    Rec := @Slot^.Recs[I];
    CandLen := LongInt(Rec^.TextLen);

    if (PQ.NumericId > 0) and (IdVal = PQ.NumericId) then
    begin
      BaseScore := META_TIER_EXACT + 30000;
    end
    else
    begin
      if not MetaFuzzyPrefilterPass(PQ, Rec^.Mask, CandLen, META_PROFILE_LONG_GALLERY) then
        Continue;

      RecencyBoost := Slot^.Scores[I];
      if RecencyBoost < 0 then RecencyBoost := 0;
      if RecencyBoost > META_MAX_TIE_BOOST then RecencyBoost := META_MAX_TIE_BOOST;

      if HeapSize = Limit then
      begin
        MinBaseNeeded := Heap[0].Score - RecencyBoost - 1;
        if MinBaseNeeded < 0 then
          MinBaseNeeded := 0;
      end
      else
        MinBaseNeeded := 0;

      BaseScore := MetaHybridScoreCandidate(
        PQ,
        @Slot^.LowerBytes[Rec^.TextOff],
        CandLen,
        @Slot^.OrigBytes[Rec^.TextOff],
        META_PROFILE_LONG_GALLERY,
        MinBaseNeeded
      );
      if BaseScore <= 0 then
        Continue;
    end;

    RecencyBoost := Slot^.Scores[I];
    if RecencyBoost < 0 then RecencyBoost := 0;
    if RecencyBoost > META_MAX_TIE_BOOST then RecencyBoost := META_MAX_TIE_BOOST;

    TotalScore := BaseScore + RecencyBoost;
    if (HeapSize = Limit) and (TotalScore < Heap[0].Score) then
      Continue;

    Entry.Score := TotalScore;
    Entry.TieA := Slot^.Scores[I];
    Entry.TieB := I;
    Entry.Id := IdVal;
    MetaHeapPushTopK(@Heap[0], HeapSize, Limit, Entry);
  end;

  MetaHeapSortDesc(@Heap[0], HeapSize);
  for I := 0 to HeapSize - 1 do
    OutIds[I] := Heap[I].Id;
  Result := HeapSize;
end;

end.
