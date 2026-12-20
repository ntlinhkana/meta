unit meta_similarity;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_SIM_MAX_RESULTS = 64;
  META_SIM_MAX_QUERY_ENTITIES = 192;
  META_SIM_MAX_TITLE_VARIANTS = 6;

function MetaRecommendSimilarInCorpus(
  CorpusId: LongInt;
  AnchorGalleryId: LongInt;
  FieldsConcatUtf8: PByte;
  FieldsBytesLen: LongInt;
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
  MMR_POOL_CAP = 64;
  MMR_LAMBDA = 0.68;
  MMR_DIVERSITY = 0.32;
  MIN_REL_SCORE = 0.075;
  SLATE_WINDOW_SIZE = 20;
  MAX_ANCHOR_CREATOR_PER_SLATE = 3;
  MAX_OTHER_CREATOR_PER_SLATE = 2;
  PRE_MMR_MAX_ANCHOR_CREATOR = 6;
  PRE_MMR_MAX_OTHER_CREATOR = 4;
  CREATOR_SPACING_PENALTY = 0.28;
  PART_KIND_NONE = 0;
  PART_KIND_EXPLICIT = 1;
  PART_KIND_SECOND_OR_THIRD = 2;
  PART_KIND_MIDDLE_KANJI = 3;

type
  PSingle = ^Single;

  TTitleStem = record
    Buf: array[0..MAX_STEM_LEN - 1] of Byte;
    Len: LongInt;
    ChapterNum: LongInt;
    PartKind: Byte;
  end;

  TSeriesCand = record
    ItemIdx: LongInt;
    GalleryId: LongInt;
    Score: LongInt;
    ChapterNum: LongInt;
    PartKind: Byte;
  end;

  TSimCand = record
    ItemIdx: LongInt;
    GalleryId: LongInt;
    CreatorPoolId: LongInt;
    IsAnchorCreator: Boolean;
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

function MatchInPipeList(LowerBuf: PByte; Off, Len: LongInt; ListPtr: PAnsiChar): Boolean;
var
  P, S, K: LongInt;
  Eq: Boolean;
begin
  Result := False;
  if (Len <= 0) or (ListPtr = nil) then
    Exit(False);
  P := 0;
  while ListPtr[P] <> #0 do
  begin
    S := P;
    while (ListPtr[P] <> #0) and (ListPtr[P] <> '|') do
      Inc(P);
    if P - S = Len then
    begin
      Eq := True;
      for K := 0 to Len - 1 do
      begin
        if MetaFuzzyLowerByte(LowerBuf[Off + K]) <> Byte(ListPtr[S + K]) then
        begin
          Eq := False;
          Break;
        end;
      end;
      if Eq then
        Exit(True);
    end;
    if ListPtr[P] = '|' then
      Inc(P);
  end;
end;

function IsOriginalParody(LowerBuf: PByte; Off, Len: LongInt): Boolean; inline;
begin
  Result := MatchInPipeList(LowerBuf, Off, Len, 'original');
end;

function IsBoilerplateOrFormatTag(LowerBuf: PByte; Off, Len: LongInt): Boolean;
begin
  Result := MatchInPipeList(
    LowerBuf, Off, Len,
    'translated|english|japanese|chinese|rewrite|digital|incomplete|sample|replaced|mosaic censorship|full censorship|uncensored|sole female|sole male|multi-work series|story arc|tankoubon|doujinshi|manga|misc|artistcg|gamecg|imageset|western|non-h'
  );
end;

function IsKnownMegaGenericTag(LowerBuf: PByte; Off, Len: LongInt): Boolean;
begin
  Result := MatchInPipeList(
    LowerBuf, Off, Len,
    'big breasts|sole female|sole male|nakadashi|group|stockings|blowjob|schoolgirl uniform|full color|anal|defloration|glasses|lolicon|shotacon|ahegao|paizuri|rape|x-ray|femdom|multi-work series|story arc|tankoubon'
  );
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
    META_GF_CHARACTER: Result := 3.60;
    META_GF_PARODY:
      if IsOriginalParody(LowerBuf, Off, Len) then
        Result := 0.0
      else
        Result := 3.40;
    META_GF_TAG:
      if IsBoilerplateOrFormatTag(LowerBuf, Off, Len) then
        Result := 0.0
      else
        Result := 2.25;
  else
    Result := 0.0;
  end;
end;

function FastLnPositive(X: Single): Single;
const
  LN2_HI: Single = 0.693145751953125;
  LN2_LO: Single = 1.428606765330187e-6;
type
  TFloatBits = record
    case Byte of
      0: (F: Single);
      1: (I: DWord);
  end;
var
  U: TFloatBits;
  ExpVal: LongInt;
  MantBits: DWord;
  M, T, T2, Poly: Single;
begin
  if X <= 0.0 then
    Exit(0.0);
  U.F := X;
  ExpVal := LongInt((U.I shr 23) and $FF) - 127;
  MantBits := (U.I and $007FFFFF) or $3F800000;
  if MantBits >= $3FB504F3 then
  begin
    MantBits := MantBits - $00800000;
    Inc(ExpVal);
  end;
  U.I := MantBits;
  M := U.F;
  T := (M - 1.0) / (M + 1.0);
  T2 := T * T;
  Poly := 1.0 + T2 * (0.3333333333 + T2 * (0.2 + T2 * (0.1428571429 + T2 * 0.1111111111)));
  Result := Single(ExpVal) * LN2_HI + (Single(ExpVal) * LN2_LO + 2.0 * T * Poly);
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
    RawGlobalIdf := FastLnPositive((GLOBAL_CORPUS_DOCS + 1.0) / (GlobalCount + 10.0));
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

function MatchRawBytes(Buf: PByte; Pos, Lim: LongInt; Pat: PAnsiChar; PatLen: LongInt): Boolean;
var
  K: LongInt;
begin
  if (Pos < 0) or (Pos + PatLen > Lim) then
    Exit(False);
  for K := 0 to PatLen - 1 do
    if Buf[Pos + K] <> Byte(Pat[K]) then
      Exit(False);
  Result := True;
end;

function IsJpCounter3(Buf: PByte; Pos, Lim: LongInt): Boolean;
var
  B0, B1, B2: Byte;
begin
  if Pos + 3 > Lim then
    Exit(False);
  B0 := Buf[Pos];
  B1 := Buf[Pos + 1];
  B2 := Buf[Pos + 2];
  Result :=
    ((B0 = $E8) and (B1 = $A9) and (B2 = $B1)) or
    ((B0 = $E8) and (B1 = $AF) and (B2 = $9D)) or
    ((B0 = $E7) and (B1 = $AB) and (B2 = $A0)) or
    ((B0 = $E5) and (B1 = $B7) and (B2 = $BB)) or
    ((B0 = $E5) and (B1 = $8D) and (B2 = $B7)) or
    ((B0 = $E9) and (B1 = $83) and (B2 = $A8)) or
    ((B0 = $E5) and (B1 = $9B) and (B2 = $9E)) or
    ((B0 = $E7) and (B1 = $AF) and (B2 = $87)) or
    ((B0 = $E5) and (B1 = $86) and (B2 = $8A)) or
    ((B0 = $E5) and (B1 = $86) and (B2 = $8C)) or
    ((B0 = $E7) and (B1 = $AF) and (B2 = $80)) or
    ((B0 = $E8) and (B1 = $8A) and (B2 = $82)) or
    ((B0 = $E5) and (B1 = $B9) and (B2 = $95)) or
    ((B0 = $E9) and (B1 = $9B) and (B2 = $86)) or
    ((B0 = $E5) and (B1 = $BC) and (B2 = $BE));
end;

function ParseAsciiPartInt(Buf: PByte; S, E: LongInt): LongInt;
var
  Idx, Acc: LongInt;
begin
  if (S >= E) or (E - S > 4) then
    Exit(-1);
  Acc := 0;
  for Idx := S to E - 1 do
  begin
    if (Buf[Idx] < Ord('0')) or (Buf[Idx] > Ord('9')) then
      Exit(-1);
    Acc := Acc * 10 + (LongInt(Buf[Idx]) - Ord('0'));
  end;
  if (Acc >= 1) and (Acc <= 199) then
    Result := Acc
  else
    Result := -1;
end;

function ParseRomanToken(Buf: PByte; S, E: LongInt): LongInt;
const
  ROMAN_LIST: PAnsiChar = 'i|ii|iii|iv|v|vi|vii|viii|ix|x';
var
  P, St, K, Idx, Len: LongInt;
  Eq: Boolean;
begin
  Len := E - S;
  Result := -1;
  if (Len <= 0) or (Len > 4) then
    Exit(-1);
  P := 0;
  Idx := 1;
  while ROMAN_LIST[P] <> #0 do
  begin
    St := P;
    while (ROMAN_LIST[P] <> #0) and (ROMAN_LIST[P] <> '|') do
      Inc(P);
    if P - St = Len then
    begin
      Eq := True;
      for K := 0 to Len - 1 do
        if Buf[S + K] <> Byte(ROMAN_LIST[St + K]) then
        begin
          Eq := False;
          Break;
        end;
      if Eq then
        Exit(Idx);
    end;
    Inc(Idx);
    if ROMAN_LIST[P] = '|' then
      Inc(P);
  end;
end;

function HasLatinPartPrefixAttached(Buf: PByte; S, E: LongInt; out Val: LongInt): Boolean;
var
  DPos: LongInt;
begin
  Val := -1;
  Result := False;
  if E - S < 3 then
    Exit(False);
  DPos := S;
  while (DPos < E) and ((Buf[DPos] < Ord('0')) or (Buf[DPos] > Ord('9'))) do
    Inc(DPos);
  if (DPos <= S) or (DPos >= E) then
    Exit(False);
  if not MatchInPipeList(Buf, S, DPos - S, 'part|vol|ch|ep|pt|no|chapter|volume') then
    Exit(False);
  Val := ParseAsciiPartInt(Buf, DPos, E);
  Result := Val > 0;
end;

function IsPureBracketPartUtf8(Src: PByte; StartOff, RawLen: LongInt): Boolean;
var
  Tmp: array[0..47] of Byte;
  TLen, I, P, TokE, NumVal, SlashPos, RightVal: LongInt;
  B, B1, B2, Low: Byte;
  PrevSpace: Boolean;
begin
  Result := False;
  if (Src = nil) or (RawLen <= 0) or (RawLen > 48) then
    Exit(False);
  TLen := 0;
  PrevSpace := True;
  I := 0;
  while I < RawLen do
  begin
    B := Src[StartOff + I];
    if (B >= $E0) and (I + 2 < RawLen) then
    begin
      B1 := Src[StartOff + I + 1];
      B2 := Src[StartOff + I + 2];
      if (B = $E3) and (B1 = $80) and (B2 = $80) then
      begin
        if (not PrevSpace) and (TLen < 47) then begin Tmp[TLen] := Ord(' '); Inc(TLen); PrevSpace := True; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BC) and (B2 >= $90) and (B2 <= $99) then
      begin
        if TLen < 47 then begin Tmp[TLen] := Ord('0') + (B2 - $90); Inc(TLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BC) and (B2 >= $A1) and (B2 <= $BA) then
      begin
        if TLen < 47 then begin Tmp[TLen] := Ord('a') + (B2 - $A1); Inc(TLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BD) and (B2 >= $81) and (B2 <= $9A) then
      begin
        if TLen < 47 then begin Tmp[TLen] := Ord('a') + (B2 - $81); Inc(TLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
    end;
    Low := MetaFuzzyLowerByte(B);
    if (Low <= 32) or (Low in [Ord('.'), Ord(':'), Ord('-'), Ord('_')]) then
    begin
      if (not PrevSpace) and (TLen < 47) then begin Tmp[TLen] := Ord(' '); Inc(TLen); PrevSpace := True; end;
    end
    else if TLen < 47 then
    begin
      Tmp[TLen] := Low;
      Inc(TLen);
      PrevSpace := False;
    end;
    Inc(I);
  end;
  while (TLen > 0) and (Tmp[TLen - 1] = Ord(' ')) do
    Dec(TLen);
  if TLen <= 0 then
    Exit(False);

  if (TLen = 3) and (Tmp[0] = $E4) and (Tmp[1] = $B8) and
     ((Tmp[2] = $8A) or (Tmp[2] = $AD) or (Tmp[2] = $8B)) then
    Exit(True);

  if (TLen = 6) and (
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$89#$8D#$E7#$B7#$A8, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$89#$8D#$E7#$AF#$87, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$AD#$E7#$B7#$A8, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$AD#$E7#$AF#$87, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$BE#$8C#$E7#$B7#$A8, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$BE#$8C#$E7#$AF#$87, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$90#$8E#$E7#$AF#$87, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$90#$8E#$E7#$BC#$96, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8A#$E5#$B7#$BB, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8A#$E5#$8D#$B7, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8A#$E7#$AF#$87, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$AD#$E5#$B7#$BB, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$AD#$E5#$8D#$B7, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8B#$E5#$B7#$BB, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8B#$E5#$8D#$B7, 6) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E4#$B8#$8B#$E7#$AF#$87, 6)) then
    Exit(True);

  if (TLen = 9) and (
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$AE#$8C#$E7#$B5#$90#$E7#$B7#$A8, 9) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$AE#$8C#$E7#$B5#$90#$E7#$AF#$87, 9) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E5#$AE#$8C#$E7#$BB#$93#$E7#$AF#$87, 9) or
      MatchRawBytes(@Tmp[0], 0, TLen, #$E7#$95#$AA#$E5#$A4#$96#$E7#$B7#$A8, 9)) then
    Exit(True);

  if MatchRawBytes(@Tmp[0], 0, TLen, #$E7#$AC#$AC, 3) then
  begin
    P := 3;
    while (P < TLen) and (Tmp[P] = Ord(' ')) do Inc(P);
    TokE := P;
    while (TokE < TLen) and (Tmp[TokE] >= Ord('0')) and (Tmp[TokE] <= Ord('9')) do Inc(TokE);
    if (ParseAsciiPartInt(@Tmp[0], P, TokE) > 0) and (TokE + 3 = TLen) and IsJpCounter3(@Tmp[0], TokE, TLen) then
      Exit(True);
  end;

  if MatchRawBytes(@Tmp[0], 0, TLen, #$E3#$81#$9D#$E3#$81#$AE, 6) then
  begin
    P := 6;
    while (P < TLen) and (Tmp[P] = Ord(' ')) do Inc(P);
    if ParseAsciiPartInt(@Tmp[0], P, TLen) > 0 then
      Exit(True);
  end;

  if (Tmp[0] >= Ord('0')) and (Tmp[0] <= Ord('9')) then
  begin
    P := 0;
    while (P < TLen) and (Tmp[P] >= Ord('0')) and (Tmp[P] <= Ord('9')) do Inc(P);
    if (ParseAsciiPartInt(@Tmp[0], 0, P) > 0) and (P + 3 = TLen) and IsJpCounter3(@Tmp[0], P, TLen) then
      Exit(True);
  end;

  if (Tmp[0] = Ord('#')) and (TLen >= 2) and (TLen <= 4) then
  begin
    if ParseAsciiPartInt(@Tmp[0], 1, TLen) > 0 then
      Exit(True);
  end;

  if HasLatinPartPrefixAttached(@Tmp[0], 0, TLen, NumVal) then
    Exit(True);

  SlashPos := -1;
  for I := 0 to TLen - 1 do
    if Tmp[I] = Ord('/') then
    begin
      SlashPos := I;
      Break;
    end;
  if (SlashPos >= 1) and (SlashPos <= 3) and (TLen - SlashPos - 1 >= 1) and (TLen - SlashPos - 1 <= 3) then
  begin
    NumVal := ParseAsciiPartInt(@Tmp[0], 0, SlashPos);
    RightVal := ParseAsciiPartInt(@Tmp[0], SlashPos + 1, TLen);
    if (NumVal >= 1) and (NumVal <= 99) and (RightVal >= NumVal) and (RightVal <= 99) then
      Exit(True);
  end;

  TokE := 0;
  while (TokE < TLen) and (Tmp[TokE] <> Ord(' ')) do Inc(TokE);
  if (TokE < TLen) and MatchInPipeList(@Tmp[0], 0, TokE, 'part|vol|ch|ep|pt|no|chapter|volume') then
  begin
    P := TokE;
    while (P < TLen) and (Tmp[P] = Ord(' ')) do Inc(P);
    NumVal := ParseAsciiPartInt(@Tmp[0], P, TLen);
    if NumVal < 0 then NumVal := ParseRomanToken(@Tmp[0], P, TLen);
    if NumVal > 0 then
      Exit(True);
  end;

  if (TokE = TLen) then
  begin
    NumVal := ParseAsciiPartInt(@Tmp[0], 0, TLen);
    if (NumVal >= 1) and (NumVal <= 99) then
      Exit(True);
  end;
end;

procedure StripCjkReleaseTokenInPlace(Work: PByte; WLen: LongInt; Pat: PAnsiChar; PatLen: LongInt);
var
  I, K: LongInt;
begin
  if (PatLen <= 0) or (WLen < PatLen) then
    Exit;
  I := 0;
  while I <= WLen - PatLen do
  begin
    if MatchRawBytes(Work, I, WLen, Pat, PatLen) then
    begin
      for K := 0 to PatLen - 1 do
        Work[I + K] := Ord(' ');
      Inc(I, PatLen);
    end
    else
      Inc(I);
  end;
end;

procedure ExtractNormalizedStem(Src: PByte; StartOff, RawLen: LongInt; out Stem: TTitleStem);
const
  SEP_MARK = $1F;
var
  Work: array[0..255] of Byte;
  WLen, I, J, Depth, InnerStart, InnerEnd, EndTrim, NumVal, NumDigits, P, TokS, TokE, ScanEnd, K, OutLen: LongInt;
  B, B1, B2, Low, CloseAscii, CloseB0, CloseB1, CloseB2: Byte;
  PrevSpace, FoundPart, MatchedClose: Boolean;
begin
  Stem.Len := 0;
  Stem.ChapterNum := -1;
  Stem.PartKind := PART_KIND_NONE;
  if (Src = nil) or (RawLen <= 0) then
    Exit;
  if RawLen > 256 then
    RawLen := 256;

  WLen := 0;
  PrevSpace := True;
  I := 0;
  while I < RawLen do
  begin
    B := Src[StartOff + I];
    if B = Ord('|') then
      Break;

    if (B >= $E0) and (I + 2 < RawLen) then
    begin
      B1 := Src[StartOff + I + 1];
      B2 := Src[StartOff + I + 2];

      { Preserve CJK title quotes 「...」 『...』 〈...〉 《...》 as word boundaries }
      if (B = $E3) and (B1 = $80) and (B2 >= $88) and (B2 <= $8F) then
      begin
        if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
        Inc(I, 3);
        Continue;
      end;

      { Metadata CJK brackets 【...】 （...） ［...］ }
      if ((B = $E3) and (B1 = $80) and (B2 = $90)) or
         ((B = $EF) and (B1 = $BC) and ((B2 = $88) or (B2 = $BB))) then
      begin
        CloseB0 := B;
        CloseB1 := B1;
        if B2 = $90 then CloseB2 := $91
        else if B2 = $88 then CloseB2 := $89
        else CloseB2 := $BD;
        Depth := 1;
        InnerStart := I + 3;
        J := InnerStart;
        MatchedClose := False;
        while J < RawLen do
        begin
          if (J + 2 < RawLen) and (Src[StartOff + J] = B) and (Src[StartOff + J + 1] = B1) and (Src[StartOff + J + 2] = B2) then
          begin
            Inc(Depth);
            Inc(J, 3);
          end
          else if (J + 2 < RawLen) and (Src[StartOff + J] = CloseB0) and (Src[StartOff + J + 1] = CloseB1) and (Src[StartOff + J + 2] = CloseB2) then
          begin
            Dec(Depth);
            if Depth = 0 then
            begin
              InnerEnd := J;
              J := J + 3;
              MatchedClose := True;
              Break;
            end;
            Inc(J, 3);
          end
          else
            Inc(J);
        end;
        if MatchedClose then
        begin
          if (WLen >= 4) and IsPureBracketPartUtf8(Src, StartOff + InnerStart, InnerEnd - InnerStart) then
          begin
            if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
            K := InnerStart;
            while (K < InnerEnd) and (WLen < 255) do
            begin
              Low := MetaFuzzyLowerByte(Src[StartOff + K]);
              Work[WLen] := Low;
              Inc(WLen);
              PrevSpace := (Low <= 32);
              Inc(K);
            end;
            if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
          end
          else if (not PrevSpace) and (WLen < 255) then
          begin
            Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True;
          end;
          I := J;
          Continue;
        end;
        Inc(I, 3);
        Continue;
      end;

      if (B = $E3) and (B1 = $80) and (B2 = $80) then
      begin
        if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BC) and (B2 >= $90) and (B2 <= $99) then
      begin
        if WLen < 255 then begin Work[WLen] := Ord('0') + (B2 - $90); Inc(WLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BC) and (B2 >= $A1) and (B2 <= $BA) then
      begin
        if WLen < 255 then begin Work[WLen] := Ord('a') + (B2 - $A1); Inc(WLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $EF) and (B1 = $BD) and (B2 >= $81) and (B2 <= $9A) then
      begin
        if WLen < 255 then begin Work[WLen] := Ord('a') + (B2 - $81); Inc(WLen); PrevSpace := False; end;
        Inc(I, 3);
        Continue;
      end;
      if (B = $E2) and (B1 = $91) and (B2 >= $A0) and (B2 <= $B3) then
      begin
        NumVal := LongInt(B2 - $A0) + 1;
        if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); end;
        if (NumVal >= 10) and (WLen < 255) then begin Work[WLen] := Ord('0') + (NumVal div 10); Inc(WLen); end;
        if WLen < 255 then begin Work[WLen] := Ord('0') + (NumVal mod 10); Inc(WLen); end;
        if WLen < 255 then begin Work[WLen] := Ord(' '); Inc(WLen); end;
        PrevSpace := True;
        Inc(I, 3);
        Continue;
      end;
      if ((B = $EF) and (B1 = $BC) and (B2 = $9A)) or
         ((B = $EF) and (B1 = $BD) and (B2 = $9E)) or
         ((B = $E3) and (B1 = $83) and (B2 = $BB)) or
         ((B = $E2) and (B1 = $80) and ((B2 = $93) or (B2 = $94))) then
      begin
        if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); end;
        if WLen < 255 then begin Work[WLen] := SEP_MARK; Inc(WLen); end;
        if WLen < 255 then begin Work[WLen] := Ord(' '); Inc(WLen); end;
        PrevSpace := True;
        Inc(I, 3);
        Continue;
      end;
    end;

    { ASCII metadata brackets: square, round, curly }
    if (B = Ord('[')) or (B = Ord('(')) or (B = Ord('{')) then
    begin
      if B = Ord('[') then CloseAscii := Ord(']')
      else if B = Ord('(') then CloseAscii := Ord(')')
      else CloseAscii := Ord('}');
      Depth := 1;
      InnerStart := I + 1;
      J := InnerStart;
      MatchedClose := False;
      while J < RawLen do
      begin
        if Src[StartOff + J] = B then Inc(Depth)
        else if Src[StartOff + J] = CloseAscii then
        begin
          Dec(Depth);
          if Depth = 0 then
          begin
            InnerEnd := J;
            Inc(J);
            MatchedClose := True;
            Break;
          end;
        end;
        Inc(J);
      end;
      if MatchedClose then
      begin
        if (WLen >= 4) and IsPureBracketPartUtf8(Src, StartOff + InnerStart, InnerEnd - InnerStart) then
        begin
          if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
          K := InnerStart;
          while (K < InnerEnd) and (WLen < 255) do
          begin
            Low := MetaFuzzyLowerByte(Src[StartOff + K]);
            if (Low <= 32) or (Low in [Ord('.'), Ord(':'), Ord('-'), Ord('_')]) then
            begin
              if not PrevSpace then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
            end
            else
            begin
              Work[WLen] := Low; Inc(WLen); PrevSpace := False;
            end;
            Inc(K);
          end;
          if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
        end
        else if (not PrevSpace) and (WLen < 255) then
        begin
          Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True;
        end;
        I := J;
        Continue;
      end;
      Inc(I);
      Continue;
    end;

    Low := MetaFuzzyLowerByte(B);
    if (Low = Ord('-')) or (Low = Ord(':')) or (Low = Ord('~')) then
    begin
      if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); end;
      if WLen < 255 then begin Work[WLen] := SEP_MARK; Inc(WLen); end;
      if WLen < 255 then begin Work[WLen] := Ord(' '); Inc(WLen); end;
      PrevSpace := True;
    end
    else if (Low <= 32) or (Low in [Ord('_'), Ord('.'), Ord('#'), Ord('/')]) then
    begin
      if (not PrevSpace) and (WLen < 255) then begin Work[WLen] := Ord(' '); Inc(WLen); PrevSpace := True; end;
    end
    else if WLen < 255 then
    begin
      Work[WLen] := Low;
      Inc(WLen);
      PrevSpace := False;
    end;
    Inc(I);
  end;

  { Strip common outside-bracket CJK release markers }
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E4#$B8#$AD#$E5#$9B#$BD#$E7#$BF#$BB#$E8#$A8#$B3, 12);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E3#$83#$87#$E3#$82#$B8#$E3#$82#$BF#$E3#$83#$AB#$E7#$89#$88, 15);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E7#$84#$A1#$E4#$BF#$AE#$E6#$AD#$A3, 9);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E6#$97#$A0#$E4#$BF#$AE#$E6#$AD#$A3, 9);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E4#$B8#$AD#$E5#$9B#$BD#$E8#$AA#$9E, 9);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E6#$BC#$A2#$E5#$8C#$96, 6);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E6#$B1#$89#$E5#$8C#$96, 6);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E8#$8B#$B1#$E8#$A8#$B3, 6);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, #$E4#$B8#$AD#$E6#$96#$87, 6);
  StripCjkReleaseTokenInPlace(@Work[0], WLen, 'dl'#$E7#$89#$88, 5);

  while (WLen > 0) and ((Work[WLen - 1] = Ord(' ')) or (Work[WLen - 1] = SEP_MARK)) do
    Dec(WLen);

  EndTrim := WLen;
  FoundPart := False;

  { 1. Japanese & Simplified/Traditional Chinese part markers anywhere after prefix }
  I := 4;
  while (I < WLen) and (not FoundPart) do
  begin
    if MatchRawBytes(@Work[0], I, WLen, #$E5#$AE#$8C#$E7#$B5#$90#$E7#$B7#$A8, 9) or
       MatchRawBytes(@Work[0], I, WLen, #$E5#$AE#$8C#$E7#$B5#$90#$E7#$AF#$87, 9) or
       MatchRawBytes(@Work[0], I, WLen, #$E5#$AE#$8C#$E7#$BB#$93#$E7#$AF#$87, 9) or
       MatchRawBytes(@Work[0], I, WLen, #$E5#$AE#$8C#$E7#$BB#$93#$E7#$BC#$96, 9) then
    begin
      Stem.ChapterNum := 4; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E7#$95#$AA#$E5#$A4#$96#$E7#$B7#$A8, 9) or
            MatchRawBytes(@Work[0], I, WLen, #$E7#$95#$AA#$E5#$A4#$96#$E7#$AF#$87, 9) then
    begin
      Stem.ChapterNum := 99; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E5#$89#$8D#$E7#$B7#$A8, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E5#$89#$8D#$E7#$AF#$87, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8A#$E5#$B7#$BB, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8A#$E5#$8D#$B7, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8A#$E7#$AF#$87, 6) then
    begin
      Stem.ChapterNum := 1; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$AD#$E7#$B7#$A8, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$AD#$E7#$AF#$87, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$AD#$E5#$B7#$BB, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$AD#$E5#$8D#$B7, 6) then
    begin
      Stem.ChapterNum := 2; Stem.PartKind := PART_KIND_MIDDLE_KANJI; EndTrim := I; FoundPart := True;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E5#$BE#$8C#$E7#$B7#$A8, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E5#$BE#$8C#$E7#$AF#$87, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E5#$90#$8E#$E7#$AF#$87, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E5#$90#$8E#$E7#$BC#$96, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8B#$E5#$B7#$BB, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8B#$E5#$8D#$B7, 6) or
            MatchRawBytes(@Work[0], I, WLen, #$E4#$B8#$8B#$E7#$AF#$87, 6) then
    begin
      Stem.ChapterNum := 2; Stem.PartKind := PART_KIND_SECOND_OR_THIRD; EndTrim := I; FoundPart := True;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E7#$AC#$AC, 3) then
    begin
      P := I + 3;
      while (P < WLen) and (Work[P] = Ord(' ')) do Inc(P);
      TokS := P;
      while (P < WLen) and (Work[P] >= Ord('0')) and (Work[P] <= Ord('9')) do Inc(P);
      NumVal := ParseAsciiPartInt(@Work[0], TokS, P);
      if (NumVal > 0) and IsJpCounter3(@Work[0], P, WLen) and
         ((P + 3 >= WLen) or (Work[P + 3] = Ord(' ')) or (Work[P + 3] = SEP_MARK) or
          (Work[P + 3] = Ord('-')) or (Work[P + 3] = Ord(':')) or (Work[P + 3] = Ord('~')) or
          (Work[P + 3] = Ord('!')) or (Work[P + 3] = Ord('?')) or (Work[P + 3] = Ord('.'))) then
      begin
        Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
      end;
    end
    else if MatchRawBytes(@Work[0], I, WLen, #$E3#$81#$9D#$E3#$81#$AE, 6) then
    begin
      P := I + 6;
      while (P < WLen) and (Work[P] = Ord(' ')) do Inc(P);
      TokS := P;
      while (P < WLen) and (Work[P] >= Ord('0')) and (Work[P] <= Ord('9')) do Inc(P);
      NumVal := ParseAsciiPartInt(@Work[0], TokS, P);
      if (NumVal > 0) and
         ((P >= WLen) or (Work[P] = Ord(' ')) or (Work[P] = SEP_MARK) or
          (Work[P] = Ord('-')) or (Work[P] = Ord(':')) or (Work[P] = Ord('~')) or
          (Work[P] = Ord('!')) or (Work[P] = Ord('?')) or (Work[P] = Ord('.'))) then
      begin
        Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
      end;
    end
    else if (Work[I] >= Ord('0')) and (Work[I] <= Ord('9')) and
            ((I = 0) or (Work[I - 1] < Ord('0')) or (Work[I - 1] > Ord('9'))) then
    begin
      P := I;
      while (P < WLen) and (Work[P] >= Ord('0')) and (Work[P] <= Ord('9')) do Inc(P);
      NumVal := ParseAsciiPartInt(@Work[0], I, P);
      if (NumVal > 0) and IsJpCounter3(@Work[0], P, WLen) and
         ((P + 3 >= WLen) or (Work[P + 3] = Ord(' ')) or (Work[P + 3] = SEP_MARK) or
          (Work[P + 3] = Ord('-')) or (Work[P + 3] = Ord(':')) or (Work[P + 3] = Ord('~')) or
          (Work[P + 3] = Ord('!')) or (Work[P + 3] = Ord('?')) or (Work[P + 3] = Ord('.'))) then
      begin
        Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := I; FoundPart := True;
      end;
    end;
    Inc(I);
  end;

  { 2. Trailing CJK single-kanji 上/中/下 }
  if (not FoundPart) and (WLen >= 7) and
     ((Work[WLen - 4] = Ord(' ')) or (Work[WLen - 4] = SEP_MARK)) and
     (Work[WLen - 3] = $E4) and (Work[WLen - 2] = $B8) then
  begin
    if Work[WLen - 1] = $8A then
    begin
      Stem.ChapterNum := 1; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := WLen - 4; FoundPart := True;
    end
    else if Work[WLen - 1] = $AD then
    begin
      Stem.ChapterNum := 2; Stem.PartKind := PART_KIND_MIDDLE_KANJI; EndTrim := WLen - 4; FoundPart := True;
    end
    else if Work[WLen - 1] = $8B then
    begin
      Stem.ChapterNum := 2; Stem.PartKind := PART_KIND_SECOND_OR_THIRD; EndTrim := WLen - 4; FoundPart := True;
    end;
  end;

  { 3. Explicit Latin part/vol/ch/ep markers & standalone numbers/Romans }
  if not FoundPart then
  begin
    I := 0;
    while (I < WLen) and (not FoundPart) do
    begin
      while (I < WLen) and ((Work[I] = Ord(' ')) or (Work[I] = SEP_MARK)) do Inc(I);
      if I >= WLen then Break;
      TokS := I;
      while (I < WLen) and (Work[I] <> Ord(' ')) and (Work[I] <> SEP_MARK) do Inc(I);
      TokE := I;
      if TokS >= 4 then
      begin
        if HasLatinPartPrefixAttached(@Work[0], TokS, TokE, NumVal) then
        begin
          Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := TokS; FoundPart := True;
        end
        else if MatchInPipeList(@Work[0], TokS, TokE - TokS, 'part|vol|ch|ep|pt|no|chapter|volume') then
        begin
          P := TokE;
          while (P < WLen) and ((Work[P] = Ord(' ')) or (Work[P] = SEP_MARK)) do Inc(P);
          ScanEnd := P;
          while (ScanEnd < WLen) and (Work[ScanEnd] <> Ord(' ')) and (Work[ScanEnd] <> SEP_MARK) do Inc(ScanEnd);
          NumVal := ParseAsciiPartInt(@Work[0], P, ScanEnd);
          if NumVal < 0 then NumVal := ParseRomanToken(@Work[0], P, ScanEnd);
          if NumVal > 0 then begin Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := TokS; FoundPart := True; end;
        end
        else
        begin
          P := TokE;
          while (P < WLen) and (Work[P] = Ord(' ')) do Inc(P);
          if (P >= WLen) or (Work[P] = SEP_MARK) then
          begin
            NumVal := ParseAsciiPartInt(@Work[0], TokS, TokE);
            if NumVal < 0 then NumVal := ParseRomanToken(@Work[0], TokS, TokE);
            if NumVal > 0 then begin Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := TokS; FoundPart := True; end;
          end;
        end;
      end;
    end;
  end;

  { 4. Digits directly attached to trailing CJK token (e.g., 秘密の夏休み4) }
  if (not FoundPart) and (WLen >= 5) then
  begin
    P := WLen;
    NumDigits := 0;
    while (P > 0) and (Work[P - 1] >= Ord('0')) and (Work[P - 1] <= Ord('9')) and (NumDigits < 3) do
    begin
      Dec(P); Inc(NumDigits);
    end;
    if (NumDigits > 0) and (P >= 4) and (Work[P - 1] >= $80) then
    begin
      NumVal := ParseAsciiPartInt(@Work[0], P, WLen);
      if NumVal > 0 then begin Stem.ChapterNum := NumVal; Stem.PartKind := PART_KIND_EXPLICIT; EndTrim := P; end;
    end;
  end;

  while (EndTrim > 0) and ((Work[EndTrim - 1] = Ord(' ')) or (Work[EndTrim - 1] = SEP_MARK)) do
    Dec(EndTrim);
  if EndTrim < 4 then
  begin
    EndTrim := WLen;
    Stem.ChapterNum := -1;
    Stem.PartKind := PART_KIND_NONE;
  end;

  OutLen := 0;
  PrevSpace := True;
  for K := 0 to EndTrim - 1 do
  begin
    B := Work[K];
    if (B = Ord(' ')) or (B = SEP_MARK) then
    begin
      if (not PrevSpace) and (OutLen < MAX_STEM_LEN) then
      begin
        Stem.Buf[OutLen] := Ord(' '); Inc(OutLen); PrevSpace := True;
      end;
    end
    else if OutLen < MAX_STEM_LEN then
    begin
      Stem.Buf[OutLen] := B; Inc(OutLen); PrevSpace := False;
    end;
  end;
  while (OutLen > 0) and (Stem.Buf[OutLen - 1] = Ord(' ')) do
    Dec(OutLen);
  Stem.Len := OutLen;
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
  MinLen, MaxLen, AllowedDist, Dist, PrefixMatch, MaxPrefixDelta: LongInt;
  NextByte: Byte;
  BoundaryOk, RatioOk: Boolean;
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
    if SameCreator or (SameParody and (AnchorStem.Len >= 8)) or
       ((AnchorStem.Len >= 12) and (AnchorStem.ChapterNum > 0) and
        (CandStem.ChapterNum > 0) and (AnchorStem.ChapterNum <> CandStem.ChapterNum)) then
    begin
      if (CandStem.ChapterNum = AnchorStem.ChapterNum) and
         (CandStem.PartKind = AnchorStem.PartKind) then
        Exit(-1);
      Result := 10000;
      if SameCreator then Inc(Result, 2500);
      if SameParody then Inc(Result, 1000);
      if (AnchorStem.ChapterNum >= 0) and (CandStem.ChapterNum >= 0) and
         (CandStem.ChapterNum <> AnchorStem.ChapterNum) then
        Inc(Result, 1500 - Abs(CandStem.ChapterNum - AnchorStem.ChapterNum) * 20);
      Exit(Result);
    end;
    Exit(0);
  end;

  { Prefix stem match when creator or parody matches }
  if SameCreator then
    MaxPrefixDelta := 24
  else
    MaxPrefixDelta := 14;
  if (SameCreator or SameParody) and (MinLen >= 10) and
     (MaxLen > MinLen) and (MaxLen <= MinLen + MaxPrefixDelta) then
  begin
    PrefixMatch := 0;
    while (PrefixMatch < MinLen) and (AnchorStem.Buf[PrefixMatch] = CandStem.Buf[PrefixMatch]) do
      Inc(PrefixMatch);
    if PrefixMatch = MinLen then
    begin
      if AnchorStem.Len > CandStem.Len then
        NextByte := AnchorStem.Buf[MinLen]
      else
        NextByte := CandStem.Buf[MinLen];
      BoundaryOk := (NextByte = 32) or (NextByte >= 128);
      RatioOk := (AnchorStem.ChapterNum > 0) or (CandStem.ChapterNum > 0) or
                 (MinLen * 100 >= MaxLen * 65);
      if BoundaryOk and RatioOk then
      begin
        if SameCreator then
          Exit(10400)
        else
          Exit(9200);
      end;
    end;
  end;

  if MaxLen - MinLen > 2 then
    Exit(0);
  if MinLen < 6 then
    Exit(0);
  if not (SameCreator or (SameParody and (MinLen >= 8))) then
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
  FieldsBytesLen: LongInt;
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
  I, F, K, A, StartIdx, CountVal, PoolId, AnchorIdx, AnchorStemCount, NonMegaSharedTags: LongInt;
  Pos, SegEnd, TStart, TEnd, FStart, FEnd: LongInt;
  AnchorPoolCount, AnchorNonMegaTagCount, CandCreatorPoolId, CreatorPoolCount, CreatorWorstPos: LongInt;
  SlateStart, CreatorInSlate, CreatorTotal, SelIdx: LongInt;
  AnchorNormSq, ExtraAnchorNormSq, AnchorNorm, Mult, Idf, Damp, W, WSq, NormSq, DotSum, Cosine, RelScore: Single;
  AnchorStems: array[0..META_SIM_MAX_TITLE_VARIANTS - 1] of TTitleStem;
  CandStem: TTitleStem;
  Rec: PGalleryFieldRec;
  PE: PGalleryPoolEntry;
  SameCreator, SameParody, SameChar, AnchorHasParodyOrChar, IsSeries, IsSamePartEdition, PassesGate, PassesSameCreator, PassesCrossCreator, DupStem, ClusterHasThreePart: Boolean;
  SeriesScore, BestSeriesScore, BestCandChap, SeriesCount, PoolTopCount, BestIdx, PickStep, ResolvedAnchorChap, WriteIdx: LongInt;
  BestCandPartKind: Byte;
  SeriesPool: array[0..META_SIM_MAX_RESULTS - 1] of TSeriesCand;
  SimPool: array[0..MMR_POOL_CAP - 1] of TSimCand;
  MaxRedArr: array[0..MMR_POOL_CAP - 1] of Single;
  SelectedOrder: array[0..META_SIM_MAX_RESULTS - 1] of LongInt;
  MaxRedundancy, PairSim, MmrVal, BestMmr: Single;
  SwapSeries: TSeriesCand;
  WorstPos, CreatorCapForCand: LongInt;
  WorstRel, CreatorWorstRel: Single;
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
        Idf := FastLnPositive((View.Count + 1.0) / (DocFreq[I] + 0.5)) + 1.0;
        if Idf < 0.1 then
          Idf := 0.1;
        Damp := ComputeGlobalDampingFactor(
          PE^.FieldIdx,
          View.LowerBytes,
          PE^.Off,
          LongInt(PE^.Len),
          PE^.Mask
        );
        W := Mult * Sqrt(Idf) * Damp;
        WeightsSq[I] := W * W;
        if (PE^.FieldIdx = META_GF_TAG) and (Mult > 1.0) and (Damp >= 0.25) then
          AnchorFlags[I] := AnchorFlags[I] or 2;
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
      Inc(StampGen);
      if StampGen = 0 then
      begin
        FillChar(StampBuf^, PtrUInt(View.PoolCount) * SizeOf(Word), 0);
        StampGen := 1;
      end;
      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) and (StampBuf[PoolId] <> StampGen) then
          begin
            StampBuf[PoolId] := StampGen;
            NormSq := NormSq + WeightsSq[PoolId];
          end;
        end;
      end;
      if NormSq > 0.0 then
        ItemNorms[I] := Sqrt(NormSq)
      else
        ItemNorms[I] := 0.0;
    end;

    AnchorStemCount := 0;
    AnchorPoolCount := 0;
    AnchorNonMegaTagCount := 0;
    AnchorHasParodyOrChar := False;
    ExtraAnchorNormSq := 0.0;

    if AnchorIdx >= 0 then
    begin
      Rec := @View.Recs[AnchorIdx];
      CountVal := Rec^.RefCount[META_GF_TITLE];
      StartIdx := Rec^.RefStart[META_GF_TITLE];
      for K := 0 to CountVal - 1 do
      begin
        if AnchorStemCount >= META_SIM_MAX_TITLE_VARIANTS then Break;
        PoolId := View.PoolRefs[StartIdx + K];
        if (PoolId >= 0) and (PoolId < View.PoolCount) then
        begin
          PE := @View.Pool[PoolId];
          ExtractNormalizedStem(View.OrigBytes, PE^.Off, PE^.Len, CandStem);
          if CandStem.Len >= 4 then
          begin
            DupStem := False;
            for A := 0 to AnchorStemCount - 1 do
              if (AnchorStems[A].Len = CandStem.Len) and
                 (CompareByte(AnchorStems[A].Buf[0], CandStem.Buf[0], CandStem.Len) = 0) then
              begin
                DupStem := True;
                Break;
              end;
            if not DupStem then
            begin
              AnchorStems[AnchorStemCount] := CandStem;
              Inc(AnchorStemCount);
            end;
          end;
        end;
      end;
      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) and ((AnchorFlags[PoolId] and 1) = 0) then
          begin
            AnchorFlags[PoolId] := AnchorFlags[PoolId] or 1;
            Inc(AnchorPoolCount);
            if (F = META_GF_ARTIST) or (F = META_GF_GROUP) then
              AnchorFlags[PoolId] := AnchorFlags[PoolId] or 4
            else if (F = META_GF_CHARACTER) or ((F = META_GF_PARODY) and (WeightsSq[PoolId] > 1.5)) then
              AnchorHasParodyOrChar := True
            else if (F = META_GF_TAG) and ((AnchorFlags[PoolId] and 2) <> 0) then
              Inc(AnchorNonMegaTagCount);
          end;
        end;
      end;
    end;

    if (FieldsConcatUtf8 <> nil) and (FieldOffsets <> nil) and (FieldsBytesLen > 0) then
    begin
      FStart := FieldOffsets[META_GF_TITLE];
      FEnd := FieldOffsets[META_GF_TITLE + 1];
      if (FStart >= 0) and (FEnd > FStart) and (FEnd <= FieldsBytesLen) and (AnchorStemCount < META_SIM_MAX_TITLE_VARIANTS) then
      begin
        Pos := FStart;
        while (Pos < FEnd) and (AnchorStemCount < META_SIM_MAX_TITLE_VARIANTS) do
        begin
          SegEnd := Pos;
          while (SegEnd < FEnd) and (FieldsConcatUtf8[SegEnd] <> Ord('|')) do
            Inc(SegEnd);
          if SegEnd > Pos then
          begin
            ExtractNormalizedStem(FieldsConcatUtf8, Pos, SegEnd - Pos, CandStem);
            if CandStem.Len >= 4 then
            begin
              DupStem := False;
              for A := 0 to AnchorStemCount - 1 do
                if (AnchorStems[A].Len = CandStem.Len) and
                   (CompareByte(AnchorStems[A].Buf[0], CandStem.Buf[0], CandStem.Len) = 0) then
                begin
                  DupStem := True;
                  Break;
                end;
              if not DupStem then
              begin
                AnchorStems[AnchorStemCount] := CandStem;
                Inc(AnchorStemCount);
              end;
            end;
          end;
          if SegEnd >= FEnd then Break;
          Pos := SegEnd + 1;
        end;
      end;

      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        FStart := FieldOffsets[F];
        FEnd := FieldOffsets[F + 1];
        if (FStart < 0) or (FEnd <= FStart) or (FEnd > FieldsBytesLen) then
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
            if PoolId >= 0 then
            begin
              if (AnchorFlags[PoolId] and 1) = 0 then
              begin
                AnchorFlags[PoolId] := AnchorFlags[PoolId] or 1;
                Inc(AnchorPoolCount);
                if (F = META_GF_ARTIST) or (F = META_GF_GROUP) then
                  AnchorFlags[PoolId] := AnchorFlags[PoolId] or 4
                else if (F = META_GF_CHARACTER) or ((F = META_GF_PARODY) and (WeightsSq[PoolId] > 1.5)) then
                  AnchorHasParodyOrChar := True
                else if (F = META_GF_TAG) and ((AnchorFlags[PoolId] and 2) <> 0) then
                  Inc(AnchorNonMegaTagCount);
              end;
            end
            else if (F = META_GF_TAG) or (F = META_GF_CHARACTER) or (F = META_GF_PARODY) then
            begin
              if (F = META_GF_PARODY) then
              begin
                if not IsOriginalParody(FieldsConcatUtf8, TStart, TEnd - TStart) then
                begin
                  AnchorHasParodyOrChar := True;
                  ExtraAnchorNormSq := ExtraAnchorNormSq + 1.5;
                end;
              end
              else if (F = META_GF_CHARACTER) then
              begin
                AnchorHasParodyOrChar := True;
                ExtraAnchorNormSq := ExtraAnchorNormSq + 1.5;
              end
              else if not IsBoilerplateOrFormatTag(FieldsConcatUtf8, TStart, TEnd - TStart) then
              begin
                ExtraAnchorNormSq := ExtraAnchorNormSq + 1.5;
                if not IsKnownMegaGenericTag(FieldsConcatUtf8, TStart, TEnd - TStart) then
                  Inc(AnchorNonMegaTagCount);
              end;
            end;
          end;
          if SegEnd >= FEnd then Break;
          Pos := SegEnd + 1;
        end;
      end;
    end;

    AnchorNormSq := ExtraAnchorNormSq;
    if AnchorPoolCount > 0 then
    begin
      for I := 0 to View.PoolCount - 1 do
      begin
        if (AnchorFlags[I] and 1) <> 0 then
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
      SameChar := False;
      NonMegaSharedTags := 0;
      CandCreatorPoolId := -1;
      if Rec^.RefCount[META_GF_ARTIST] > 0 then
      begin
        PoolId := View.PoolRefs[Rec^.RefStart[META_GF_ARTIST]];
        if (PoolId >= 0) and (PoolId < View.PoolCount) then
          CandCreatorPoolId := PoolId;
      end
      else if Rec^.RefCount[META_GF_GROUP] > 0 then
      begin
        PoolId := View.PoolRefs[Rec^.RefStart[META_GF_GROUP]];
        if (PoolId >= 0) and (PoolId < View.PoolCount) then
          CandCreatorPoolId := PoolId;
      end;

      Inc(StampGen);
      if StampGen = 0 then
      begin
        FillChar(StampBuf^, PtrUInt(View.PoolCount) * SizeOf(Word), 0);
        StampGen := 1;
      end;
      for F := 1 to META_GALLERY_FIELD_COUNT - 1 do
      begin
        StartIdx := Rec^.RefStart[F];
        CountVal := Rec^.RefCount[F];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) and ((AnchorFlags[PoolId] and 1) <> 0) and (StampBuf[PoolId] <> StampGen) then
          begin
            StampBuf[PoolId] := StampGen;
            if ((F = META_GF_ARTIST) or (F = META_GF_GROUP)) or ((AnchorFlags[PoolId] and 4) <> 0) then
              SameCreator := True
            else
            begin
              WSq := WeightsSq[PoolId];
              DotSum := DotSum + WSq;
              if (F = META_GF_PARODY) and (WSq > 1.5) then
                SameParody := True
              else if F = META_GF_CHARACTER then
                SameChar := True
              else if (F = META_GF_TAG) and ((AnchorFlags[PoolId] and 2) <> 0) then
                Inc(NonMegaSharedTags);
            end;
          end;
        end;
      end;

      IsSeries := False;
      IsSamePartEdition := False;
      if (MaxSeries > 0) and (AnchorStemCount > 0) and (Rec^.RefCount[META_GF_TITLE] > 0) then
      begin
        BestSeriesScore := 0;
        BestCandChap := -1;
        BestCandPartKind := PART_KIND_NONE;
        CountVal := Rec^.RefCount[META_GF_TITLE];
        if CountVal > META_SIM_MAX_TITLE_VARIANTS then CountVal := META_SIM_MAX_TITLE_VARIANTS;
        StartIdx := Rec^.RefStart[META_GF_TITLE];
        for K := 0 to CountVal - 1 do
        begin
          PoolId := View.PoolRefs[StartIdx + K];
          if (PoolId >= 0) and (PoolId < View.PoolCount) then
          begin
            PE := @View.Pool[PoolId];
            ExtractNormalizedStem(View.OrigBytes, PE^.Off, PE^.Len, CandStem);
            if CandStem.Len >= 5 then
            begin
              for A := 0 to AnchorStemCount - 1 do
              begin
                SeriesScore := ScoreSeriesMatch(AnchorStems[A], CandStem, SameCreator, SameParody);
                if SeriesScore < 0 then
                  IsSamePartEdition := True
                else if SeriesScore > BestSeriesScore then
                begin
                  BestSeriesScore := SeriesScore;
                  BestCandChap := CandStem.ChapterNum;
                  BestCandPartKind := CandStem.PartKind;
                end;
              end;
            end;
          end;
        end;
        if IsSamePartEdition then
          Continue;
        if BestSeriesScore > 0 then
        begin
          IsSeries := True;
          if SeriesCount < META_SIM_MAX_RESULTS then
          begin
            SeriesPool[SeriesCount].ItemIdx := I;
            SeriesPool[SeriesCount].GalleryId := View.Ids[I];
            SeriesPool[SeriesCount].Score := BestSeriesScore;
            SeriesPool[SeriesCount].ChapterNum := BestCandChap;
            SeriesPool[SeriesCount].PartKind := BestCandPartKind;
            Inc(SeriesCount);
          end
          else
          begin
            WorstPos := 0;
            for K := 1 to SeriesCount - 1 do
              if SeriesPool[K].Score < SeriesPool[WorstPos].Score then
                WorstPos := K;
            if BestSeriesScore > SeriesPool[WorstPos].Score then
            begin
              SeriesPool[WorstPos].ItemIdx := I;
              SeriesPool[WorstPos].GalleryId := View.Ids[I];
              SeriesPool[WorstPos].Score := BestSeriesScore;
              SeriesPool[WorstPos].ChapterNum := BestCandChap;
              SeriesPool[WorstPos].PartKind := BestCandPartKind;
            end;
          end;
        end;
      end;

      if IsSeries then
        Continue;

      if ((AnchorNorm > 1.0e-6) and (ItemNorms[I] > 1.0e-6) and (DotSum > 0.0)) or
         (SameCreator and (not AnchorHasParodyOrChar) and (AnchorNonMegaTagCount = 0)) then
      begin
        if (AnchorNorm > 1.0e-6) and (ItemNorms[I] > 1.0e-6) and (DotSum > 0.0) then
        begin
          Cosine := DotSum / (AnchorNorm * ItemNorms[I]);
          if Cosine > 1.0 then Cosine := 1.0;
        end
        else
          Cosine := 0.0;

        if SameCreator then
        begin
          if ((not AnchorHasParodyOrChar) and (AnchorNonMegaTagCount = 0)) or SameParody or SameChar then
            PassesSameCreator := True
          else if AnchorNonMegaTagCount >= 3 then
            PassesSameCreator := (NonMegaSharedTags >= 2) or ((NonMegaSharedTags >= 1) and (Cosine >= 0.16))
          else
            PassesSameCreator := (NonMegaSharedTags >= 1) and (Cosine >= 0.10);
        end
        else
          PassesSameCreator := False;
        PassesCrossCreator :=
          ((SameParody or SameChar) and (Cosine >= 0.16)) or
          ((AnchorNonMegaTagCount >= 4) and (((NonMegaSharedTags >= 2) and (Cosine >= 0.22)) or ((NonMegaSharedTags >= 1) and (Cosine >= 0.28)))) or
          ((AnchorNonMegaTagCount >= 1) and (AnchorNonMegaTagCount <= 3) and (NonMegaSharedTags >= 1) and (Cosine >= 0.20)) or
          ((not AnchorHasParodyOrChar) and (AnchorNonMegaTagCount = 0) and (Cosine >= 0.38));
        PassesGate := PassesSameCreator or PassesCrossCreator;

        if PassesGate then
        begin
          RelScore := Cosine;
          if SameChar then
            RelScore := RelScore + 0.08;
          if SameParody then
            RelScore := RelScore + 0.06;
          if SameCreator then
          begin
            if (Cosine > 0.02) or SameParody or SameChar then
              RelScore := RelScore + 0.10
            else if (not AnchorHasParodyOrChar) and (AnchorNonMegaTagCount = 0) then
              RelScore := RelScore + 0.085
            else
              RelScore := RelScore + 0.04;
          end;
          if RelScore >= MIN_REL_SCORE then
          begin
            { Per-creator pre-MMR cap ensures prolific downloaded artists never evict cross-artist matches }
            CreatorPoolCount := 0;
            CreatorWorstPos := -1;
            CreatorWorstRel := 1.0e9;
            if SameCreator then
              CreatorCapForCand := PRE_MMR_MAX_ANCHOR_CREATOR
            else if CandCreatorPoolId >= 0 then
              CreatorCapForCand := PRE_MMR_MAX_OTHER_CREATOR
            else
              CreatorCapForCand := MMR_POOL_CAP;

            if CreatorCapForCand < MMR_POOL_CAP then
            begin
              for K := 0 to PoolTopCount - 1 do
              begin
                if (SameCreator and SimPool[K].IsAnchorCreator) or
                   ((not SameCreator) and (not SimPool[K].IsAnchorCreator) and (SimPool[K].CreatorPoolId = CandCreatorPoolId)) then
                begin
                  Inc(CreatorPoolCount);
                  if SimPool[K].Relevance < CreatorWorstRel then
                  begin
                    CreatorWorstRel := SimPool[K].Relevance;
                    CreatorWorstPos := K;
                  end;
                end;
              end;
            end;

            if (CreatorCapForCand < MMR_POOL_CAP) and (CreatorPoolCount >= CreatorCapForCand) then
            begin
              if (CreatorWorstPos >= 0) and (RelScore > CreatorWorstRel) then
              begin
                SimPool[CreatorWorstPos].ItemIdx := I;
                SimPool[CreatorWorstPos].GalleryId := View.Ids[I];
                SimPool[CreatorWorstPos].CreatorPoolId := CandCreatorPoolId;
                SimPool[CreatorWorstPos].IsAnchorCreator := SameCreator;
                SimPool[CreatorWorstPos].Relevance := RelScore;
                SimPool[CreatorWorstPos].Selected := False;
              end;
            end
            else if PoolTopCount < MMR_POOL_CAP then
            begin
              SimPool[PoolTopCount].ItemIdx := I;
              SimPool[PoolTopCount].GalleryId := View.Ids[I];
              SimPool[PoolTopCount].CreatorPoolId := CandCreatorPoolId;
              SimPool[PoolTopCount].IsAnchorCreator := SameCreator;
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
                SimPool[WorstPos].CreatorPoolId := CandCreatorPoolId;
                SimPool[WorstPos].IsAnchorCreator := SameCreator;
                SimPool[WorstPos].Relevance := RelScore;
                SimPool[WorstPos].Selected := False;
              end;
            end;
          end;
        end;
      end;
    end;

    { Resolve context-aware PART_SECOND_OR_THIRD across matched series cluster }
    ClusterHasThreePart := False;
    for A := 0 to AnchorStemCount - 1 do
    begin
      if (AnchorStems[A].PartKind = PART_KIND_MIDDLE_KANJI) or
         ((AnchorStems[A].PartKind = PART_KIND_EXPLICIT) and
          (AnchorStems[A].ChapterNum >= 3) and (AnchorStems[A].ChapterNum <= 90)) then
        ClusterHasThreePart := True;
    end;
    for I := 0 to SeriesCount - 1 do
    begin
      if (SeriesPool[I].PartKind = PART_KIND_MIDDLE_KANJI) or
         ((SeriesPool[I].PartKind = PART_KIND_EXPLICIT) and
          (SeriesPool[I].ChapterNum >= 3) and (SeriesPool[I].ChapterNum <= 90)) then
        ClusterHasThreePart := True;
    end;

    ResolvedAnchorChap := -1;
    for A := 0 to AnchorStemCount - 1 do
    begin
      if (AnchorStems[A].PartKind = PART_KIND_EXPLICIT) or (AnchorStems[A].PartKind = PART_KIND_MIDDLE_KANJI) then
      begin
        if AnchorStems[A].ChapterNum > 0 then
        begin
          ResolvedAnchorChap := AnchorStems[A].ChapterNum;
          Break;
        end;
      end
      else if (AnchorStems[A].PartKind = PART_KIND_SECOND_OR_THIRD) and (ResolvedAnchorChap < 0) then
      begin
        if ClusterHasThreePart then ResolvedAnchorChap := 3 else ResolvedAnchorChap := 2;
      end;
    end;

    WriteIdx := 0;
    for I := 0 to SeriesCount - 1 do
    begin
      if SeriesPool[I].PartKind = PART_KIND_SECOND_OR_THIRD then
      begin
        if ClusterHasThreePart then
          SeriesPool[I].ChapterNum := 3
        else
          SeriesPool[I].ChapterNum := 2;
      end;
      if (ResolvedAnchorChap > 0) and (SeriesPool[I].ChapterNum = ResolvedAnchorChap) then
        Continue;
      if WriteIdx <> I then
        SeriesPool[WriteIdx] := SeriesPool[I];
      Inc(WriteIdx);
    end;
    SeriesCount := WriteIdx;

    { Sort Series candidates naturally by part number ascending, then Score descending }
    for I := 0 to SeriesCount - 2 do
      for K := I + 1 to SeriesCount - 1 do
      begin
        if ((SeriesPool[K].ChapterNum >= 0) and (SeriesPool[I].ChapterNum < 0)) or
           ((SeriesPool[K].ChapterNum >= 0) and (SeriesPool[I].ChapterNum >= 0) and
            (SeriesPool[K].ChapterNum < SeriesPool[I].ChapterNum)) or
           ((SeriesPool[K].ChapterNum = SeriesPool[I].ChapterNum) and
            (SeriesPool[K].Score > SeriesPool[I].Score)) then
        begin
          SwapSeries := SeriesPool[I];
          SeriesPool[I] := SeriesPool[K];
          SeriesPool[K] := SwapSeries;
        end;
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

    { Greedy Maximal Marginal Relevance (MMR, lambda = 0.68) with hard per-20 creator exposure caps }
    if (OutSimilarIds <> nil) and (MaxSimilar > 0) and (PoolTopCount > 0) then
    begin
      for I := 0 to PoolTopCount - 1 do
        MaxRedArr[I] := 0.0;
      for PickStep := 0 to MaxSimilar - 1 do
      begin
        SlateStart := (OutSimilarCount div SLATE_WINDOW_SIZE) * SLATE_WINDOW_SIZE;
        BestIdx := -1;
        BestMmr := -1.0e9;
        for I := 0 to PoolTopCount - 1 do
        begin
          if SimPool[I].Selected then
            Continue;

          CreatorInSlate := 0;
          CreatorTotal := 0;
          for K := 0 to OutSimilarCount - 1 do
          begin
            SelIdx := SelectedOrder[K];
            if (SimPool[I].IsAnchorCreator and SimPool[SelIdx].IsAnchorCreator) or
               ((not SimPool[I].IsAnchorCreator) and (not SimPool[SelIdx].IsAnchorCreator) and
                (SimPool[I].CreatorPoolId >= 0) and (SimPool[SelIdx].CreatorPoolId = SimPool[I].CreatorPoolId)) then
            begin
              Inc(CreatorTotal);
              if K >= SlateStart then
                Inc(CreatorInSlate);
            end;
          end;

          if SimPool[I].IsAnchorCreator and (CreatorInSlate >= MAX_ANCHOR_CREATOR_PER_SLATE) then
            Continue;
          if (not SimPool[I].IsAnchorCreator) and (SimPool[I].CreatorPoolId >= 0) and
             (CreatorInSlate >= MAX_OTHER_CREATOR_PER_SLATE) then
            Continue;

          MaxRedundancy := MaxRedArr[I];
          if (OutSimilarCount > 0) and (CreatorTotal > 0) then
          begin
            MaxRedundancy := MaxRedundancy + CREATOR_SPACING_PENALTY * Single(CreatorTotal);
            if MaxRedundancy > 1.40 then
              MaxRedundancy := 1.40;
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
        SelectedOrder[OutSimilarCount] := BestIdx;
        OutSimilarIds[OutSimilarCount] := SimPool[BestIdx].GalleryId;
        Inc(OutSimilarCount);
        if OutSimilarCount < MaxSimilar then
        begin
          for I := 0 to PoolTopCount - 1 do
          begin
            if SimPool[I].Selected then
              Continue;
            PairSim := ComputePairCosine(
              View,
              SimPool[I].ItemIdx,
              SimPool[BestIdx].ItemIdx,
              WeightsSq,
              ItemNorms[SimPool[I].ItemIdx],
              ItemNorms[SimPool[BestIdx].ItemIdx],
              StampBuf,
              StampGen
            );
            if PairSim > MaxRedArr[I] then
              MaxRedArr[I] := PairSim;
          end;
        end;
      end;
    end;

  Result := True;
  SimFree(StampBuf);
  SimFree(AnchorFlags);
  SimFree(ItemNorms);
  SimFree(WeightsSq);
  SimFree(DocFreq);
end;

end.
