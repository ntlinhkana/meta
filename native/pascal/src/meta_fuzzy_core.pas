unit meta_fuzzy_core;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_CORE_MAX_QUERY_LEN = 128;
  META_CORE_MAX_TOKENS = 8;
  META_CORE_MAX_CAND_TOKENS = 64;
  META_CORE_FZY_MAX_LEN = 512;
  META_CORE_SEAWEED_MAX_CAND = 512;
  META_CORE_FZY_SCORE_MIN = -1.0e30;
  META_CORE_FZY_SCORE_MAX = 1.0e30;

  META_FZY_GAP_LEADING = -0.005;
  META_FZY_GAP_TRAILING = -0.005;
  META_FZY_GAP_INNER = -0.01;
  META_FZY_MATCH_CONSECUTIVE = 1.0;
  META_FZY_MATCH_SLASH = 0.9;
  META_FZY_MATCH_WORD = 0.8;
  META_FZY_MATCH_CAPITAL = 0.7;
  META_FZY_MATCH_DOT = 0.6;

  META_PROFILE_SHORT_TAG = 0;
  META_PROFILE_LONG_GALLERY = 1;
  META_PROFILE_GALLERY_ENTITY = 2;

  META_TIER_EXACT = 950000;
  META_TIER_PREFIX_MAX = 920000;
  META_TIER_WORD_BOUNDARY_MAX = 850000;
  META_TIER_ACRONYM_MAX = 775000;
  META_TIER_TOKEN_SET_MAX = 715000;
  META_TIER_OSA_TYPO_MAX = 655000;
  META_TIER_FZY_MAX = 555000;
  META_TIER_PARTIAL_MAX = 545000;
  META_MAX_TIE_BOOST = 25000;

type
  TMetaOsaPattern = record
    Len: LongInt;
    InitVP: QWord;
    EndMask: QWord;
    Block: array[0..255] of QWord;
  end;
  PMetaOsaPattern = ^TMetaOsaPattern;

  TMetaTokenSpan = record
    Off: SmallInt;
    Len: SmallInt;
    Mask: QWord;
    FirstChar: Byte;
    OsaReady: Boolean;
    OsaPat: TMetaOsaPattern;
  end;

  TMetaPreparedQuery = record
    RawLen: LongInt;
    Len: LongInt;
    Buf: array[0..META_CORE_MAX_QUERY_LEN - 1] of Byte;
    Mask: QWord;
    DistinctChars: LongInt;
    FirstChar: Byte;
    SecondChar: Byte;
    TokenCount: LongInt;
    Tokens: array[0..META_CORE_MAX_TOKENS - 1] of TMetaTokenSpan;
    FullOsaReady: Boolean;
    FullOsaPat: TMetaOsaPattern;
    IsAsciiAlphaNumOnly: Boolean;
    NumericId: LongInt;
  end;
  PMetaPreparedQuery = ^TMetaPreparedQuery;

  TMetaTopHeapEntry = record
    Score: LongInt;
    TieA: LongInt;
    TieB: LongInt;
    Id: LongInt;
  end;
  PMetaTopHeapEntry = ^TMetaTopHeapEntry;

procedure MetaFuzzyCoreEnsureLuts;
function MetaFuzzyLowerByte(B: Byte): Byte; inline;
function MetaFuzzyNormalizeSepByte(B: Byte): Byte; inline;
function MetaFuzzyBytesEqualSepNorm(A, B: PByte; Len: LongInt): Boolean; inline;
function MetaFuzzyFoldUtf8Lower(Src: PByte; SrcLen: LongInt; Dst: PByte; DstCap: LongInt): LongInt;
function MetaFuzzyIsWordSep(B: Byte): Boolean; inline;
function MetaFuzzyPopCnt64(V: QWord): LongInt; inline;
function MetaFuzzyComputeMask(Buf: PByte; Len: LongInt): QWord; inline;
function MetaFuzzyLogPopBoost(CountVal: LongInt): LongInt; inline;

function MetaFuzzyPrepareQuery(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  out PQ: TMetaPreparedQuery
): Boolean;

function MetaFuzzyPrefilterPass(
  constref PQ: TMetaPreparedQuery;
  CandMask: QWord;
  CandLen: LongInt;
  Profile: LongInt
): Boolean; inline;

function MetaFzyHasMatch(
  LowerNeedle: PByte;
  NLen: LongInt;
  LowerHaystack: PByte;
  HLen: LongInt
): Boolean;

function MetaFzyScore(
  LowerNeedle: PByte;
  NLen: LongInt;
  LowerHaystack: PByte;
  HLen: LongInt;
  RawHaystack: PByte
): Double;

procedure MetaOsaBuildPattern(
  Pattern: PByte;
  PatLen: LongInt;
  out OsaPat: TMetaOsaPattern
);

function MetaOsaDistancePrepared(
  constref OsaPat: TMetaOsaPattern;
  Candidate: PByte;
  CandLen: LongInt
): LongInt;

function MetaOsaPrefixMinDistancePrepared(
  constref OsaPat: TMetaOsaPattern;
  Candidate: PByte;
  CandLen: LongInt;
  MaxEdit: LongInt
): LongInt;

function MetaOsaDistance(
  S1: PByte;
  Len1: LongInt;
  S2: PByte;
  Len2: LongInt;
  MaxDist: LongInt
): LongInt;

function MetaPartialRatioPercent(
  Shorter: PByte;
  ShorterLen: LongInt;
  Longer: PByte;
  LongerLen: LongInt
): Double;

function MetaHybridScoreCandidate(
  constref PQ: TMetaPreparedQuery;
  CandLower: PByte;
  CandLen: LongInt;
  CandRaw: PByte;
  Profile: LongInt;
  MinScoreExclusive: LongInt
): LongInt;

function MetaHeapEntryIsBetter(const A, B: TMetaTopHeapEntry): Boolean; inline;
procedure MetaHeapPushTopK(
  Heap: PMetaTopHeapEntry;
  var HeapSize: LongInt;
  MaxK: LongInt;
  const Candidate: TMetaTopHeapEntry
);
procedure MetaHeapSortDesc(Heap: PMetaTopHeapEntry; HeapSize: LongInt);

implementation

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; Val: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
function c_memcmp(A: Pointer; B: Pointer; N: PtrUInt): LongInt; cdecl; external 'c' name 'memcmp';
{$endif}

procedure RawZeroBytes(Dst: Pointer; Bytes: PtrUInt); inline;
{$if not (defined(ANDROID) or defined(UNIX) or defined(DARWIN))}
var
  I: PtrUInt;
  P: PByte;
{$endif}
begin
  if (Dst = nil) or (Bytes = 0) then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, 0, Bytes);
{$else}
  P := PByte(Dst);
  for I := 0 to Bytes - 1 do
    P[I] := 0;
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

function MetaRoundPos(V: Double): LongInt; inline;
begin
  if V <= 0.0 then
    Exit(0);
  Result := LongInt(Trunc(V + 0.5));
end;

{$ifdef DARWIN}
function c_core_atomic_cas_i32(Target: PLongInt; NewVal, Comparand: LongInt): LongInt; cdecl; external 'c' name 'meta_darwin_atomic_cas_i32';
function c_core_atomic_load_acq_i32(Target: PLongInt): LongInt; cdecl; external 'c' name 'meta_darwin_atomic_load_acq_i32';
procedure c_core_atomic_store_rel_i32(Target: PLongInt; Val: LongInt); cdecl; external 'c' name 'meta_darwin_atomic_store_rel_i32';
{$endif}

var
  FCoreLutsReady: Boolean = False;
{$ifdef DARWIN}
  FCoreLutsInitState: LongInt = 0;
{$endif}
  FAsciiLower: array[0..255] of Byte;
  FWordSep: array[0..255] of Byte;
  FCharMask: array[0..255] of QWord;
  FFzyBonusIndex: array[0..255] of Byte;
  FFzyBonusStates: array[0..2, 0..255] of Single;

procedure MetaFuzzyCoreEnsureLuts;
var
  I: LongInt;
  B: Byte;
begin
{$ifdef DARWIN}
  if c_core_atomic_load_acq_i32(@FCoreLutsInitState) = 2 then
    Exit;
  while c_core_atomic_cas_i32(@FCoreLutsInitState, 1, 0) <> 0 do
  begin
    if c_core_atomic_load_acq_i32(@FCoreLutsInitState) = 2 then
      Exit;
  end;
{$else}
  if FCoreLutsReady then
    Exit;
{$endif}

  for I := 0 to 255 do
  begin
    B := Byte(I);
    if (B >= Ord('A')) and (B <= Ord('Z')) then
      FAsciiLower[I] := B + 32
    else
      FAsciiLower[I] := B;

    if (B = Ord(' ')) or (B = Ord('-')) or (B = Ord('_')) or
       (B = Ord('/')) or (B = Ord('.')) or (B = Ord('(')) or
       (B = Ord(')')) or (B = Ord('[')) or (B = Ord(']')) or
       (B = Ord(':')) or (B = Ord(',')) or (B = Ord('|')) or
       (B = 9) or (B = 10) or (B = 13) then
      FWordSep[I] := 1
    else
      FWordSep[I] := 0;

    if (B >= Ord('a')) and (B <= Ord('z')) then
      FCharMask[I] := QWord(1) shl (B - Ord('a'))
    else if (B >= Ord('A')) and (B <= Ord('Z')) then
      FCharMask[I] := QWord(1) shl (B - Ord('A'))
    else if (B >= Ord('0')) and (B <= Ord('9')) then
      FCharMask[I] := QWord(1) shl (26 + (B - Ord('0')))
    else if (B > 32) and (FWordSep[I] = 0) then
      FCharMask[I] := QWord(1) shl (36 + ((LongInt(B) * 17) mod 28))
    else
      FCharMask[I] := 0;

    if (B >= Ord('A')) and (B <= Ord('Z')) then
      FFzyBonusIndex[I] := 2
    else if ((B >= Ord('a')) and (B <= Ord('z'))) or ((B >= Ord('0')) and (B <= Ord('9'))) or (B >= 128) then
      FFzyBonusIndex[I] := 1
    else
      FFzyBonusIndex[I] := 0;

    FFzyBonusStates[0, I] := 0.0;
    FFzyBonusStates[1, I] := 0.0;
    FFzyBonusStates[2, I] := 0.0;
  end;

  FFzyBonusStates[1, Ord('/')] := META_FZY_MATCH_SLASH;
  FFzyBonusStates[1, Ord('-')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord('_')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord(' ')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord('[')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord('(')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord(':')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[1, Ord('|')] := META_FZY_MATCH_SLASH;
  FFzyBonusStates[1, Ord('.')] := META_FZY_MATCH_DOT;

  FFzyBonusStates[2, Ord('/')] := META_FZY_MATCH_SLASH;
  FFzyBonusStates[2, Ord('-')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord('_')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord(' ')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord('[')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord('(')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord(':')] := META_FZY_MATCH_WORD;
  FFzyBonusStates[2, Ord('|')] := META_FZY_MATCH_SLASH;
  FFzyBonusStates[2, Ord('.')] := META_FZY_MATCH_DOT;
  for I := Ord('a') to Ord('z') do
    FFzyBonusStates[2, I] := META_FZY_MATCH_CAPITAL;

  FCoreLutsReady := True;
{$ifdef DARWIN}
  c_core_atomic_store_rel_i32(@FCoreLutsInitState, 2);
{$endif}
end;

function MetaFuzzyLowerByte(B: Byte): Byte; inline;
begin
  Result := FAsciiLower[B];
end;

function MetaFuzzyNormalizeSepByte(B: Byte): Byte; inline;
begin
  if (B = Ord('-')) or (B = Ord('_')) then
    Result := Ord(' ')
  else
    Result := B;
end;

function MetaFuzzyBytesEqualSepNorm(A, B: PByte; Len: LongInt): Boolean; inline;
var
  I: LongInt;
  BA, BB: Byte;
begin
  for I := 0 to Len - 1 do
  begin
    BA := A[I];
    BB := B[I];
    if BA <> BB then
    begin
      if MetaFuzzyNormalizeSepByte(BA) <> MetaFuzzyNormalizeSepByte(BB) then
        Exit(False);
    end;
  end;
  Result := True;
end;

function FoldNextUtf8Byte(Src: PByte; SrcLen: LongInt; var Idx: LongInt): Byte; inline;
var
  B0, B1, B2, Folded: Byte;
begin
  B0 := Src[Idx];
  if B0 < $80 then
  begin
    Inc(Idx);
    Exit(FAsciiLower[B0]);
  end;
  if (B0 = $C3) and (Idx + 1 < SrcLen) then
  begin
    Folded := 0;
    case Src[Idx + 1] of
      $80..$85, $A0..$A5: Folded := Ord('a');
      $87, $A7: Folded := Ord('c');
      $88..$8B, $A8..$AB: Folded := Ord('e');
      $8C..$8F, $AC..$AF: Folded := Ord('i');
      $91, $B1: Folded := Ord('n');
      $92..$96, $98, $B2..$B6, $B8: Folded := Ord('o');
      $99..$9C, $B9..$BC: Folded := Ord('u');
      $9D, $BD, $BF: Folded := Ord('y');
    end;
    if Folded <> 0 then
    begin
      Inc(Idx, 2);
      Exit(Folded);
    end;
  end
  else if (B0 = $EF) and (Idx + 2 < SrcLen) then
  begin
    B1 := Src[Idx + 1];
    B2 := Src[Idx + 2];
    if (B1 = $BC) and (B2 >= $81) and (B2 <= $BF) then
    begin
      Inc(Idx, 3);
      Exit(FAsciiLower[B2 - $60]);
    end;
    if (B1 = $BD) and (B2 >= $80) and (B2 <= $9E) then
    begin
      Inc(Idx, 3);
      Exit(FAsciiLower[B2 - $20]);
    end;
  end
  else if (B0 = $E3) and (Idx + 2 < SrcLen) and (Src[Idx + 1] = $80) and (Src[Idx + 2] = $80) then
  begin
    Inc(Idx, 3);
    Exit(32);
  end
  else if (B0 = $E2) and (Idx + 2 < SrcLen) and (Src[Idx + 1] = $80) then
  begin
    B2 := Src[Idx + 2];
    if (B2 = $98) or (B2 = $99) then
    begin
      Inc(Idx, 3);
      Exit(39);
    end;
    if (B2 = $93) or (B2 = $94) then
    begin
      Inc(Idx, 3);
      Exit(45);
    end;
  end;
  Inc(Idx);
  Result := B0;
end;

function MetaFuzzyFoldUtf8Lower(Src: PByte; SrcLen: LongInt; Dst: PByte; DstCap: LongInt): LongInt;
var
  I, OutLen: LongInt;
begin
  if (Src = nil) or (Dst = nil) or (SrcLen <= 0) or (DstCap <= 0) then
    Exit(0);
  I := 0;
  OutLen := 0;
  while (I < SrcLen) and (OutLen < DstCap) do
  begin
    Dst[OutLen] := FoldNextUtf8Byte(Src, SrcLen, I);
    Inc(OutLen);
  end;
  Result := OutLen;
end;

function MetaFuzzyIsWordSep(B: Byte): Boolean; inline;
begin
  Result := FWordSep[B] <> 0;
end;

function MetaFuzzyPopCnt64(V: QWord): LongInt; inline;
begin
  V := V - ((V shr 1) and QWord($5555555555555555));
  V := (V and QWord($3333333333333333)) + ((V shr 2) and QWord($3333333333333333));
  V := (V + (V shr 4)) and QWord($0F0F0F0F0F0F0F0F);
  Result := LongInt((V * QWord($0101010101010101)) shr 56);
end;

function MetaFuzzyComputeMask(Buf: PByte; Len: LongInt): QWord; inline;
var
  I: LongInt;
  M: QWord;
begin
  M := 0;
  for I := 0 to Len - 1 do
    M := M or FCharMask[Buf[I]];
  Result := M;
end;

function MetaFuzzyLogPopBoost(CountVal: LongInt): LongInt; inline;
var
  V, Bits: LongInt;
begin
  if CountVal <= 0 then
    Exit(0);
  V := CountVal;
  Bits := 0;
  while V > 1 do
  begin
    V := V shr 1;
    Inc(Bits);
  end;
  Result := Bits * 1100;
  if Result > META_MAX_TIE_BOOST then
    Result := META_MAX_TIE_BOOST;
end;

procedure MetaOsaBuildPattern(
  Pattern: PByte;
  PatLen: LongInt;
  out OsaPat: TMetaOsaPattern
);
var
  I: LongInt;
  SepBits: QWord;
begin
  RawZeroBytes(@OsaPat, SizeOf(OsaPat));
  if PatLen <= 0 then
    Exit;
  if PatLen > 64 then
    PatLen := 64;
  OsaPat.Len := PatLen;
  if PatLen = 64 then
    OsaPat.InitVP := not QWord(0)
  else
    OsaPat.InitVP := (QWord(1) shl PatLen) - QWord(1);
  OsaPat.EndMask := QWord(1) shl (PatLen - 1);
  for I := 0 to PatLen - 1 do
    OsaPat.Block[Pattern[I]] := OsaPat.Block[Pattern[I]] or (QWord(1) shl I);
  SepBits := OsaPat.Block[32] or OsaPat.Block[45] or OsaPat.Block[95];
  OsaPat.Block[32] := SepBits;
  OsaPat.Block[45] := SepBits;
  OsaPat.Block[95] := SepBits;
end;

function MetaOsaDistancePrepared(
  constref OsaPat: TMetaOsaPattern;
  Candidate: PByte;
  CandLen: LongInt
): LongInt;
var
  VP, VN, D0, PMj, PMjOld, TR, HP, HN, EndMask: QWord;
  J, CurrDist: LongInt;
begin
  if OsaPat.Len <= 0 then
    Exit(CandLen);
  if CandLen <= 0 then
    Exit(OsaPat.Len);

  VP := OsaPat.InitVP;
  VN := 0;
  D0 := 0;
  PMjOld := 0;
  CurrDist := OsaPat.Len;
  EndMask := OsaPat.EndMask;

  for J := 0 to CandLen - 1 do
  begin
    PMj := OsaPat.Block[Candidate[J]];
    TR := (((not D0) and PMj) shl 1) and PMjOld;
    D0 := (((PMj and VP) + VP) xor VP) or PMj or VN or TR;

    HP := VN or (not (D0 or VP));
    HN := D0 and VP;

    if (HP and EndMask) <> 0 then
      Inc(CurrDist)
    else if (HN and EndMask) <> 0 then
      Dec(CurrDist);

    HP := (HP shl 1) or QWord(1);
    HN := HN shl 1;
    VP := HN or (not (D0 or HP));
    VN := HP and D0;
    PMjOld := PMj;
  end;

  Result := CurrDist;
end;

function MetaOsaPrefixMinDistancePrepared(
  constref OsaPat: TMetaOsaPattern;
  Candidate: PByte;
  CandLen: LongInt;
  MaxEdit: LongInt
): LongInt;
var
  VP, VN, D0, PMj, PMjOld, TR, HP, HN, EndMask: QWord;
  J, CurrDist, BestDist, LimitLen, MinJ: LongInt;
begin
  if OsaPat.Len <= 0 then
    Exit(0);
  if CandLen <= 0 then
    Exit(OsaPat.Len);
  if MaxEdit < 0 then
    MaxEdit := 0;

  LimitLen := OsaPat.Len + MaxEdit;
  if CandLen < LimitLen then
    LimitLen := CandLen;
  MinJ := OsaPat.Len - 1 - MaxEdit;
  if MinJ < 0 then
    MinJ := 0;

  VP := OsaPat.InitVP;
  VN := 0;
  D0 := 0;
  PMjOld := 0;
  CurrDist := OsaPat.Len;
  BestDist := OsaPat.Len;
  EndMask := OsaPat.EndMask;

  for J := 0 to LimitLen - 1 do
  begin
    PMj := OsaPat.Block[Candidate[J]];
    TR := (((not D0) and PMj) shl 1) and PMjOld;
    D0 := (((PMj and VP) + VP) xor VP) or PMj or VN or TR;

    HP := VN or (not (D0 or VP));
    HN := D0 and VP;

    if (HP and EndMask) <> 0 then
      Inc(CurrDist)
    else if (HN and EndMask) <> 0 then
      Dec(CurrDist);

    if (J >= MinJ) and (CurrDist < BestDist) then
      BestDist := CurrDist;

    HP := (HP shl 1) or QWord(1);
    HN := HN shl 1;
    VP := HN or (not (D0 or HP));
    VN := HP and D0;
    PMjOld := PMj;
  end;

  Result := BestDist;
end;

function MetaOsaDistanceBanded(
  S1: PByte;
  Len1: LongInt;
  S2: PByte;
  Len2: LongInt;
  MaxDist: LongInt
): LongInt;
var
  Prev2, Prev1, Curr: array[0..META_CORE_FZY_MAX_LEN] of SmallInt;
  I, J, Lo, Hi, Cost, SubVal, DelVal, InsVal, BestVal, RowMin: LongInt;
begin
  if Len1 > META_CORE_FZY_MAX_LEN then
    Len1 := META_CORE_FZY_MAX_LEN;
  if Len2 > META_CORE_FZY_MAX_LEN then
    Len2 := META_CORE_FZY_MAX_LEN;
  if MaxDist < 0 then
    MaxDist := Len1 + Len2;
  if Abs(Len1 - Len2) > MaxDist then
    Exit(MaxDist + 1);

  for J := 0 to Len2 do
  begin
    Prev1[J] := SmallInt(J);
    Prev2[J] := SmallInt(MaxDist + 2);
  end;

  for I := 1 to Len1 do
  begin
    Lo := I - MaxDist;
    if Lo < 1 then Lo := 1;
    Hi := I + MaxDist;
    if Hi > Len2 then Hi := Len2;

    Curr[0] := SmallInt(I);
    if Lo > 1 then
      Curr[Lo - 1] := SmallInt(MaxDist + 2);
    if Hi < Len2 then
      Curr[Hi + 1] := SmallInt(MaxDist + 2);

    RowMin := MaxDist + 2;
    for J := Lo to Hi do
    begin
      if MetaFuzzyNormalizeSepByte(S1[I - 1]) = MetaFuzzyNormalizeSepByte(S2[J - 1]) then
        Cost := 0
      else
        Cost := 1;
      SubVal := Prev1[J - 1] + Cost;
      DelVal := Prev1[J] + 1;
      InsVal := Curr[J - 1] + 1;
      BestVal := SubVal;
      if DelVal < BestVal then BestVal := DelVal;
      if InsVal < BestVal then BestVal := InsVal;

      if (I > 1) and (J > 1) and
         (MetaFuzzyNormalizeSepByte(S1[I - 1]) = MetaFuzzyNormalizeSepByte(S2[J - 2])) and
         (MetaFuzzyNormalizeSepByte(S1[I - 2]) = MetaFuzzyNormalizeSepByte(S2[J - 1])) then
      begin
        if Prev2[J - 2] + 1 < BestVal then
          BestVal := Prev2[J - 2] + 1;
      end;

      Curr[J] := SmallInt(BestVal);
      if BestVal < RowMin then
        RowMin := BestVal;
    end;

    if RowMin > MaxDist then
      Exit(MaxDist + 1);

    RawCopyBytes(@Prev2[0], @Prev1[0], PtrUInt(Len2 + 1) * SizeOf(SmallInt));
    RawCopyBytes(@Prev1[0], @Curr[0], PtrUInt(Len2 + 1) * SizeOf(SmallInt));
  end;

  Result := Prev1[Len2];
end;

function MetaOsaDistance(
  S1: PByte;
  Len1: LongInt;
  S2: PByte;
  Len2: LongInt;
  MaxDist: LongInt
): LongInt;
var
  Pat: TMetaOsaPattern;
  Dist: LongInt;
begin
  if Len1 <= 0 then
    Exit(Len2);
  if Len2 <= 0 then
    Exit(Len1);
  if (MaxDist >= 0) and (Abs(Len1 - Len2) > MaxDist) then
    Exit(MaxDist + 1);

  if Len1 <= 64 then
  begin
    MetaOsaBuildPattern(S1, Len1, Pat);
    Dist := MetaOsaDistancePrepared(Pat, S2, Len2);
  end
  else if Len2 <= 64 then
  begin
    MetaOsaBuildPattern(S2, Len2, Pat);
    Dist := MetaOsaDistancePrepared(Pat, S1, Len1);
  end
  else
    Dist := MetaOsaDistanceBanded(S1, Len1, S2, Len2, MaxDist);

  if (MaxDist >= 0) and (Dist > MaxDist) then
    Result := MaxDist + 1
  else
    Result := Dist;
end;

function MetaFzyHasMatch(
  LowerNeedle: PByte;
  NLen: LongInt;
  LowerHaystack: PByte;
  HLen: LongInt
): Boolean;
var
  NI, HI: LongInt;
  Target: Byte;
begin
  if (NLen <= 0) or (NLen > HLen) then
    Exit(False);
  NI := 0;
  HI := 0;
  while NI < NLen do
  begin
    Target := MetaFuzzyNormalizeSepByte(LowerNeedle[NI]);
    while (HI < HLen) and (MetaFuzzyNormalizeSepByte(LowerHaystack[HI]) <> Target) do
      Inc(HI);
    if HI >= HLen then
      Exit(False);
    Inc(HI);
    Inc(NI);
  end;
  Result := True;
end;

function MetaFzyScore(
  LowerNeedle: PByte;
  NLen: LongInt;
  LowerHaystack: PByte;
  HLen: LongInt;
  RawHaystack: PByte
): Double;
var
  D, M: array[0..META_CORE_FZY_MAX_LEN - 1] of Double;
  Bonus: array[0..META_CORE_FZY_MAX_LEN - 1] of Double;
  FirstPos, LastPos: array[0..META_CORE_FZY_MAX_LEN - 1] of SmallInt;
  I, J, FPos, LPos, RowEnd: LongInt;
  LastCh, RawCh, TargetCh: Byte;
  PrevScore, GapScore, PrevD, PrevM, Score, AltScore, GapCand: Double;
begin
  if (NLen <= 0) or (HLen <= 0) or (NLen > HLen) or (HLen > META_CORE_FZY_MAX_LEN) then
    Exit(META_CORE_FZY_SCORE_MIN);

  if NLen = HLen then
  begin
    if not MetaFuzzyBytesEqualSepNorm(LowerNeedle, LowerHaystack, NLen) then
      Exit(META_CORE_FZY_SCORE_MIN);
    Exit(META_CORE_FZY_SCORE_MAX);
  end;

  J := 0;
  for I := 0 to NLen - 1 do
  begin
    TargetCh := MetaFuzzyNormalizeSepByte(LowerNeedle[I]);
    while (J < HLen) and (MetaFuzzyNormalizeSepByte(LowerHaystack[J]) <> TargetCh) do
      Inc(J);
    if J >= HLen then
      Exit(META_CORE_FZY_SCORE_MIN);
    FirstPos[I] := SmallInt(J);
    Inc(J);
  end;

  J := HLen - 1;
  for I := NLen - 1 downto 0 do
  begin
    TargetCh := MetaFuzzyNormalizeSepByte(LowerNeedle[I]);
    FPos := FirstPos[I];
    while (J >= FPos) and (MetaFuzzyNormalizeSepByte(LowerHaystack[J]) <> TargetCh) do
      Dec(J);
    if J < FPos then
      Exit(META_CORE_FZY_SCORE_MIN);
    LastPos[I] := SmallInt(J);
    Dec(J);
  end;

  FPos := FirstPos[0];
  LPos := LastPos[NLen - 1];
  if RawHaystack <> nil then
  begin
    if FPos = 0 then
      LastCh := Ord('/')
    else
      LastCh := RawHaystack[FPos - 1];
    for J := FPos to LPos do
    begin
      RawCh := RawHaystack[J];
      Bonus[J] := FFzyBonusStates[FFzyBonusIndex[RawCh], LastCh];
      LastCh := RawCh;
    end;
  end
  else
  begin
    if FPos = 0 then
      LastCh := Ord('/')
    else
      LastCh := LowerHaystack[FPos - 1];
    for J := FPos to LPos do
    begin
      RawCh := LowerHaystack[J];
      Bonus[J] := FFzyBonusStates[FFzyBonusIndex[RawCh], LastCh];
      LastCh := RawCh;
    end;
  end;

  D[0] := META_CORE_FZY_SCORE_MIN;
  M[0] := META_CORE_FZY_SCORE_MIN;

  for I := 0 to NLen - 1 do
  begin
    FPos := FirstPos[I];
    LPos := LastPos[I];
    PrevScore := META_CORE_FZY_SCORE_MIN;
    if I = NLen - 1 then
    begin
      GapScore := META_FZY_GAP_TRAILING;
      RowEnd := HLen - 1;
    end
    else
    begin
      GapScore := META_FZY_GAP_INNER;
      RowEnd := LastPos[I + 1] - 1;
    end;

    if (I > 0) and (FPos > 0) then
    begin
      PrevD := D[FPos - 1];
      PrevM := M[FPos - 1];
    end
    else
    begin
      PrevD := META_CORE_FZY_SCORE_MIN;
      PrevM := META_CORE_FZY_SCORE_MIN;
    end;

    TargetCh := MetaFuzzyNormalizeSepByte(LowerNeedle[I]);
    for J := FPos to LPos do
    begin
      if TargetCh = MetaFuzzyNormalizeSepByte(LowerHaystack[J]) then
      begin
        Score := META_CORE_FZY_SCORE_MIN;
        if I = 0 then
          Score := (J * META_FZY_GAP_LEADING) + Bonus[J]
        else if J > 0 then
        begin
          Score := PrevM + Bonus[J];
          AltScore := PrevD + META_FZY_MATCH_CONSECUTIVE;
          if AltScore > Score then
            Score := AltScore;
        end;
        if (I > 0) and (J < LPos) then
        begin
          PrevD := D[J];
          PrevM := M[J];
        end;
        D[J] := Score;
        GapCand := PrevScore + GapScore;
        if Score > GapCand then
          PrevScore := Score
        else
          PrevScore := GapCand;
        M[J] := PrevScore;
      end
      else
      begin
        if (I > 0) and (J < LPos) then
        begin
          PrevD := D[J];
          PrevM := M[J];
        end;
        D[J] := META_CORE_FZY_SCORE_MIN;
        PrevScore := PrevScore + GapScore;
        M[J] := PrevScore;
      end;
    end;

    if I = NLen - 1 then
    begin
      for J := LPos + 1 to RowEnd do
        PrevScore := PrevScore + GapScore;
      Exit(PrevScore);
    end
    else
    begin
      for J := LPos + 1 to RowEnd do
      begin
        D[J] := META_CORE_FZY_SCORE_MIN;
        PrevScore := PrevScore + GapScore;
        M[J] := PrevScore;
      end;
    end;
  end;

  Result := M[HLen - 1];
end;

function MetaPartialRatioPercent(
  Shorter: PByte;
  ShorterLen: LongInt;
  Longer: PByte;
  LongerLen: LongInt
): Double;
var
  HStrand: array[0..META_CORE_MAX_QUERY_LEN - 1] of SmallInt;
  VStrand: array[0..META_CORE_SEAWEED_MAX_CAND - 1] of SmallInt;
  EndCol, StartCol: array[0..META_CORE_SEAWEED_MAX_CAND - 1] of SmallInt;
  I, J, K, HS, VS, Strand, Inside: LongInt;
  E, B, BestLcs, BestLen, CurLcs, CurLen: LongInt;
  Ch1: Byte;
begin
  if (ShorterLen <= 0) or (LongerLen <= 0) then
    Exit(0.0);
  if ShorterLen > META_CORE_MAX_QUERY_LEN then
    ShorterLen := META_CORE_MAX_QUERY_LEN;
  if LongerLen > META_CORE_SEAWEED_MAX_CAND then
    LongerLen := META_CORE_SEAWEED_MAX_CAND;
  if ShorterLen > LongerLen then
    Exit(0.0);

  for I := 0 to ShorterLen - 1 do
    HStrand[I] := SmallInt(I);
  for J := 0 to LongerLen - 1 do
    VStrand[J] := SmallInt(ShorterLen + J);

  for I := 0 to ShorterLen - 1 do
  begin
    Ch1 := Shorter[I];
    HS := HStrand[ShorterLen - 1 - I];
    for J := 0 to LongerLen - 1 do
    begin
      VS := VStrand[J];
      if (Ch1 = Longer[J]) or (HS > VS) then
      begin
        VStrand[J] := SmallInt(HS);
        HS := VS;
      end;
    end;
    HStrand[ShorterLen - 1 - I] := SmallInt(HS);
  end;

  for J := 0 to LongerLen - 1 do
  begin
    EndCol[J] := -1;
    StartCol[J] := -1;
  end;

  for J := 0 to LongerLen - 1 do
  begin
    Strand := VStrand[J];
    if Strand >= ShorterLen then
    begin
      StartCol[J] := SmallInt(Strand - ShorterLen);
      EndCol[Strand - ShorterLen] := SmallInt(J);
    end;
  end;

  BestLcs := 0;
  BestLen := ShorterLen;
  Inside := 0;

  for K := 0 to ShorterLen - 1 do
  begin
    E := EndCol[K];
    B := StartCol[K];
    if (E >= 0) and (E <= K) then Inc(Inside);
    if (B >= 0) and (B <= K) then Inc(Inside);
    if E = K then Dec(Inside);
    CurLen := K + 1;
    CurLcs := CurLen - Inside;
    if CurLcs * (ShorterLen + BestLen) > BestLcs * (ShorterLen + CurLen) then
    begin
      BestLcs := CurLcs;
      BestLen := CurLen;
    end;
  end;

  for I := 0 to LongerLen - ShorterLen - 1 do
  begin
    J := I + ShorterLen;
    E := EndCol[I];
    B := StartCol[I];
    if (E >= I) and (E < J) then Dec(Inside);
    if (B >= I) and (B < J) then Dec(Inside);
    if E = I then Inc(Inside);

    E := EndCol[J];
    B := StartCol[J];
    if (E > I) and (E <= J) then Inc(Inside);
    if (B > I) and (B <= J) then Inc(Inside);
    if E = J then Dec(Inside);

    CurLcs := ShorterLen - Inside;
    if CurLcs * (ShorterLen + BestLen) > BestLcs * (ShorterLen + ShorterLen) then
    begin
      BestLcs := CurLcs;
      BestLen := ShorterLen;
    end;
  end;

  for K := LongerLen - ShorterLen to LongerLen - 2 do
  begin
    E := EndCol[K];
    B := StartCol[K];
    if (E >= K) and (E < LongerLen) then Dec(Inside);
    if (B >= K) and (B < LongerLen) then Dec(Inside);
    if E = K then Inc(Inside);
    CurLen := LongerLen - K - 1;
    CurLcs := CurLen - Inside;
    if CurLcs * (ShorterLen + BestLen) > BestLcs * (ShorterLen + CurLen) then
    begin
      BestLcs := CurLcs;
      BestLen := CurLen;
    end;
  end;

  if BestLcs <= 0 then
    Exit(0.0);
  Result := (200.0 * BestLcs) / Double(ShorterLen + BestLen);
end;

function MetaFuzzyPrepareQuery(
  QueryUtf8: PByte;
  QueryLen: LongInt;
  out PQ: TMetaPreparedQuery
): Boolean;
var
  I, OutLen, TStart, TLen, NumIdx: LongInt;
  B, PrevB: Byte;
  NumVal: Int64;
  AllDigits: Boolean;
begin
  MetaFuzzyCoreEnsureLuts;
  PQ.RawLen := 0;
  PQ.Len := 0;
  PQ.Mask := 0;
  PQ.DistinctChars := 0;
  PQ.FirstChar := 0;
  PQ.SecondChar := 0;
  PQ.TokenCount := 0;
  PQ.FullOsaReady := False;
  PQ.IsAsciiAlphaNumOnly := True;
  PQ.NumericId := -1;

  if (QueryUtf8 = nil) or (QueryLen <= 0) then
    Exit(False);

  PQ.RawLen := QueryLen;
  I := 0;
  OutLen := 0;
  PrevB := 0;
  PQ.IsAsciiAlphaNumOnly := True;

  while (I < QueryLen) and (OutLen < META_CORE_MAX_QUERY_LEN) do
  begin
    B := FoldNextUtf8Byte(QueryUtf8, QueryLen, I);
    if B <= 32 then
    begin
      if (OutLen > 0) and (PrevB <> 32) then
      begin
        PQ.Buf[OutLen] := 32;
        Inc(OutLen);
        PrevB := 32;
      end;
    end
    else
    begin
      PQ.Buf[OutLen] := B;
      Inc(OutLen);
      PrevB := B;
      if not (((B >= Ord('a')) and (B <= Ord('z'))) or ((B >= Ord('0')) and (B <= Ord('9')))) then
        PQ.IsAsciiAlphaNumOnly := False;
    end;
  end;

  if (OutLen > 0) and (PQ.Buf[OutLen - 1] = 32) then
    Dec(OutLen);

  if OutLen <= 0 then
    Exit(False);

  PQ.Len := OutLen;
  PQ.FirstChar := PQ.Buf[0];
  if OutLen >= 2 then
    PQ.SecondChar := PQ.Buf[1]
  else
    PQ.SecondChar := 0;
  PQ.Mask := MetaFuzzyComputeMask(@PQ.Buf[0], OutLen);
  PQ.DistinctChars := MetaFuzzyPopCnt64(PQ.Mask);

  if OutLen <= 64 then
  begin
    MetaOsaBuildPattern(@PQ.Buf[0], OutLen, PQ.FullOsaPat);
    PQ.FullOsaReady := True;
  end;

  NumIdx := 0;
  if (OutLen >= 2) and (PQ.Buf[0] = Ord('#')) then
    NumIdx := 1;
  AllDigits := (OutLen - NumIdx >= 1) and (OutLen - NumIdx <= 8);
  NumVal := 0;
  if AllDigits then
  begin
    for I := NumIdx to OutLen - 1 do
    begin
      if (PQ.Buf[I] < Ord('0')) or (PQ.Buf[I] > Ord('9')) then
      begin
        AllDigits := False;
        Break;
      end;
      NumVal := NumVal * 10 + (PQ.Buf[I] - Ord('0'));
    end;
    if AllDigits and (NumVal > 0) and (NumVal <= 99999999) then
      PQ.NumericId := LongInt(NumVal);
  end;

  I := 0;
  PQ.TokenCount := 0;
  while (I < OutLen) and (PQ.TokenCount < META_CORE_MAX_TOKENS) do
  begin
    while (I < OutLen) and (FWordSep[PQ.Buf[I]] <> 0) do
      Inc(I);
    if I >= OutLen then
      Break;
    TStart := I;
    while (I < OutLen) and (FWordSep[PQ.Buf[I]] = 0) do
      Inc(I);
    TLen := I - TStart;
    if TLen > 0 then
    begin
      PQ.Tokens[PQ.TokenCount].Off := SmallInt(TStart);
      PQ.Tokens[PQ.TokenCount].Len := SmallInt(TLen);
      PQ.Tokens[PQ.TokenCount].Mask := MetaFuzzyComputeMask(@PQ.Buf[TStart], TLen);
      PQ.Tokens[PQ.TokenCount].FirstChar := PQ.Buf[TStart];
      PQ.Tokens[PQ.TokenCount].OsaReady := False;
      Inc(PQ.TokenCount);
    end;
  end;

  if PQ.TokenCount >= 2 then
  begin
    for I := 0 to PQ.TokenCount - 1 do
    begin
      if PQ.Tokens[I].Len <= 64 then
      begin
        MetaOsaBuildPattern(@PQ.Buf[PQ.Tokens[I].Off], PQ.Tokens[I].Len, PQ.Tokens[I].OsaPat);
        PQ.Tokens[I].OsaReady := True;
      end;
    end;
  end
  else if (PQ.TokenCount = 1) and (PQ.Tokens[0].Len <> PQ.Len) and (PQ.Tokens[0].Len <= 64) then
  begin
    MetaOsaBuildPattern(@PQ.Buf[PQ.Tokens[0].Off], PQ.Tokens[0].Len, PQ.Tokens[0].OsaPat);
    PQ.Tokens[0].OsaReady := True;
  end;

  Result := True;
end;

function MetaFuzzyPrefilterPass(
  constref PQ: TMetaPreparedQuery;
  CandMask: QWord;
  CandLen: LongInt;
  Profile: LongInt
): Boolean; inline;
var
  M: QWord;
begin
  if CandLen <= 0 then
    Exit(False);

  if (Profile <> META_PROFILE_LONG_GALLERY) and (PQ.Len >= 4) and (CandLen + 2 < PQ.Len) then
    Exit(False);

  M := PQ.Mask and (not CandMask);
  if PQ.Len <= 3 then
    Exit(M = 0);

  M := M and (M - 1);
  if (PQ.Len <= 5) or (PQ.DistinctChars <= 6) then
    Exit(M = 0);

  Result := (M and (M - 1)) = 0;
end;

function FindSubstringPos(
  Needle: PByte;
  NLen: LongInt;
  Haystack: PByte;
  HLen: LongInt;
  out AtWordBoundary: Boolean
): LongInt;
var
  I, J, LastStart: LongInt;
  FirstB, FirstNorm, HB, NB: Byte;
  Matched, Boundary, CjkNeedleBoundary: Boolean;
  FirstAny: LongInt;
begin
  AtWordBoundary := False;
  if (NLen <= 0) or (NLen > HLen) then
    Exit(-1);

  FirstB := Needle[0];
  FirstNorm := MetaFuzzyNormalizeSepByte(FirstB);
  CjkNeedleBoundary := (FirstB >= $E3) and ((NLen >= 6) or (FirstB >= $E4));
  LastStart := HLen - NLen;
  FirstAny := -1;

  for I := 0 to LastStart do
  begin
    HB := Haystack[I];
    if (HB = FirstB) or (MetaFuzzyNormalizeSepByte(HB) = FirstNorm) then
    begin
      Matched := True;
      for J := 1 to NLen - 1 do
      begin
        HB := Haystack[I + J];
        NB := Needle[J];
        if (HB <> NB) and (MetaFuzzyNormalizeSepByte(HB) <> MetaFuzzyNormalizeSepByte(NB)) then
        begin
          Matched := False;
          Break;
        end;
      end;
      if Matched then
      begin
        Boundary := (I = 0) or
          (FWordSep[Haystack[I - 1]] <> 0) or
          CjkNeedleBoundary or
          ((FirstB < $80) and (I >= 3) and (Haystack[I - 3] >= $E3));
        if Boundary then
        begin
          AtWordBoundary := True;
          Exit(I);
        end;
        if FirstAny < 0 then
          FirstAny := I;
      end;
    end;
  end;

  Result := FirstAny;
end;

function CheckExactAcronym(
  QueryBuf: PByte;
  QLen: LongInt;
  CandLower: PByte;
  CandLen: LongInt;
  Profile: LongInt;
  out ExactWordCountMatch: Boolean
): Boolean;
var
  Initials: array[0..META_CORE_MAX_CAND_TOKENS - 1] of Byte;
  InitCount, I, QI, CI: LongInt;
  InWord: Boolean;
begin
  ExactWordCountMatch := False;
  if Profile = META_PROFILE_LONG_GALLERY then
    Exit(False);
  if (QLen < 2) or (QLen > 6) then
    Exit(False);
  if (Profile <> META_PROFILE_SHORT_TAG) and (QLen <> 2) then
    Exit(False);

  InitCount := 0;
  InWord := False;
  for I := 0 to CandLen - 1 do
  begin
    if FWordSep[CandLower[I]] <> 0 then
      InWord := False
    else if not InWord then
    begin
      InWord := True;
      if InitCount < META_CORE_MAX_CAND_TOKENS then
      begin
        Initials[InitCount] := CandLower[I];
        Inc(InitCount);
      end;
    end;
  end;

  if InitCount < QLen then
    Exit(False);

  if Profile = META_PROFILE_SHORT_TAG then
  begin
    QI := 0;
    for CI := 0 to InitCount - 1 do
    begin
      if Initials[CI] = QueryBuf[QI] then
      begin
        Inc(QI);
        if QI = QLen then
        begin
          ExactWordCountMatch := (InitCount = QLen);
          Exit(True);
        end;
      end;
    end;
    Exit(False);
  end;

  if (QLen = 2) and (InitCount = 2) and (Initials[0] = QueryBuf[0]) and (Initials[1] = QueryBuf[1]) then
  begin
    ExactWordCountMatch := True;
    Exit(True);
  end;

  Result := False;
end;

function ScoreMultiTokenSet(
  constref PQ: TMetaPreparedQuery;
  CandLower: PByte;
  CandLen: LongInt;
  Profile: LongInt
): LongInt;
var
  CandTokOff, CandTokLen: array[0..META_CORE_MAX_CAND_TOKENS - 1] of LongInt;
  CandTokMask: array[0..META_CORE_MAX_CAND_TOKENS - 1] of QWord;
  CandTokHasMask: array[0..META_CORE_MAX_CAND_TOKENS - 1] of Boolean;
  CandTokUsed: array[0..META_CORE_MAX_CAND_TOKENS - 1] of Boolean;
  CandTokCount, I, TStart, TLen, QI, CI, BestIdx: LongInt;
  BestSim, CurSim, SumSim, AvgSim, OrderScale: Double;
  QPtr, CPtr: PByte;
  QLen, CLen, MaxLen, Dist, MaxAllowedDist, PrevMatchIdx, ExactTokens, MatchedTokens, MissedTokens: LongInt;
  InOrder, AllExact, AllMatched, UsedFuzzyTypo, CurWasTypo, BestWasTypo: Boolean;
  Missing: LongInt;
  QFirst: Byte;
begin
  if PQ.TokenCount <= 0 then
    Exit(0);

  CandTokCount := 0;
  I := 0;
  while (I < CandLen) and (CandTokCount < META_CORE_MAX_CAND_TOKENS) do
  begin
    while (I < CandLen) and (FWordSep[CandLower[I]] <> 0) do
      Inc(I);
    if I >= CandLen then
      Break;
    TStart := I;
    while (I < CandLen) and (FWordSep[CandLower[I]] = 0) do
      Inc(I);
    TLen := I - TStart;
    if TLen > 0 then
    begin
      CandTokOff[CandTokCount] := TStart;
      CandTokLen[CandTokCount] := TLen;
      CandTokHasMask[CandTokCount] := False;
      CandTokUsed[CandTokCount] := False;
      Inc(CandTokCount);
    end;
  end;

  if CandTokCount = 0 then
    Exit(0);

  SumSim := 0.0;
  PrevMatchIdx := -1;
  InOrder := True;
  AllExact := True;
  AllMatched := True;
  UsedFuzzyTypo := False;
  ExactTokens := 0;
  MatchedTokens := 0;
  MissedTokens := 0;

  for QI := 0 to PQ.TokenCount - 1 do
  begin
    QPtr := @PQ.Buf[PQ.Tokens[QI].Off];
    QLen := PQ.Tokens[QI].Len;
    QFirst := PQ.Tokens[QI].FirstChar;
    BestSim := 0.0;
    BestIdx := -1;
    BestWasTypo := False;

    if QLen <= 3 then
      MaxAllowedDist := 0
    else if QLen <= 5 then
      MaxAllowedDist := 1
    else
      MaxAllowedDist := 2;

    for CI := 0 to CandTokCount - 1 do
    begin
      if CandTokUsed[CI] then
        Continue;
      CLen := CandTokLen[CI];
      CPtr := @CandLower[CandTokOff[CI]];

      CurSim := 0.0;
      CurWasTypo := False;
      if (CPtr[0] = QFirst) and (QLen = CLen) and (RawBytesEqual(QPtr, CPtr, QLen)) then
      begin
        CurSim := 1.0;
      end
      else if (CPtr[0] = QFirst) and (QLen < CLen) and (RawBytesEqual(QPtr, CPtr, QLen)) then
      begin
        CurSim := 0.92 + 0.06 * (Double(QLen) / Double(CLen));
      end
      else if (MaxAllowedDist > 0) and
              ((Profile = META_PROFILE_SHORT_TAG) or (QLen > 5) or
               (CPtr[0] = QFirst) or
               ((QLen >= 2) and (CLen >= 2) and (CPtr[0] = QPtr[1]) and (CPtr[1] = QFirst))) then
      begin
        if Abs(QLen - CLen) <= MaxAllowedDist then
        begin
          if not CandTokHasMask[CI] then
          begin
            CandTokMask[CI] := MetaFuzzyComputeMask(CPtr, CLen);
            CandTokHasMask[CI] := True;
          end;
          Missing := MetaFuzzyPopCnt64(PQ.Tokens[QI].Mask and (not CandTokMask[CI]));
          if Missing <= MaxAllowedDist then
          begin
            if PQ.Tokens[QI].OsaReady then
              Dist := MetaOsaDistancePrepared(PQ.Tokens[QI].OsaPat, CPtr, CLen)
            else if (PQ.TokenCount = 1) and PQ.FullOsaReady and (PQ.Tokens[0].Off = 0) and (PQ.Tokens[0].Len = PQ.Len) then
              Dist := MetaOsaDistancePrepared(PQ.FullOsaPat, CPtr, CLen)
            else
              Dist := MetaOsaDistance(QPtr, QLen, CPtr, CLen, MaxAllowedDist);
            if Dist <= MaxAllowedDist then
            begin
              MaxLen := QLen;
              if CLen > MaxLen then MaxLen := CLen;
              CurSim := 1.0 - (Double(Dist) / Double(MaxLen));
              if CurSim > 0.94 then
                CurSim := 0.94;
              CurWasTypo := True;
            end;
          end;
        end
        else if (QLen >= 4) and (CLen > QLen) and (CLen <= QLen + 8) then
        begin
          if not CandTokHasMask[CI] then
          begin
            CandTokMask[CI] := MetaFuzzyComputeMask(CPtr, CLen);
            CandTokHasMask[CI] := True;
          end;
          Missing := MetaFuzzyPopCnt64(PQ.Tokens[QI].Mask and (not CandTokMask[CI]));
          if Missing <= 1 then
          begin
            if PQ.Tokens[QI].OsaReady then
              Dist := MetaOsaPrefixMinDistancePrepared(PQ.Tokens[QI].OsaPat, CPtr, CLen, 1)
            else if (PQ.TokenCount = 1) and PQ.FullOsaReady and (PQ.Tokens[0].Off = 0) and (PQ.Tokens[0].Len = PQ.Len) then
              Dist := MetaOsaPrefixMinDistancePrepared(PQ.FullOsaPat, CPtr, CLen, 1)
            else
              Dist := MetaOsaDistance(QPtr, QLen, CPtr, QLen, 1);
            if (Dist > 0) and (Dist <= 1) then
            begin
              CurSim := 0.84 - (0.04 * Dist);
              CurWasTypo := True;
            end;
          end;
        end;
      end;

      if CurSim > BestSim then
      begin
        BestSim := CurSim;
        BestIdx := CI;
        BestWasTypo := CurWasTypo;
        if BestSim >= 0.999 then
          Break;
      end;
    end;

    if (BestIdx >= 0) and (BestSim >= 0.65) then
    begin
      CandTokUsed[BestIdx] := True;
      Inc(MatchedTokens);
      if BestSim >= 0.999 then
        Inc(ExactTokens)
      else
        AllExact := False;
      if BestWasTypo then
        UsedFuzzyTypo := True;
      if BestIdx < PrevMatchIdx then
        InOrder := False;
      PrevMatchIdx := BestIdx;
      SumSim := SumSim + BestSim;
    end
    else
    begin
      AllMatched := False;
      AllExact := False;
      if (Profile <> META_PROFILE_LONG_GALLERY) or (PQ.TokenCount <= 4) then
        Exit(0);
      Inc(MissedTokens);
      if MissedTokens > 1 then
        Exit(0);
    end;
  end;

  if MatchedTokens = 0 then
    Exit(0);

  if not AllMatched then
  begin
    if (Profile <> META_PROFILE_LONG_GALLERY) or (PQ.TokenCount < 5) or (MatchedTokens < PQ.TokenCount - 1) then
      Exit(0);
    if (SumSim / Double(MatchedTokens)) < 0.88 then
      Exit(0);
  end;

  AvgSim := SumSim / Double(PQ.TokenCount);
  if InOrder then
    OrderScale := 1.0
  else
    OrderScale := 0.95;

  if AllMatched and AllExact then
  begin
    if CandTokCount = PQ.TokenCount then
    begin
      if InOrder then
        Result := 715000
      else
        Result := 713500;
    end
    else
    begin
      if InOrder then
        Result := 712000
      else
        Result := 706000;
      Dec(Result, (CandTokCount - PQ.TokenCount) * 350);
    end;
    Exit;
  end;

  if AllMatched then
  begin
    if UsedFuzzyTypo and (Profile <> META_PROFILE_SHORT_TAG) then
    begin
      Result := 535000 + MetaRoundPos(88000.0 * AvgSim * OrderScale);
      if CandTokCount = PQ.TokenCount then
        Inc(Result, 2000)
      else if CandTokCount > PQ.TokenCount then
        Dec(Result, (CandTokCount - PQ.TokenCount) * 350);
      if Result > 628000 then
        Result := 628000;
      Exit;
    end;
    Result := 660000 + MetaRoundPos(46000.0 * AvgSim * OrderScale);
    if CandTokCount = PQ.TokenCount then
      Inc(Result, 2500)
    else if CandTokCount > PQ.TokenCount then
      Dec(Result, (CandTokCount - PQ.TokenCount) * 350);
    if Result > META_TIER_TOKEN_SET_MAX - 3000 then
      Result := META_TIER_TOKEN_SET_MAX - 3000;
    Exit;
  end;

  Result := 540000 + MetaRoundPos(110000.0 * AvgSim * OrderScale);
  if Result > 635000 then
    Result := 635000;
end;

function HasPartialRatioAnchorSupport(
  constref PQ: TMetaPreparedQuery;
  CandLower: PByte;
  CandLen: LongInt
): Boolean;
var
  A0, A1, A2: array[0..3] of Byte;
  IsRightHalf: array[0..3] of Boolean;
  UseTri: Boolean;
  SampleCount, HalfPos, Step, Pos, I, S: LongInt;
  HasLeft, HasRight, NeedBothHalves: Boolean;
  C0, C1, C2: Byte;
begin
  if (PQ.Len < 4) or (CandLen < 3) then
    Exit(False);

  UseTri := PQ.Len >= 8;
  HalfPos := PQ.Len div 2;
  SampleCount := 0;
  Step := (PQ.Len - 2) div 4;
  if Step < 2 then
    Step := 2;

  Pos := 0;
  while (Pos <= PQ.Len - (2 + Ord(UseTri))) and (SampleCount < 4) do
  begin
    if (FWordSep[PQ.Buf[Pos]] = 0) and (FWordSep[PQ.Buf[Pos + 1]] = 0) and
       ((not UseTri) or (FWordSep[PQ.Buf[Pos + 2]] = 0)) then
    begin
      A0[SampleCount] := PQ.Buf[Pos];
      A1[SampleCount] := PQ.Buf[Pos + 1];
      if UseTri then
        A2[SampleCount] := PQ.Buf[Pos + 2]
      else
        A2[SampleCount] := 0;
      IsRightHalf[SampleCount] := Pos >= HalfPos;
      Inc(SampleCount);
      Inc(Pos, Step);
    end
    else
      Inc(Pos);
  end;

  if SampleCount = 0 then
    Exit(True);

  NeedBothHalves := False;
  HasLeft := False;
  HasRight := False;
  for S := 0 to SampleCount - 1 do
  begin
    if IsRightHalf[S] then
      HasRight := True
    else
      HasLeft := True;
  end;
  NeedBothHalves := HasLeft and HasRight;
  HasLeft := False;
  HasRight := False;

  if UseTri then
  begin
    for I := 0 to CandLen - 3 do
    begin
      C0 := CandLower[I];
      C1 := CandLower[I + 1];
      C2 := CandLower[I + 2];
      for S := 0 to SampleCount - 1 do
      begin
        if (C0 = A0[S]) and (C1 = A1[S]) and (C2 = A2[S]) then
        begin
          if IsRightHalf[S] then HasRight := True else HasLeft := True;
          if NeedBothHalves then
          begin
            if HasLeft and HasRight then
              Exit(True);
          end
          else
            Exit(True);
        end;
      end;
    end;
  end
  else
  begin
    for I := 0 to CandLen - 2 do
    begin
      C0 := CandLower[I];
      C1 := CandLower[I + 1];
      for S := 0 to SampleCount - 1 do
      begin
        if (C0 = A0[S]) and (C1 = A1[S]) then
        begin
          if IsRightHalf[S] then HasRight := True else HasLeft := True;
          if NeedBothHalves then
          begin
            if HasLeft and HasRight then
              Exit(True);
          end
          else
            Exit(True);
        end;
      end;
    end;
  end;

  Result := False;
end;

function MetaHybridScoreCandidate(
  constref PQ: TMetaPreparedQuery;
  CandLower: PByte;
  CandLen: LongInt;
  CandRaw: PByte;
  Profile: LongInt;
  MinScoreExclusive: LongInt
): LongInt;
var
  QLen, SubPos, MaxLen, Dist, MaxEdit, BestScore, ScoreVal: LongInt;
  AtBoundary, ExactAcronymWords, HasFzy: Boolean;
  FzyRaw, FzyNorm, OsaSim, PartialPct, LenRatio: Double;
  PrefixRatio: Double;
begin
  BestScore := 0;
  QLen := PQ.Len;
  if (QLen <= 0) or (CandLen <= 0) then
    Exit(0);

  if (QLen = CandLen) and MetaFuzzyBytesEqualSepNorm(@PQ.Buf[0], CandLower, QLen) then
    Exit(META_TIER_EXACT);

  if (QLen < CandLen) and MetaFuzzyBytesEqualSepNorm(@PQ.Buf[0], CandLower, QLen) then
  begin
    PrefixRatio := Double(QLen) / Double(CandLen);
    BestScore := 860000 + MetaRoundPos(60000.0 * PrefixRatio);
    if BestScore > META_TIER_PREFIX_MAX then
      BestScore := META_TIER_PREFIX_MAX;
    Exit(BestScore);
  end;

  if MinScoreExclusive < META_TIER_WORD_BOUNDARY_MAX then
  begin
    SubPos := FindSubstringPos(@PQ.Buf[0], QLen, CandLower, CandLen, AtBoundary);
    if SubPos >= 0 then
    begin
      if AtBoundary then
      begin
        ScoreVal := 790000 + MetaRoundPos(55000.0 * (Double(QLen) / Double(CandLen)));
        if SubPos < 40 then
          Inc(ScoreVal, (40 - SubPos) * 120);
        if ScoreVal > META_TIER_WORD_BOUNDARY_MAX then
          ScoreVal := META_TIER_WORD_BOUNDARY_MAX;
        Exit(ScoreVal);
      end
      else if (Profile = META_PROFILE_SHORT_TAG) or (QLen >= 6) then
      begin
        ScoreVal := 490000 + MetaRoundPos(50000.0 * (Double(QLen) / Double(CandLen)));
        if ScoreVal > BestScore then
          BestScore := ScoreVal;
      end;
    end;
  end;

  if (Profile <> META_PROFILE_LONG_GALLERY) and
     (BestScore < META_TIER_ACRONYM_MAX) and (MinScoreExclusive < META_TIER_ACRONYM_MAX) and
     PQ.IsAsciiAlphaNumOnly and (QLen >= 2) and (QLen <= 6) then
  begin
    if CheckExactAcronym(@PQ.Buf[0], QLen, CandLower, CandLen, Profile, ExactAcronymWords) then
    begin
      ScoreVal := 735000;
      if ExactAcronymWords then
        Inc(ScoreVal, 35000)
      else
        Inc(ScoreVal, MetaRoundPos(20000.0 * (Double(QLen) / Double(CandLen))));
      if ScoreVal > META_TIER_ACRONYM_MAX then
        ScoreVal := META_TIER_ACRONYM_MAX;
      if ScoreVal > BestScore then
        BestScore := ScoreVal;
    end;
  end;

  if (BestScore < META_TIER_TOKEN_SET_MAX) and (MinScoreExclusive < META_TIER_TOKEN_SET_MAX) then
  begin
    if (PQ.TokenCount >= 2) or
       ((Profile = META_PROFILE_LONG_GALLERY) and (PQ.Len >= 3)) or
       ((Profile = META_PROFILE_GALLERY_ENTITY) and (PQ.Len >= 4)) then
    begin
      ScoreVal := ScoreMultiTokenSet(PQ, CandLower, CandLen, Profile);
      if ScoreVal > BestScore then
        BestScore := ScoreVal;
    end;
  end;

  if (BestScore < META_TIER_OSA_TYPO_MAX) and (MinScoreExclusive < META_TIER_OSA_TYPO_MAX) and
     (QLen >= 4) then
  begin
    if QLen <= 5 then
      MaxEdit := 1
    else
      MaxEdit := 2;

    if (Abs(CandLen - QLen) <= MaxEdit) and
       ((Profile = META_PROFILE_SHORT_TAG) or (QLen > 5) or
        (CandLower[0] = PQ.FirstChar) or
        ((QLen >= 2) and (CandLen >= 2) and (CandLower[0] = PQ.SecondChar) and (CandLower[1] = PQ.FirstChar))) then
    begin
      if PQ.FullOsaReady then
        Dist := MetaOsaDistancePrepared(PQ.FullOsaPat, CandLower, CandLen)
      else
        Dist := MetaOsaDistance(@PQ.Buf[0], QLen, CandLower, CandLen, MaxEdit);

      if (Dist > 0) and (Dist <= MaxEdit) then
      begin
        MaxLen := QLen;
        if CandLen > MaxLen then MaxLen := CandLen;
        OsaSim := 1.0 - (Double(Dist) / Double(MaxLen));
        if OsaSim >= 0.62 then
        begin
          if Profile = META_PROFILE_SHORT_TAG then
          begin
            ScoreVal := 560000 + MetaRoundPos(95000.0 * OsaSim);
            if CandLower[0] = PQ.FirstChar then
              Inc(ScoreVal, 4000);
            if ScoreVal > META_TIER_OSA_TYPO_MAX then
              ScoreVal := META_TIER_OSA_TYPO_MAX;
          end
          else
          begin
            ScoreVal := 540000 + MetaRoundPos(86000.0 * OsaSim);
            if CandLower[0] = PQ.FirstChar then
              Inc(ScoreVal, 4000);
            if ScoreVal > 630000 then
              ScoreVal := 630000;
          end;
          if ScoreVal > BestScore then
            BestScore := ScoreVal;
        end;
      end;
    end
    else if (Profile = META_PROFILE_SHORT_TAG) and (QLen >= 5) and (CandLen > QLen) and (CandLen <= QLen + 14) then
    begin
      if PQ.FullOsaReady then
        Dist := MetaOsaPrefixMinDistancePrepared(PQ.FullOsaPat, CandLower, CandLen, 2)
      else
        Dist := MetaOsaDistance(@PQ.Buf[0], QLen, CandLower, QLen, 2);
      if (Dist > 0) and (Dist <= 2) then
      begin
        OsaSim := 1.0 - (Double(Dist) / Double(QLen));
        if OsaSim >= 0.70 then
        begin
          ScoreVal := 565000 + MetaRoundPos(70000.0 * OsaSim);
          if CandLower[0] = PQ.FirstChar then
            Inc(ScoreVal, 4000);
          if ScoreVal > META_TIER_OSA_TYPO_MAX then
            ScoreVal := META_TIER_OSA_TYPO_MAX;
          if ScoreVal > BestScore then
            BestScore := ScoreVal;
        end;
      end;
    end;
  end;

  if (Profile = META_PROFILE_SHORT_TAG) and
     (BestScore < META_TIER_FZY_MAX) and (MinScoreExclusive < META_TIER_FZY_MAX) and
     (CandLen >= QLen) and (CandLen <= META_CORE_FZY_MAX_LEN) then
  begin
    HasFzy := MetaFzyHasMatch(@PQ.Buf[0], QLen, CandLower, CandLen);
    if HasFzy then
    begin
      FzyRaw := MetaFzyScore(@PQ.Buf[0], QLen, CandLower, CandLen, CandRaw);
      if FzyRaw > META_CORE_FZY_SCORE_MIN * 0.5 then
      begin
        FzyNorm := (FzyRaw + Double(QLen) * 0.25) / (Double(QLen) * 1.25);
        if FzyNorm < 0.0 then FzyNorm := 0.0;
        if FzyNorm > 1.0 then FzyNorm := 1.0;
        ScoreVal := 420000 + MetaRoundPos(135000.0 * FzyNorm);
        if ScoreVal > META_TIER_FZY_MAX then
          ScoreVal := META_TIER_FZY_MAX;
        if ScoreVal > BestScore then
          BestScore := ScoreVal;
      end;
    end;
  end;

  if (Profile = META_PROFILE_LONG_GALLERY) and
     (BestScore < META_TIER_PARTIAL_MAX) and
     (MinScoreExclusive < META_TIER_PARTIAL_MAX) and
     (QLen >= 6) and
     (CandLen > QLen) and
     (CandLen <= META_CORE_SEAWEED_MAX_CAND) and
     ((PQ.TokenCount = 1) or (BestScore > 0) or
      HasPartialRatioAnchorSupport(PQ, CandLower, CandLen)) then
  begin
    PartialPct := MetaPartialRatioPercent(@PQ.Buf[0], QLen, CandLower, CandLen);
    if PartialPct >= 86.0 then
    begin
      LenRatio := Double(CandLen) / Double(QLen);
      if LenRatio > 8.0 then
        PartialPct := PartialPct * 0.95;
      ScoreVal := 385000 + MetaRoundPos(1600.0 * PartialPct);
      if ScoreVal > META_TIER_PARTIAL_MAX then
        ScoreVal := META_TIER_PARTIAL_MAX;
      if ScoreVal > BestScore then
        BestScore := ScoreVal;
    end;
  end;

  Result := BestScore;
end;

function MetaHeapEntryIsBetter(const A, B: TMetaTopHeapEntry): Boolean; inline;
begin
  if A.Score <> B.Score then
    Exit(A.Score > B.Score);
  if A.TieA <> B.TieA then
    Exit(A.TieA > B.TieA);
  Result := A.TieB < B.TieB;
end;

procedure SiftDownMin(Heap: PMetaTopHeapEntry; Size, StartIdx: LongInt); inline;
var
  Idx, Left, Right, Worst: LongInt;
  Tmp: TMetaTopHeapEntry;
begin
  Idx := StartIdx;
  while True do
  begin
    Left := (Idx shl 1) + 1;
    if Left >= Size then
      Break;
    Right := Left + 1;
    Worst := Left;
    if (Right < Size) and MetaHeapEntryIsBetter(Heap[Worst], Heap[Right]) then
      Worst := Right;
    if MetaHeapEntryIsBetter(Heap[Idx], Heap[Worst]) then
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

procedure MetaHeapPushTopK(
  Heap: PMetaTopHeapEntry;
  var HeapSize: LongInt;
  MaxK: LongInt;
  const Candidate: TMetaTopHeapEntry
);
var
  Idx, Parent: LongInt;
  Tmp: TMetaTopHeapEntry;
begin
  if MaxK <= 0 then
    Exit;
  if HeapSize < MaxK then
  begin
    Idx := HeapSize;
    Heap[Idx] := Candidate;
    Inc(HeapSize);
    while Idx > 0 do
    begin
      Parent := (Idx - 1) shr 1;
      if MetaHeapEntryIsBetter(Heap[Parent], Heap[Idx]) then
      begin
        Tmp := Heap[Parent];
        Heap[Parent] := Heap[Idx];
        Heap[Idx] := Tmp;
        Idx := Parent;
      end
      else
        Break;
    end;
  end
  else if MetaHeapEntryIsBetter(Candidate, Heap[0]) then
  begin
    Heap[0] := Candidate;
    SiftDownMin(Heap, HeapSize, 0);
  end;
end;

procedure MetaHeapSortDesc(Heap: PMetaTopHeapEntry; HeapSize: LongInt);
var
  I, J: LongInt;
  Key: TMetaTopHeapEntry;
begin
  for I := 1 to HeapSize - 1 do
  begin
    Key := Heap[I];
    J := I - 1;
    while (J >= 0) and MetaHeapEntryIsBetter(Key, Heap[J]) do
    begin
      Heap[J + 1] := Heap[J];
      Dec(J);
    end;
    Heap[J + 1] := Key;
  end;
end;

end.
