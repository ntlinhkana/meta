unit meta_similarity;

{$mode objfpc}{$H+}

interface

const
  META_SIM_MAX_RESULTS = 64;
  META_SIM_MAX_QUERY_ENTITIES = 192;

function MetaRecommendSimilarInCorpus(
  CorpusId: LongInt;
  AnchorGalleryId: LongInt;
  FieldsConcatUtf8: PByte;
  FieldOffsets: PLongInt;
  MaxSeries: LongInt;
  OutSeriesIds: PLongInt;
  out OutSeriesCount: LongInt;
  MaxSimilar: LongInt;
  OutSimilarIds: PLongInt;
  out OutSimilarCount: LongInt
): Boolean;

implementation

uses
  meta_fuzzy_core,
  meta_fuzzy_tags,
  meta_fuzzy_galleries;

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

const
  MAX_STEM_LEN = 128;
  MMR_POOL_CAP = 48;
  MMR_LAMBDA = 0.68;
  MMR_DIVERSITY = 0.32;
  MIN_REL_SCORE = 0.075;

type
  PSingle = ^Single;

  TTitleStem = record
    Buf: array[0..MAX_STEM_LEN - 1] of Byte;
    Len: LongInt;
    ChapterNum: LongInt;
  end;

  TSeriesCand = record
    ItemIdx: LongInt;
    GalleryId: LongInt;
    Score: LongInt;
  end;

  TSimCand = record
    ItemIdx: LongInt;
    GalleryId: LongInt;
    Relevance: Single;
    Selected: Boolean;
  end;

function SimAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure SimFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(UNIX)}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

function BytesEqualLiteral(LowerBuf: PByte; Off, Len: LongInt; const Lit: AnsiString): Boolean; inline;
begin
  Result := (Len = Length(Lit)) and (Len > 0) and
    (CompareByte(LowerBuf[Off], PByte(PAnsiChar(Lit))^, Len) = 0);
end;

function IsOriginalParody(LowerBuf: PByte; Off, Len: LongInt): Boolean; inline;
begin
  Result := BytesEqualLiteral(LowerBuf, Off, Len, 'original');
end;

function IsBoilerplateOrFormatTag(LowerBuf: PByte; Off, Len: LongInt): Boolean;
begin
  Result :=
    BytesEqualLiteral(LowerBuf, Off, Len, 'translated') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'english') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'japanese') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'chinese') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'rewrite') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'digital') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'incomplete') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'sample') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'replaced') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'mosaic censorship') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'full censorship') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'uncensored');
end;

function IsKnownMegaGenericTag(LowerBuf: PByte; Off, Len: LongInt): Boolean;
begin
  Result :=
    BytesEqualLiteral(LowerBuf, Off, Len, 'big breasts') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'sole female') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'sole male') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'nakadashi') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'group') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'stockings') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'blowjob') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'schoolgirl uniform') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'full color') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'anal') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'defloration') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'glasses') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'lolicon') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'shotacon') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'ahegao') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'paizuri') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'rape') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'x-ray') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'femdom') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'multi-work series') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'story arc') or
    BytesEqualLiteral(LowerBuf, Off, Len, 'tankoubon');
end;

function GalleryFieldToTagType(FieldIdx: Byte): Byte; inline;
begin
  case FieldIdx of
    META_GF_ARTIST: Result := 4;
    META_GF_GROUP: Result := 5;
    META_GF_PARODY: Result := 1;
    META_GF_CHARACTER: Result := 2;
    META_GF_CATEGORY: Result := 7;
    META_GF_LANGUAGE: Result := 6;
    META_GF_TAG: Result := 3;
  else
    Result := 0;
  end;
end;

function FieldBaseMultiplier(FieldIdx: Byte; LowerBuf: PByte; Off, Len: LongInt): Single; inline;
begin
  case FieldIdx of
    META_GF_ARTIST: Result := 4.20;
    META_GF_GROUP: Result := 3.20;
    META_GF_CHARACTER: Result := 3.30;
    META_GF_PARODY:
      if IsOriginalParody(LowerBuf, Off, Len) then
        Result := 0.14
      else
        Result := 3.00;
    META_GF_TAG:
      if IsBoilerplateOrFormatTag(LowerBuf, Off, Len) then
        Result := 0.04
      else
        Result := 1.65;
    META_GF_CATEGORY: Result := 0.08;
    META_GF_LANGUAGE: Result := 0.04;
  else
    Result := 0.0;
  end;
end;

function ComputeGlobalDampingFactor(
  FieldIdx: Byte;
  LowerBuf: PByte;
  Off, Len: LongInt;
  Mask: QWord
): Single;
const
  GLOBAL_CORPUS_DOCS = 580000.0;
var
  TagTypeId: Byte;
  GlobalCount: LongInt;
  RawGlobalIdf, NormIdf: Single;
begin
  if (FieldIdx = META_GF_LANGUAGE) or (FieldIdx = META_GF_CATEGORY) then
    Exit(0.25);

  TagTypeId := GalleryFieldToTagType(FieldIdx);
  if TagTypeId > 0 then
    GlobalCount := MetaFuzzyLookupGlobalCount(TagTypeId, @LowerBuf[Off], Len, Mask)
  else
    GlobalCount := -1;

  if GlobalCount > 0 then
  begin
    RawGlobalIdf := Ln((GLOBAL_CORPUS_DOCS + 1.0) / (GlobalCount + 10.0));
    if RawGlobalIdf < 0.18 then RawGlobalIdf := 0.18;
    if RawGlobalIdf > 9.50 then RawGlobalIdf := 9.50;
    NormIdf := RawGlobalIdf / 4.20;

    if FieldIdx = META_GF_TAG then
    begin
      if GlobalCount >= 90000 then
        Result := 0.07
      else if GlobalCount >= 45000 then
        Result := 0.20
      else if GlobalCount >= 18000 then
        Result := 0.52 * NormIdf
      else
        Result := NormIdf * NormIdf;
    end
    else
    begin
      { Creators, Parodies, and Characters keep high anchor salience without penalizing prolific artists }
      Result := 0.85 + 0.18 * NormIdf;
    end;
    Exit(Result);
  end;

  { Fallback when 86k global tag corpus has not hydrated yet }
  if (FieldIdx = META_GF_TAG) and IsKnownMegaGenericTag(LowerBuf, Off, Len) then
    Result := 0.12
  else
    Result := 1.0;
end;

procedure ExtractNormalizedStem(Src: PByte; StartOff, RawLen: LongInt; out Stem: TTitleStem);
var
  Work: array[0..255] of Byte;
  WLen, I, DepthSq, DepthPar, EndTrim, NumVal, NumDigits, P: LongInt;
  B, Low: Byte;
  PrevSpace: Boolean;
begin
  Stem.Len := 0;
  Stem.ChapterNum := -1;
  if (Src = nil) or (RawLen <= 0) then
    Exit;
  if RawLen > 256 then
    RawLen := 256;

  { Strip bracketed prefixes/metadata tags while keeping core title text }
  WLen := 0;
  DepthSq := 0;
  DepthPar := 0;
  PrevSpace := True;
  for I := 0 to RawLen - 1 do
  begin
    B := Src[StartOff + I];
    if B = Ord('|') then
      Break;
    if B = Ord('[') then
    begin
      Inc(DepthSq);
      Continue;
    end;
    if B = Ord(']') then
    begin
      if DepthSq > 0 then Dec(DepthSq);
      Continue;
    end;
    if B = Ord('(') then
    begin
      Inc(DepthPar);
      Continue;
    end;
    if B = Ord(')') then
    begin
      if DepthPar > 0 then Dec(DepthPar);
      Continue;
    end;
    if (DepthSq > 0) or (DepthPar > 0) then
      Continue;

    Low := MetaFuzzyLowerByte(B);
    if (Low <= 32) or (Low in [Ord('-'), Ord('_'), Ord(':'), Ord('~'), Ord('.'), Ord('#'), Ord('/')]) then
    begin
      if (not PrevSpace) and (WLen < 255) then
      begin
        Work[WLen] := Ord(' ');
        Inc(WLen);
        PrevSpace := True;
      end;
    end
    else if WLen < 255 then
    begin
      Work[WLen] := Low;
      Inc(WLen);
      PrevSpace := False;
    end;
  end;

  while (WLen > 0) and (Work[WLen - 1] = Ord(' ')) do
    Dec(WLen);

  { Extract trailing chapter/part number if present }
  EndTrim := WLen;
  if EndTrim >= 2 then
  begin
    P := EndTrim - 1;
    NumDigits := 0;
    while (P >= 0) and (Work[P] >= Ord('0')) and (Work[P] <= Ord('9')) and (NumDigits < 4) do
    begin
      Dec(P);
      Inc(NumDigits);
    end;
    if (NumDigits > 0) and ((P < 0) or (Work[P] = Ord(' '))) then
    begin
      NumVal := 0;
      for I := P + 1 to EndTrim - 1 do
        NumVal := NumVal * 10 + (LongInt(Work[I]) - Ord('0'));
      Stem.ChapterNum := NumVal;
      EndTrim := P;
      while (EndTrim > 0) and (Work[EndTrim - 1] = Ord(' ')) do
        Dec(EndTrim);

      { Strip trailing part / ch / vol / ep marker token }
      if (EndTrim >= 5) and (Work[EndTrim - 5] = Ord(' ')) and
         (Work[EndTrim - 4] = Ord('p')) and (Work[EndTrim - 3] = Ord('a')) and
         (Work[EndTrim - 2] = Ord('r')) and (Work[EndTrim - 1] = Ord('t')) then
        Dec(EndTrim, 5)
      else if (EndTrim >= 4) and (Work[EndTrim - 4] = Ord(' ')) and
              (Work[EndTrim - 3] = Ord('v')) and (Work[EndTrim - 2] = Ord('o')) and
              (Work[EndTrim - 1] = Ord('l')) then
        Dec(EndTrim, 4)
      else if (EndTrim >= 3) and (Work[EndTrim - 3] = Ord(' ')) and
              (Work[EndTrim - 2] = Ord('c')) and (Work[EndTrim - 1] = Ord('h')) then
        Dec(EndTrim, 3)
      else if (EndTrim >= 3) and (Work[EndTrim - 3] = Ord(' ')) and
              (Work[EndTrim - 2] = Ord('e')) and (Work[EndTrim - 1] = Ord('p')) then
        Dec(EndTrim, 3);

      while (EndTrim > 0) and (Work[EndTrim - 1] = Ord(' ')) do
        Dec(EndTrim);
    end;
  end;

  if EndTrim < 4 then
    EndTrim := WLen;
  if EndTrim > MAX_STEM_LEN then
    EndTrim := MAX_STEM_LEN;
  if EndTrim > 0 then
  begin
    Move(Work[0], Stem.Buf[0], EndTrim);
    Stem.Len := EndTrim;
  end;
end;

function MatchExternalSegmentToPool(
  const View: TMetaGalleryReadOnlyView;
  FieldIdx: Byte;
  SegPtr: PByte;
  SegLen: LongInt
): LongInt;
var
  SegMask: QWord;
  LowBuf: array[0..255] of Byte;
  K, PIdx: LongInt;
  PE: PGalleryPoolEntry;
  Same: Boolean;
begin
  Result := -1;
  if (SegLen <= 0) or (SegLen > 255) then
    Exit(-1);
  for K := 0 to SegLen - 1 do
    LowBuf[K] := MetaFuzzyLowerByte(SegPtr[K]);
  SegMask := MetaFuzzyComputeMask(@LowBuf[0], SegLen);

  for PIdx := 0 to View.PoolCount - 1 do
  begin
    PE := @View.Pool[PIdx];
    if (PE^.FieldIdx <> FieldIdx) or (LongInt(PE^.Len) <> SegLen) or (PE^.Mask <> SegMask) then
      Continue;
    Same := True;
    for K := 0 to SegLen - 1 do
    begin
      if View.LowerBytes[PE^.Off + K] <> LowBuf[K] then
      begin
        Same := False;
        Break;
      end;
    end;
    if Same then
      Exit(PIdx);
  end;
end;

function ScoreSeriesMatch(
  const AnchorStem, CandStem: TTitleStem;
  SameCreator, SameParody: Boolean
): LongInt;
var
  MinLen, MaxLen, AllowedDist, Dist, PrefixMatch: LongInt;
begin
  Result := 0;
  if (AnchorStem.Len < 5) or (CandStem.Len < 5) then
    Exit(0);
  if AnchorStem.Len < CandStem.Len then
  begin
    MinLen := AnchorStem.Len;
    MaxLen := CandStem.Len;
  end
  else
  begin
    MinLen := CandStem.Len;
    MaxLen := AnchorStem.Len;
  end;

  if (AnchorStem.Len = CandStem.Len) and
     (CompareByte(AnchorStem.Buf[0], CandStem.Buf[0], AnchorStem.Len) = 0) then
  begin
    if SameCreator or SameParody or (AnchorStem.Len >= 10) then
    begin
      Result := 10000;
      if SameCreator then Inc(Result, 2500);
      if SameParody then Inc(Result, 1000);
      if (AnchorStem.ChapterNum >= 0) and (CandStem.ChapterNum >= 0) and
         (CandStem.ChapterNum <> AnchorStem.ChapterNum) then
        Inc(Result, 1500 - Abs(CandStem.ChapterNum - AnchorStem.ChapterNum) * 20);
      Exit(Result);
    end;
  end;

  { Prefix stem match when creator or parody matches }
  if (SameCreator or SameParody) and (MinLen >= 9) and (MaxLen <= MinLen + 18) then
  begin
    PrefixMatch := 0;
    while (PrefixMatch < MinLen) and (AnchorStem.Buf[PrefixMatch] = CandStem.Buf[PrefixMatch]) do
      Inc(PrefixMatch);
    if PrefixMatch = MinLen then
    begin
      if SameCreator then
        Exit(10400)
      else
        Exit(9200);
    end;
  end;

  if MaxLen - MinLen > 2 then
    Exit(0);
  if not (SameCreator or SameParody or (MinLen >= 14)) then
    Exit(0);

  if MinLen >= 11 then
    AllowedDist := 2
  else
    AllowedDist := 1;

  Dist := MetaOsaDistance(@AnchorStem.Buf[0], AnchorStem.Len, @CandStem.Buf[0], CandStem.Len, AllowedDist);
  if (Dist >= 0) and (Dist <= AllowedDist) then
  begin
    Result := 9000 - Dist * 700;
    if SameCreator then Inc(Result, 2200);
    if SameParody then Inc(Result, 900);
  end;
end;

function ComputePairCosine(
  const View: TMetaGalleryReadOnlyView;
  IdxA, IdxB: LongInt;
  WeightsSq: PSingle;
  NormA, NormB: Single;
  StampBuf: PWord;
  var StampGen: Word
): Single;
var
  RecA, RecB: PGalleryFieldRec;
  F, K, StartIdx, CountVal, PoolId: LongInt;
  DotSum: Single;
begin
  if (NormA <= 1.0e-6) or (NormB <= 1.0e-6) then
    Exit(0.0);
  Inc(StampGen);
  if StampGen = 0 then
  begin
    FillChar(StampBuf^, PtrUInt(View.PoolCount) * SizeOf(Word), 0);
    StampGen := 1;
  end;

  RecA := @View.Recs[IdxA];
  for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
  begin
    StartIdx := RecA^.RefStart[F];
    CountVal := RecA^.RefCount[F];
    for K := 0 to CountVal - 1 do
    begin
      PoolId := View.PoolRefs[StartIdx + K];
      if (PoolId >= 0) and (PoolId < View.PoolCount) then
        StampBuf[PoolId] := StampGen;
    end;
  end;

  DotSum := 0.0;
  RecB := @View.Recs[IdxB];
  for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
  begin
    StartIdx := RecB^.RefStart[F];
    CountVal := RecB^.RefCount[F];
    for K := 0 to CountVal - 1 do
    begin
      PoolId := View.PoolRefs[StartIdx + K];
      if (PoolId >= 0) and (PoolId < View.PoolCount) and (StampBuf[PoolId] = StampGen) then
      begin
        DotSum := DotSum + WeightsSq[PoolId];
        StampBuf[PoolId] := 0;
      end;
    end;
  end;

  Result := DotSum / (NormA * NormB);
  if Result > 1.0 then
    Result := 1.0;
end;

function MetaRecommendSimilarInCorpus(
  CorpusId: LongInt;
  AnchorGalleryId: LongInt;
  FieldsConcatUtf8: PByte;
  FieldOffsets: PLongInt;
  MaxSeries: LongInt;
  OutSeriesIds: PLongInt;
  out OutSeriesCount: LongInt;
  MaxSimilar: LongInt;
  OutSimilarIds: PLongInt;
  out OutSimilarCount: LongInt
): Boolean;
var
  View: TMetaGalleryReadOnlyView;
  DocFreq: PLongInt;
  WeightsSq, ItemNorms: PSingle;
  AnchorFlags: PByte;
  StampBuf: PWord;
  StampGen: Word;
  I, F, K, StartIdx, CountVal, PoolId, AnchorIdx: LongInt;
  Pos, SegEnd, TStart, TEnd, FStart, FEnd: LongInt;
  AnchorPoolCount: LongInt;
  AnchorNormSq, AnchorNorm, Mult, Idf, W, WSq, NormSq, DotSum, RelScore: Single;
  AnchorStem, CandStem: TTitleStem;
  Rec: PGalleryFieldRec;
  PE: PGalleryPoolEntry;
  SameCreator, SameParody, IsSeries: Boolean;
  SeriesScore, SeriesCount, PoolTopCount, BestIdx, PickStep: LongInt;
  SeriesPool: array[0..META_SIM_MAX_RESULTS - 1] of TSeriesCand;
  SimPool: array[0..MMR_POOL_CAP - 1] of TSimCand;
  MaxRedundancy, PairSim, MmrVal, BestMmr: Single;
  SwapSeries: TSeriesCand;
  WorstPos: LongInt;
  WorstRel: Single;
begin
  OutSeriesCount := 0;
  OutSimilarCount := 0;
  MetaFuzzyCoreEnsureLuts;
  if not MetaGalleryGetSlotReadOnly(CorpusId, View) then
    Exit(False);
  if (View.Count <= 0) or (View.PoolCount <= 0) then
    Exit(True);

  if MaxSeries > META_SIM_MAX_RESULTS then MaxSeries := META_SIM_MAX_RESULTS;
  if MaxSeries < 0 then MaxSeries := 0;
  if MaxSimilar > META_SIM_MAX_RESULTS then MaxSimilar := META_SIM_MAX_RESULTS;
  if MaxSimilar < 0 then MaxSimilar := 0;

  DocFreq := PLongInt(SimAlloc(PtrUInt(View.PoolCount) * SizeOf(LongInt)));
  WeightsSq := PSingle(SimAlloc(PtrUInt(View.PoolCount) * SizeOf(Single)));
  ItemNorms := PSingle(SimAlloc(PtrUInt(View.Count) * SizeOf(Single)));
  AnchorFlags := PByte(SimAlloc(PtrUInt(View.PoolCount)));
  StampBuf := PWord(SimAlloc(PtrUInt(View.PoolCount) * SizeOf(Word)));

  if (DocFreq = nil) or (WeightsSq = nil) or (ItemNorms = nil) or
     (AnchorFlags = nil) or (StampBuf = nil) then
  begin
    SimFree(DocFreq);
    SimFree(WeightsSq);
    SimFree(ItemNorms);
    SimFree(AnchorFlags);
    SimFree(StampBuf);
    Exit(False);
  end;

  try
    FillChar(DocFreq^, PtrUInt(View.PoolCount) * SizeOf(LongInt), 0);
    FillChar(AnchorFlags^, PtrUInt(View.PoolCount), 0);
    FillChar(StampBuf^, PtrUInt(View.PoolCount) * SizeOf(Word), 0);
    StampGen := 0;

    for I := 0 to View.RefTotal - 1 do
    begin
      PoolId := View.PoolRefs[I];
      if (PoolId >= 0) and (PoolId < View.PoolCount) then
        Inc(DocFreq[PoolId]);
    end;

    for I := 0 to View.PoolCount - 1 do
    begin
      PE := @View.Pool[I];
      Mult := FieldBaseMultiplier(PE^.FieldIdx, View.LowerBytes, PE^.Off, PE^.Len);
      if Mult <= 0.0 then
        WeightsSq[I] := 0.0
      else
      begin
        Idf := Ln((View.Count + 1.0) / (DocFreq[I] + 0.5)) + 1.0;
        W := Mult * Sqrt(Idf) * ComputeGlobalDampingFactor(
          PE^.FieldIdx,
          View.LowerBytes,
          PE^.Off,
          LongInt(PE^.Len),
          PE^.Mask
        );
        WeightsSq[I] := W * W;
      end;
    end;

    AnchorIdx := -1;
    if AnchorGalleryId <> 0 then
    begin
      for I := 0 to View.Count - 1 do
      begin
        if View.Ids[I] = AnchorGalleryId then
        begin
          AnchorIdx := I;
          Break;
        end;
      end;
    end;

    for I := 0 to View.Count - 1 do
    begin
      Rec := @View.Recs[I];
      NormSq := 0.0;
      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) then
            NormSq := NormSq + WeightsSq[PoolId];
        end;
      end;
      if NormSq > 0.0 then
        ItemNorms[I] := Sqrt(NormSq)
      else
        ItemNorms[I] := 0.0;
    end;

    AnchorStem.Len := 0;
    AnchorStem.ChapterNum := -1;
    AnchorPoolCount := 0;

    if AnchorIdx >= 0 then
    begin
      Rec := @View.Recs[AnchorIdx];
      if Rec^.RefCount[META_GF_TITLE] > 0 then
      begin
        PoolId := View.PoolRefs[Rec^.RefStart[META_GF_TITLE]];
        if (PoolId >= 0) and (PoolId < View.PoolCount) then
        begin
          PE := @View.Pool[PoolId];
          ExtractNormalizedStem(View.OrigBytes, PE^.Off, PE^.Len, AnchorStem);
        end;
      end;
      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) and (AnchorFlags[PoolId] = 0) then
          begin
            AnchorFlags[PoolId] := 1;
            Inc(AnchorPoolCount);
          end;
        end;
      end;
    end;

    if (FieldsConcatUtf8 <> nil) and (FieldOffsets <> nil) then
    begin
      FStart := FieldOffsets[META_GF_TITLE];
      FEnd := FieldOffsets[META_GF_TITLE + 1];
      if (AnchorStem.Len < 4) and (FEnd > FStart) and (FStart >= 0) then
        ExtractNormalizedStem(FieldsConcatUtf8, FStart, FEnd - FStart, AnchorStem);

      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        FStart := FieldOffsets[F];
        FEnd := FieldOffsets[F + 1];
        if (FStart < 0) or (FEnd <= FStart) then
          Continue;
        Pos := FStart;
        while Pos < FEnd do
        begin
          SegEnd := Pos;
          while (SegEnd < FEnd) and (FieldsConcatUtf8[SegEnd] <> Ord('|')) do
            Inc(SegEnd);
          TStart := Pos;
          while (TStart < SegEnd) and (FieldsConcatUtf8[TStart] <= 32) do
            Inc(TStart);
          TEnd := SegEnd;
          while (TEnd > TStart) and (FieldsConcatUtf8[TEnd - 1] <= 32) do
            Dec(TEnd);
          if TEnd > TStart then
          begin
            PoolId := MatchExternalSegmentToPool(View, Byte(F), FieldsConcatUtf8 + TStart, TEnd - TStart);
            if (PoolId >= 0) and (AnchorFlags[PoolId] = 0) then
            begin
              AnchorFlags[PoolId] := 1;
              Inc(AnchorPoolCount);
            end;
          end;
          Pos := SegEnd + 1;
        end;
      end;
    end;

    AnchorNormSq := 0.0;
    if AnchorPoolCount > 0 then
    begin
      for I := 0 to View.PoolCount - 1 do
      begin
        if AnchorFlags[I] <> 0 then
          AnchorNormSq := AnchorNormSq + WeightsSq[I];
      end;
    end;
    if AnchorNormSq > 0.0 then
      AnchorNorm := Sqrt(AnchorNormSq)
    else
      AnchorNorm := 0.0;

    SeriesCount := 0;
    PoolTopCount := 0;

    for I := 0 to View.Count - 1 do
    begin
      if (I = AnchorIdx) or ((AnchorGalleryId <> 0) and (View.Ids[I] = AnchorGalleryId)) then
        Continue;

      Rec := @View.Recs[I];
      DotSum := 0.0;
      SameCreator := False;
      SameParody := False;

      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) and (AnchorFlags[PoolId] <> 0) then
          begin
            WSq := WeightsSq[PoolId];
            DotSum := DotSum + WSq;
            if (F = META_GF_ARTIST) or (F = META_GF_GROUP) then
              SameCreator := True
            else if (F = META_GF_PARODY) and (WSq > 1.5) then
              SameParody := True;
          end;
        end;
      end;

      IsSeries := False;
      if (MaxSeries > 0) and (AnchorStem.Len >= 5) and (Rec^.RefCount[META_GF_TITLE] > 0) then
      begin
        PoolId := View.PoolRefs[Rec^.RefStart[META_GF_TITLE]];
        if (PoolId >= 0) and (PoolId < View.PoolCount) then
        begin
          PE := @View.Pool[PoolId];
          ExtractNormalizedStem(View.OrigBytes, PE^.Off, PE^.Len, CandStem);
          SeriesScore := ScoreSeriesMatch(AnchorStem, CandStem, SameCreator, SameParody);
          if SeriesScore > 0 then
          begin
            IsSeries := True;
            if SeriesCount < META_SIM_MAX_RESULTS then
            begin
              SeriesPool[SeriesCount].ItemIdx := I;
              SeriesPool[SeriesCount].GalleryId := View.Ids[I];
              SeriesPool[SeriesCount].Score := SeriesScore;
              Inc(SeriesCount);
            end
            else
            begin
              WorstPos := 0;
              for K := 1 to SeriesCount - 1 do
                if SeriesPool[K].Score < SeriesPool[WorstPos].Score then
                  WorstPos := K;
              if SeriesScore > SeriesPool[WorstPos].Score then
              begin
                SeriesPool[WorstPos].ItemIdx := I;
                SeriesPool[WorstPos].GalleryId := View.Ids[I];
                SeriesPool[WorstPos].Score := SeriesScore;
              end;
            end;
          end;
        end;
      end;

      if IsSeries then
        Continue;

      if (AnchorNorm > 1.0e-6) and (ItemNorms[I] > 1.0e-6) and (DotSum > 0.0) then
      begin
        RelScore := DotSum / (AnchorNorm * ItemNorms[I]);
        if SameCreator then
          RelScore := RelScore + 0.08;
        if SameParody then
          RelScore := RelScore + 0.05;
        if RelScore >= MIN_REL_SCORE then
        begin
          if PoolTopCount < MMR_POOL_CAP then
          begin
            SimPool[PoolTopCount].ItemIdx := I;
            SimPool[PoolTopCount].GalleryId := View.Ids[I];
            SimPool[PoolTopCount].Relevance := RelScore;
            SimPool[PoolTopCount].Selected := False;
            Inc(PoolTopCount);
          end
          else
          begin
            WorstPos := 0;
            WorstRel := SimPool[0].Relevance;
            for K := 1 to PoolTopCount - 1 do
            begin
              if SimPool[K].Relevance < WorstRel then
              begin
                WorstRel := SimPool[K].Relevance;
                WorstPos := K;
              end;
            end;
            if RelScore > WorstRel then
            begin
              SimPool[WorstPos].ItemIdx := I;
              SimPool[WorstPos].GalleryId := View.Ids[I];
              SimPool[WorstPos].Relevance := RelScore;
              SimPool[WorstPos].Selected := False;
            end;
          end;
        end;
      end;
    end;

    { Sort Series candidates descending by Score }
    for I := 0 to SeriesCount - 2 do
      for K := I + 1 to SeriesCount - 1 do
        if SeriesPool[K].Score > SeriesPool[I].Score then
        begin
          SwapSeries := SeriesPool[I];
          SeriesPool[I] := SeriesPool[K];
          SeriesPool[K] := SwapSeries;
        end;

    if (OutSeriesIds <> nil) and (MaxSeries > 0) then
    begin
      if SeriesCount > MaxSeries then
        OutSeriesCount := MaxSeries
      else
        OutSeriesCount := SeriesCount;
      for I := 0 to OutSeriesCount - 1 do
        OutSeriesIds[I] := SeriesPool[I].GalleryId;
    end;

    { Greedy Maximal Marginal Relevance (MMR, lambda = 0.68) selection }
    if (OutSimilarIds <> nil) and (MaxSimilar > 0) and (PoolTopCount > 0) then
    begin
      for PickStep := 0 to MaxSimilar - 1 do
      begin
        BestIdx := -1;
        BestMmr := -1.0e9;
        for I := 0 to PoolTopCount - 1 do
        begin
          if SimPool[I].Selected then
            Continue;
          MaxRedundancy := 0.0;
          if PickStep > 0 then
          begin
            for K := 0 to PoolTopCount - 1 do
            begin
              if not SimPool[K].Selected then
                Continue;
              PairSim := ComputePairCosine(
                View,
                SimPool[I].ItemIdx,
                SimPool[K].ItemIdx,
                WeightsSq,
                ItemNorms[SimPool[I].ItemIdx],
                ItemNorms[SimPool[K].ItemIdx],
                StampBuf,
                StampGen
              );
              if PairSim > MaxRedundancy then
                MaxRedundancy := PairSim;
            end;
          end;
          MmrVal := MMR_LAMBDA * SimPool[I].Relevance - MMR_DIVERSITY * MaxRedundancy;
          if MmrVal > BestMmr then
          begin
            BestMmr := MmrVal;
            BestIdx := I;
          end;
        end;
        if BestIdx < 0 then
          Break;
        SimPool[BestIdx].Selected := True;
        OutSimilarIds[OutSimilarCount] := SimPool[BestIdx].GalleryId;
        Inc(OutSimilarCount);
      end;
    end;

    Result := True;
  finally
    SimFree(StampBuf);
    SimFree(AnchorFlags);
    SimFree(ItemNorms);
    SimFree(WeightsSq);
    SimFree(DocFreq);
  end;
end;

end.
