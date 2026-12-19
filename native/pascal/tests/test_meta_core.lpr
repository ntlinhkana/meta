program test_meta_core;

{$mode objfpc}{$H+}

uses
  SysUtils,
  meta_sha256,
  meta_pow,
  meta_fuzzy_core,
  meta_fuzzy_tags,
  meta_fuzzy_galleries,
  meta_local_scanner,
  meta_img_probe,
  meta_image_crop,
  meta_lz4,
  meta_similarity,
  meta_library_stats,
  meta_pascal_capi;

var
  TotalTests: Integer = 0;
  FailedTests: Integer = 0;

procedure AssertTrue(const Name: string; Cond: Boolean);
begin
  Inc(TotalTests);
  if not Cond then
  begin
    Inc(FailedTests);
    WriteLn('FAIL: ', Name);
  end;
end;

procedure AssertEqualsStr(const Name, Expected, Actual: string);
begin
  Inc(TotalTests);
  if Expected <> Actual then
  begin
    Inc(FailedTests);
    WriteLn('FAIL: ', Name, ' expected=', Expected, ' actual=', Actual);
  end;
end;

procedure AssertEqualsInt(const Name: string; Expected, Actual: LongInt);
begin
  Inc(TotalTests);
  if Expected <> Actual then
  begin
    Inc(FailedTests);
    WriteLn('FAIL: ', Name, ' expected=', Expected, ' actual=', Actual);
  end;
end;

function OsaStr(const A, B: AnsiString): LongInt;
var
  PA, PB: PByte;
begin
  if Length(A) > 0 then PA := @A[1] else PA := nil;
  if Length(B) > 0 then PB := @B[1] else PB := nil;
  Result := MetaOsaDistance(PA, Length(A), PB, Length(B), -1);
end;

function FzyStr(const Needle, Haystack: AnsiString): Double;
var
  LowerN, LowerH: AnsiString;
begin
  LowerN := LowerCase(Needle);
  LowerH := LowerCase(Haystack);
  Result := MetaFzyScore(@LowerN[1], Length(LowerN), @LowerH[1], Length(LowerH), @Haystack[1]);
end;

function Sha256StringHex(const S: AnsiString): string;
var
  Digest: TSha256Digest;
begin
  if Length(S) = 0 then
    Sha256Compute(nil, 0, Digest)
  else
    Sha256Compute(@S[1], Length(S), Digest);
  Result := Sha256ToHex(Digest);
end;

procedure TestPascalCapiV2Metadata;
var
  VerBuf: array[0..127] of Byte;
  VerLen: LongInt;
  VerStr: AnsiString;
  InfoPtr: PAnsiChar;
begin
  meta_pascal_init;
  InfoPtr := meta_pascal_engine_info;
  AssertTrue('meta_pascal_engine_info returns static C-ABI v2 banner', string(InfoPtr) = 'FPC 3.2.4 (aarch64-ios, static C-ABI v2)');
  VerLen := meta_pascal_version(@VerBuf[0], SizeOf(VerBuf));
  AssertTrue('meta_pascal_version writes banner', VerLen > 10);
  SetString(VerStr, PAnsiChar(@VerBuf[0]), VerLen);
  AssertEqualsStr('meta_pascal_version exact banner', 'FPC 3.2.4 (aarch64-ios, static C-ABI v2)', string(VerStr));
end;

procedure TestSha256NistVectorsAndThroughput;
var
  Ctx: TSha256Context;
  Digest: TSha256Digest;
  BlockA: array[0..999] of Byte;
  BenchBuf: array of Byte;
  I: LongInt;
  T0, T1: QWord;
  ElapsedSec, MbPerSec: Double;
  CapiIn: AnsiString;
begin
  AssertEqualsStr(
    'SHA-256 empty string',
    'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855',
    Sha256StringHex('')
  );
  AssertEqualsStr(
    'SHA-256 abc',
    'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    Sha256StringHex('abc')
  );
  AssertEqualsStr(
    'SHA-256 55-byte boundary',
    '9f4390f8d30c2dd92ec9f095b65e2b9ae9b0a925a5258e241c9f1e910f734318',
    Sha256StringHex(StringOfChar('a', 55))
  );
  AssertEqualsStr(
    'SHA-256 56-byte NIST two-block vector',
    '248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1',
    Sha256StringHex('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq')
  );
  AssertEqualsStr(
    'SHA-256 64-byte exact single block',
    'ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb',
    Sha256StringHex(StringOfChar('a', 64))
  );

  FillChar(BlockA[0], SizeOf(BlockA), Ord('a'));
  Sha256Init(Ctx);
  for I := 1 to 1000 do
    Sha256Update(Ctx, @BlockA[0], SizeOf(BlockA));
  Sha256Final(Ctx, Digest);
  AssertEqualsStr(
    'SHA-256 1,000,000 a NIST long vector',
    'cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0',
    Sha256ToHex(Digest)
  );

  CapiIn := 'abc';
  meta_pascal_sha256(@CapiIn[1], Length(CapiIn), @Digest[0]);
  AssertEqualsStr(
    'C-ABI meta_pascal_sha256 abc',
    'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    Sha256ToHex(Digest)
  );
  AssertTrue('C-ABI engine info contains FPC', Pos('FPC ', string(meta_pascal_engine_info())) = 1);
{$ifdef CPU64}
  AssertEqualsStr('Host FPC version is 3.2.4', '3.2.4', {$I %FPCVERSION%});
{$else}
  AssertTrue('Host Win32 FPC version supported', ({$I %FPCVERSION%} = '3.2.4') or ({$I %FPCVERSION%} = '3.2.2'));
{$endif}

  SetLength(BenchBuf, 1024 * 1024);
  for I := 0 to Length(BenchBuf) - 1 do
    BenchBuf[I] := Byte((I * 31) and $FF);
  T0 := GetTickCount64;
  for I := 1 to 16 do
    Sha256Compute(@BenchBuf[0], Length(BenchBuf), Digest);
  T1 := GetTickCount64;
  if T1 > T0 then
    ElapsedSec := (T1 - T0) / 1000.0
  else
    ElapsedSec := 0.001;
  MbPerSec := 16.0 / ElapsedSec;
  WriteLn('SHA-256 throughput (16 MiB): ', FormatFloat('0.0', MbPerSec), ' MB/s');
end;

procedure TestPowBitmaskAndHelpers;
var
  Digest: TSha256Digest;
  NumBuf: array[0..31] of Byte;
  Len: LongInt;
  Formatted: AnsiString;
  SampleChallenge: AnsiString;
begin
  FillChar(Digest[0], SizeOf(Digest), 0);
  Digest[2] := $7F;
  AssertTrue('17 leading zero bits passes for 00 00 7F', MetaHasLeadingZeroBits(Digest, 17));
  AssertTrue('18 leading zero bits fails for 00 00 7F', not MetaHasLeadingZeroBits(Digest, 18));
  AssertTrue('16 leading zero bits passes for 00 00 7F', MetaHasLeadingZeroBits(Digest, 16));
  AssertTrue('0 difficulty always passes', MetaHasLeadingZeroBits(Digest, 0));
  AssertTrue('negative difficulty passes', MetaHasLeadingZeroBits(Digest, -5));
  AssertTrue('difficulty > 256 fails', not MetaHasLeadingZeroBits(Digest, 257));

  Digest[0] := $01;
  Digest[1] := $00;
  Digest[2] := $00;
  AssertTrue('7 leading zero bits passes for 01', MetaHasLeadingZeroBits(Digest, 7));
  AssertTrue('8 leading zero bits fails for 01', not MetaHasLeadingZeroBits(Digest, 8));

  FillChar(Digest[0], SizeOf(Digest), 0);
  AssertTrue('256 leading zero bits passes for all-zero digest', MetaHasLeadingZeroBits(Digest, 256));

  Len := MetaFormatUnsignedInt64(0, @NumBuf[0]);
  SetString(Formatted, PAnsiChar(@NumBuf[0]), Len);
  AssertEqualsStr('Format 0', '0', Formatted);

  Len := MetaFormatUnsignedInt64(18446744073709551615, @NumBuf[0]);
  SetString(Formatted, PAnsiChar(@NumBuf[0]), Len);
  AssertEqualsStr('Format max QWord', '18446744073709551615', Formatted);

  SampleChallenge := 'abcdef0123456789';
  AssertTrue('Difficulty 0 returns 0 immediately', MetaSolvePowChunk(@SampleChallenge[1], Length(SampleChallenge), 0, 0, 1024) = 0);
  AssertTrue('Real PoW difficulty 8 finds valid nonce >= 0', MetaSolvePowChunk(@SampleChallenge[1], Length(SampleChallenge), 8, 0, 100000) >= 0);
  AssertTrue('Exhausted 1-iter difficulty 24 returns META_POW_CHUNK_EXHAUSTED', MetaSolvePowChunk(@SampleChallenge[1], Length(SampleChallenge), 24, 0, 1) = META_POW_CHUNK_EXHAUSTED);
  AssertTrue('Invalid null PoW challenge returns META_POW_NOT_IMPLEMENTED', meta_pascal_solve_pow_chunk(nil, 0, 8, 0, 1024) = META_POW_NOT_IMPLEMENTED);
  AssertTrue('C-ABI PoW difficulty 0 returns 0', meta_pascal_solve_pow_chunk(@SampleChallenge[1], Length(SampleChallenge), 0, 0, 1024) = 0);
end;

function IndexOfId(const Arr: array of LongInt; Count, TargetId: LongInt): LongInt;
var
  I: LongInt;
begin
  for I := 0 to Count - 1 do
  begin
    if Arr[I] = TargetId then
      Exit(I);
  end;
  Result := -1;
end;

procedure TestFzyAndRapidFuzzPrimitives;
var
  S64A, S64B, S70A, S70B, ShortQ, LongTitle: AnsiString;
  PScore: Double;
begin
  MetaFuzzyCoreEnsureLuts;

  AssertEqualsInt('OSA exact = 0', 0, OsaStr('shindol', 'shindol'));
  AssertEqualsInt('OSA adjacent transposition ca/ac = 1', 1, OsaStr('ca', 'ac'));
  AssertEqualsInt('OSA transposition shindlo/shindol = 1', 1, OsaStr('shindlo', 'shindol'));
  AssertEqualsInt('OSA transposition fmeale/female = 1', 1, OsaStr('fmeale', 'female'));
  AssertEqualsInt('OSA deletion stockngs/stockings = 1', 1, OsaStr('stockngs', 'stockings'));
  AssertEqualsInt('OSA insertion full collor/full color = 1', 1, OsaStr('full collor', 'full color'));
  AssertEqualsInt('OSA substitution kitten/sitten = 1', 1, OsaStr('kitten', 'sitten'));
  AssertEqualsInt('OSA non-restricted ca/abc = 3', 3, OsaStr('ca', 'abc'));
  AssertEqualsInt('OSA 2-edit distance kitten/sitting = 3', 3, OsaStr('kitten', 'sitting'));

  S64A := StringOfChar('a', 63) + 'b';
  S64B := StringOfChar('a', 62) + 'ba';
  AssertEqualsInt('OSA 64-bit boundary transposition = 1', 1, OsaStr(S64A, S64B));

  S70A := StringOfChar('x', 68) + 'ab';
  S70B := StringOfChar('x', 68) + 'ba';
  AssertEqualsInt('OSA >64 banded fallback transposition = 1', 1, OsaStr(S70A, S70B));

  AssertTrue('fzy prefers word boundary over mid-word', FzyStr('fc', 'full color') > FzyStr('fc', 'face'));
  AssertTrue('fzy prefers consecutive over split', FzyStr('abc', 'abcde') > FzyStr('abc', 'axbxc'));
  AssertTrue('fzy prefers camelCase boundary', FzyStr('fb', 'fooBar') > FzyStr('fb', 'foobaz'));
  AssertTrue('fzy prefers shorter candidate on tie', FzyStr('am', 'app/models') > FzyStr('am', 'app/models/very_long_name'));

  ShortQ := 'metamorphosis';
  LongTitle := '[shindol] metamorphosis [english] [digital]';
  PScore := MetaPartialRatioPercent(@ShortQ[1], Length(ShortQ), @LongTitle[1], Length(LongTitle));
  AssertTrue('RapidFuzz partial_ratio exact substring = 100', PScore > 99.9);

  ShortQ := 'metamorposis';
  PScore := MetaPartialRatioPercent(@ShortQ[1], Length(ShortQ), @LongTitle[1], Length(LongTitle));
  AssertTrue('RapidFuzz partial_ratio 1-deletion > 90', PScore > 90.0);
end;

procedure TestFuzzyRankingAndBenchmark;
const
  BENCH_COUNT = 86411;
  SAMPLE_NAMES: array[0..22] of AnsiString = (
    'sole female',
    'sole male',
    'big breasts',
    'stockings',
    'schoolgirl uniform',
    'shibari',
    'touhou project',
    'glasses',
    'lolita',
    'female male',
    'female',
    'mikoto',
    'mikoto',
    'mikoto',
    'mikoto',
    'mikoto alpha',
    'mikoto beta',
    'kuro shiro',
    'full color',
    'face',
    'safe',
    'shindol',
    'loli'
  );
  SAMPLE_TYPES: array[0..22] of Byte = (
    4, 4, 4, 4, 4, 4, 3, 4,
    4, 4, 4,
    1, 6, 2, 4, 4, 4, 1,
    4, 4, 4, 1, 4
  );
  SAMPLE_COUNTS: array[0..22] of LongInt = (
    125000, 110000, 140000, 82000, 68000, 12000, 54000, 49000,
    31000, 15000, 50000,
    15, 20, 5000, 90000, 85000, 84000, 900,
    95000, 200000, 200000, 2500, 160000
  );
  REALISTIC_WORDS: array[0..15] of AnsiString = (
    'crimson', 'velvet', 'midnight', 'harbor', 'lantern', 'autumn', 'ribbon', 'garden',
    'pastel', 'silver', 'cottage', 'summer', 'winter', 'blossom', 'cobalt', 'amber'
  );
  REALISTIC_WORDS_B: array[0..15] of AnsiString = (
    'kimono', 'apron', 'sweater', 'umbrella', 'balcony', 'library', 'festival', 'meadow',
    'teacup', 'notebook', 'bicycle', 'rooftop', 'horizon', 'mirage', 'atelier', 'sonata'
  );
var
  Ids, Counts, Offsets: array of LongInt;
  Types, NameBytes: array of Byte;
  OutIds: array[0..63] of LongInt;
  I, N, Offset, TotalBytes, Found, QIdx, IdxA, IdxB: LongInt;
  S, Q: AnsiString;
  T0, T1: QWord;
  AvgMs: Double;
  BenchQueries: array[0..6] of AnsiString;
  BenchExpectedIds: array[0..6] of LongInt;
  PQCore: TMetaPreparedQuery;
  CandStr, SwappedQ, Long45, QTok40: AnsiString;
  S1, S2: LongInt;
begin
  N := Length(SAMPLE_NAMES);
  SetLength(Ids, N);
  SetLength(Types, N);
  SetLength(Counts, N);
  SetLength(Offsets, N + 1);
  TotalBytes := 0;
  for I := 0 to N - 1 do
    Inc(TotalBytes, Length(SAMPLE_NAMES[I]));
  SetLength(NameBytes, TotalBytes);

  Offset := 0;
  for I := 0 to N - 1 do
  begin
    Ids[I] := 100 + I;
    Types[I] := SAMPLE_TYPES[I];
    Counts[I] := SAMPLE_COUNTS[I];
    Offsets[I] := Offset;
    S := SAMPLE_NAMES[I];
    Move(S[1], NameBytes[Offset], Length(S));
    Inc(Offset, Length(S));
  end;
  Offsets[N] := Offset;

  AssertTrue('C-ABI load small sample index', meta_pascal_fuzzy_load(@Ids[0], @Types[0], @Counts[0], @Offsets[0], N, @NameBytes[0], TotalBytes) = N);
  AssertTrue('C-ABI loaded count matches', meta_pascal_fuzzy_count() = N);

  Q := 'stockings';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Exact match finds stockings first', (Found >= 1) and (OutIds[0] = 103));

  Q := 'stockngs';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Typo 1-deletion finds stockings', (Found >= 1) and (OutIds[0] = 103));

  Q := 'sole femlae';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Typo 1-transposition finds sole female', (Found >= 1) and (OutIds[0] = 100));

  Q := 'sf';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Acronym sf ranks sole female ahead of higher-count safe', (Found >= 1) and (OutIds[0] = 100));

  Q := 'fc';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Acronym fc ranks full color ahead of higher-count face', (Found >= 1) and (OutIds[0] = 118));

  Q := 'shindlo';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Transposition shindlo finds shindol first', (Found >= 1) and (OutIds[0] = 121));

  Q := 'color full';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Swapped tokens color full finds full color first', (Found >= 1) and (OutIds[0] = 118));

  Q := 'full collor';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Extra letter full collor finds full color first', (Found >= 1) and (OutIds[0] = 118));

  Q := 'touhou';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), 3, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=3 finds touhou project', (Found = 1) and (OutIds[0] = 106));
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), 4, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=4 excludes parody touhou project', Found = 0);

  Q := 'shibari';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 50000, 5, @OutIds[0]);
  AssertTrue('MinCount=50000 excludes shibari (12000)', Found = 0);

  Q := 'olita';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Bug 1 regression: deletion with leading char swap olita matches lolita', IndexOfId(OutIds, Found, 108) >= 0);

  Q := 'male';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 10, @OutIds[0]);
  IdxA := IndexOfId(OutIds, Found, 109);
  IdxB := IndexOfId(OutIds, Found, 110);
  AssertTrue('Bug 2 regression: word-boundary female male beats mid-word female', (IdxA >= 0) and (IdxB >= 0) and (IdxA < IdxB));

  Q := 'schoolgg';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Bug 3 regression: 1-insertion prefix typo schoolgg matches schoolgirl uniform', IndexOfId(OutIds, Found, 104) >= 0);

  Q := 'shiro kuro';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Multi-token order-independent shiro kuro matches kuro shiro', (Found >= 1) and (OutIds[0] = 117));

  Q := 'mikoto';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 4, @OutIds[0]);
  AssertTrue('Cross-type exact collision retains artist mikoto', IndexOfId(OutIds, Found, 111) >= 0);
  AssertTrue('Cross-type exact collision retains group mikoto', IndexOfId(OutIds, Found, 112) >= 0);
  AssertTrue('Cross-type exact collision retains character mikoto', IndexOfId(OutIds, Found, 113) >= 0);
  AssertTrue('Cross-type exact collision retains tag mikoto', IndexOfId(OutIds, Found, 114) >= 0);

  SwappedQ := 'hatsune miku';
  AssertTrue('Prepare swapped character query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := 'miku hatsune';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  CandStr := 'miku hatsune cosplay album';
  S2 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  AssertTrue('Exact swapped character name outranks longer extra-word tag', (S1 > 710000) and (S1 > S2));

  SwappedQ := 'witchhat ateler';
  AssertTrue('Prepare merged multi-word typo query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := '[artist] witch hat atelier side story';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_LONG_GALLERY, 0);
  AssertTrue('Merged multi-word typo witchhat ateler matches long title via partial_ratio', S1 >= 460000);

  Long45 := 't01 t02 t03 t04 t05 t06 t07 t08 t09 t10 t11 t12 t13 t14 t15 t16 ' +
            't17 t18 t19 t20 t21 t22 t23 t24 t25 t26 t27 t28 t29 t30 t31 t32 ' +
            't33 t34 t35 t36 t37 t38 t39 doujinshi t41 t42 t43 t44 full color';
  QTok40 := 'doujinshi color';
  AssertTrue('Prepare >32-token query', MetaFuzzyPrepareQuery(@QTok40[1], Length(QTok40), PQCore));
  S1 := MetaHybridScoreCandidate(PQCore, @Long45[1], Length(Long45), @Long45[1], META_PROFILE_LONG_GALLERY, 0);
  AssertTrue('Token #40+ inside 45-token candidate is matched cleanly', S1 >= 650000);

  SetLength(Ids, BENCH_COUNT);
  SetLength(Types, BENCH_COUNT);
  SetLength(Counts, BENCH_COUNT);
  SetLength(Offsets, BENCH_COUNT + 1);
  SetLength(NameBytes, BENCH_COUNT * 28);
  Offset := 0;
  for I := 0 to BENCH_COUNT - 1 do
  begin
    Ids[I] := 100 + I;
    Types[I] := Byte((I mod 7) + 1);
    Counts[I] := (I * 37) mod 150000;
    Offsets[I] := Offset;
    if I < N then
    begin
      S := SAMPLE_NAMES[I];
      Types[I] := SAMPLE_TYPES[I];
      Counts[I] := SAMPLE_COUNTS[I];
    end
    else if I = 80000 then
      S := 'miku hatsune'
    else
      S := REALISTIC_WORDS[I and 15] + ' ' + REALISTIC_WORDS_B[(I shr 4) and 15] + ' ' + IntToStr(I);
    if Offset + Length(S) > Length(NameBytes) then
      SetLength(NameBytes, Length(NameBytes) * 2);
    Move(S[1], NameBytes[Offset], Length(S));
    Inc(Offset, Length(S));
  end;
  Offsets[BENCH_COUNT] := Offset;

  T0 := GetTickCount64;
  AssertTrue('Load 86,411 non-repetitive tags', MetaFuzzyLoad(@Ids[0], @Types[0], @Counts[0], @Offsets[0], BENCH_COUNT, @NameBytes[0], Offset) = BENCH_COUNT);
  T1 := GetTickCount64;
  WriteLn('Loaded ', BENCH_COUNT, ' non-repetitive tags in ', (T1 - T0), ' ms');

  BenchQueries[0] := 'loli';        BenchExpectedIds[0] := 122;
  BenchQueries[1] := 'fc';          BenchExpectedIds[1] := 118;
  BenchQueries[2] := 'sf';          BenchExpectedIds[2] := 100;
  BenchQueries[3] := 'shindlo';     BenchExpectedIds[3] := 121;
  BenchQueries[4] := 'color full';  BenchExpectedIds[4] := 118;
  BenchQueries[5] := 'full collor'; BenchExpectedIds[5] := 118;
  BenchQueries[6] := 'hatsune miku';BenchExpectedIds[6] := 80100;

  for QIdx := 0 to 6 do
  begin
    Q := BenchQueries[QIdx];
    Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 36, @OutIds[0]);
    AssertTrue('86k non-repetitive Rank #1 exact for ' + Q, (Found > 0) and (OutIds[0] = BenchExpectedIds[QIdx]));
  end;

  T0 := GetTickCount64;
  for QIdx := 0 to 69 do
  begin
    Q := BenchQueries[QIdx mod 7];
    Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 36, @OutIds[0]);
    if (Found <= 0) or (OutIds[0] <> BenchExpectedIds[QIdx mod 7]) then
      AssertTrue('86k benchmark Rank #1 hit', False);
  end;
  T1 := GetTickCount64;
  AvgMs := (T1 - T0) / 70.0;
  WriteLn('86,411-tag non-repetitive Rank #1 avg latency (7 queries): ', FormatFloat('0.00', AvgMs), ' ms/query');
  AssertTrue('86,411-tag hybrid search < 3.0 ms/query on host', AvgMs < 3.0);

  meta_pascal_fuzzy_clear();
  AssertTrue('C-ABI clear resets tag count to 0', meta_pascal_fuzzy_count() = 0);
end;

procedure TestGalleryCorpusSearchAndBenchmark;
const
  GALLERY_BENCH_COUNT = 1200;
var
  Ids, Scores, Offsets: array of LongInt;
  Bytes: array of Byte;
  OutIds: array[0..63] of LongInt;
  I, F, Offset, Found, QIdx, TagIdx: LongInt;
  Fields: array[0..META_GALLERY_FIELD_COUNT - 1] of AnsiString;
  Q, FortyFiveTags, S: AnsiString;
  T0, T1: QWord;
  AvgMs: Double;
  BenchQ: array[0..5] of AnsiString;
begin
  SetLength(Ids, GALLERY_BENCH_COUNT);
  SetLength(Scores, GALLERY_BENCH_COUNT);
  SetLength(Offsets, GALLERY_BENCH_COUNT * META_GALLERY_FIELD_COUNT + 1);
  SetLength(Bytes, GALLERY_BENCH_COUNT * 1024);
  Offset := 0;

  FortyFiveTags := '';
  for TagIdx := 1 to 44 do
  begin
    if TagIdx > 1 then
      FortyFiveTags := FortyFiveTags + ' | ';
    FortyFiveTags := FortyFiveTags + 'filler tag number ' + IntToStr(TagIdx);
  end;

  for I := 0 to GALLERY_BENCH_COUNT - 1 do
  begin
    for F := 0 to META_GALLERY_FIELD_COUNT - 1 do
      Fields[F] := '';

    if I = 0 then
    begin
      Ids[I] := 177013;
      Scores[I] := 5000;
      Fields[META_GF_TITLE] := 'Metamorphosis | [ShindoL] Henshin [English] [Digital]';
      Fields[META_GF_ARTIST] := 'shindol';
      Fields[META_GF_GROUP] := 'da hootch';
      Fields[META_GF_PARODY] := 'original';
      Fields[META_GF_CHARACTER] := 'saki yoshida';
      Fields[META_GF_CATEGORY] := 'doujinshi';
      Fields[META_GF_LANGUAGE] := 'english | translated';
      Fields[META_GF_TAG] := FortyFiveTags + ' | sole female | glasses | full color';
    end
    else if I = 1 then
    begin
      Ids[I] := 412345;
      Scores[I] := 4900;
      Fields[META_GF_TITLE] := 'Summer Anthology | (C98) [Studio Alpha (Kana)] Vocaloid & Sensei Collection [English]';
      Fields[META_GF_ARTIST] := 'kana';
      Fields[META_GF_GROUP] := 'studio alpha';
      Fields[META_GF_PARODY] := 'blue archive | vocaloid';
      Fields[META_GF_CHARACTER] := 'miku hatsune | shiroko sunaookami';
      Fields[META_GF_CATEGORY] := 'doujinshi';
      Fields[META_GF_LANGUAGE] := 'english | translated';
      Fields[META_GF_TAG] := FortyFiveTags + ' | stockings | full color';
    end
    else if I = 2 then
    begin
      Ids[I] := 501234;
      Scores[I] := 4800;
      Fields[META_GF_TITLE] := 'Rem Morning Routine | (C95) [Circle Beta] Rem Quiet Morning';
      Fields[META_GF_ARTIST] := 'ayaya';
      Fields[META_GF_GROUP] := 'circle beta';
      Fields[META_GF_PARODY] := 're zero kara hajimeru isekai seikatsu';
      Fields[META_GF_CHARACTER] := 'rem | emilia';
      Fields[META_GF_CATEGORY] := 'doujinshi';
      Fields[META_GF_LANGUAGE] := 'japanese';
      Fields[META_GF_TAG] := FortyFiveTags + ' | maid | sole female';
    end
    else if I = 3 then
    begin
      Ids[I] := 691551;
      Scores[I] := 4700;
      Fields[META_GF_TITLE] := 'Witch Hat Atelier Side Story | (C101) [Circle Beta] Witch Hat Atelier Side Story [Chinese]';
      Fields[META_GF_ARTIST] := 'rumiko takahashi';
      Fields[META_GF_GROUP] := 'circle beta';
      Fields[META_GF_PARODY] := 'witch hat atelier';
      Fields[META_GF_CHARACTER] := 'coco';
      Fields[META_GF_CATEGORY] := 'manga';
      Fields[META_GF_LANGUAGE] := 'chinese | translated';
      Fields[META_GF_TAG] := FortyFiveTags + ' | western | yaoi';
    end
    else
    begin
      Ids[I] := 800000 + I;
      Scores[I] := 1000 - (I mod 500);
      Fields[META_GF_TITLE] := 'Long Doujin Story Volume ' + IntToStr(I) + ' | (C' + IntToStr(80 + (I mod 25)) +
        ') [Group' + IntToStr(I mod 40) + '] Long Doujin Story Volume ' + IntToStr(I) + ' [English]';
      Fields[META_GF_ARTIST] := 'artist' + IntToStr(I mod 90);
      Fields[META_GF_GROUP] := 'group' + IntToStr(I mod 40);
      Fields[META_GF_PARODY] := 'parody' + IntToStr(I mod 30);
      Fields[META_GF_CHARACTER] := 'chara' + IntToStr(I mod 60);
      Fields[META_GF_CATEGORY] := 'doujinshi';
      Fields[META_GF_LANGUAGE] := 'english';
      Fields[META_GF_TAG] := FortyFiveTags + ' | sole female | stockings';
    end;

    for F := 0 to META_GALLERY_FIELD_COUNT - 1 do
    begin
      Offsets[I * META_GALLERY_FIELD_COUNT + F] := Offset;
      S := Fields[F];
      if Length(S) > 0 then
      begin
        if Offset + Length(S) > Length(Bytes) then
          SetLength(Bytes, (Offset + Length(S)) * 2);
        Move(S[1], Bytes[Offset], Length(S));
        Inc(Offset, Length(S));
      end;
    end;
  end;
  Offsets[GALLERY_BENCH_COUNT * META_GALLERY_FIELD_COUNT] := Offset;

  AssertTrue('Average gallery metadata exceeds 800 bytes', (Offset div GALLERY_BENCH_COUNT) >= 800);
  AssertTrue(
    'C-ABI load 1200 8-field galleries into corpus 0',
    meta_pascal_gallery_load(0, @Ids[0], @Scores[0], @Offsets[0], GALLERY_BENCH_COUNT, @Bytes[0], Offset) = GALLERY_BENCH_COUNT
  );
  AssertEqualsInt('Corpus 0 count', GALLERY_BENCH_COUNT, MetaGalleryCorpusCount(0));
  AssertEqualsInt('Independent corpus 1 still empty', 0, MetaGalleryCorpusCount(1));

  Q := 'shindlo doujinshi english';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Cross-field shindlo doujinshi english ranks #177013 first', (Found >= 1) and (OutIds[0] = 177013));

  Q := 'alpha miku doujinshi';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Cross-field alpha miku doujinshi ranks #412345 first', (Found >= 1) and (OutIds[0] = 412345));

  Q := 'rem re zeroo maid';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Cross-field rem re zeroo maid (with >800B tags) ranks #501234 first', (Found >= 1) and (OutIds[0] = 501234));

  Q := 'group:beta';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Field qualifier group:beta finds circle beta galleries only', (Found = 2) and ((OutIds[0] = 501234) or (OutIds[0] = 691551)));

  Q := 'group:"circle beta" -western';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Exclusion -western removes #691551 leaving only #501234', (Found = 1) and (OutIds[0] = 501234));

  Q := 'character:"hatsune miku"';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Swapped character:"hatsune miku" matches canonical miku hatsune #412345', (Found >= 1) and (OutIds[0] = 412345));

  Q := 'category:manga';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Category qualifier category:manga finds #691551 only', (Found = 1) and (OutIds[0] = 691551));

  Q := 'tag:"full color" artist:shindlo';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Late tag #47 full color + artist typo shindlo finds #177013 first', (Found = 1) and (OutIds[0] = 177013));

  Q := 'witchhat ateler';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Merged typo query witchhat ateler finds #691551 first', (Found >= 1) and (OutIds[0] = 691551));

  Q := '#691551';
  Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Exact #ID query finds #691551 first', (Found >= 1) and (OutIds[0] = 691551));

  BenchQ[0] := 'shindlo doujinshi english';
  BenchQ[1] := 'alpha miku doujinshi';
  BenchQ[2] := 'rem re zeroo maid';
  BenchQ[3] := 'group:"circle beta" -western';
  BenchQ[4] := 'character:"hatsune miku"';
  BenchQ[5] := 'witchhat ateler';

  T0 := GetTickCount64;
  for QIdx := 0 to 59 do
  begin
    Q := BenchQ[QIdx mod 6];
    Found := meta_pascal_gallery_search(0, @Q[1], Length(Q), 36, @OutIds[0]);
    if Found <= 0 then
      AssertTrue('8-field gallery benchmark returns hit', False);
  end;
  T1 := GetTickCount64;
  AvgMs := (T1 - T0) / 60.0;
  WriteLn('1,200-gallery (>800B, 45+ tags, 8-field) avg latency: ', FormatFloat('0.00', AvgMs), ' ms/query');
  AssertTrue('1,200-gallery 8-field search < 2.5 ms/query on host', AvgMs < 2.5);

  meta_pascal_gallery_clear(0);
  AssertEqualsInt('C-ABI gallery clear resets corpus 0', 0, MetaGalleryCorpusCount(0));
  MetaGalleryClearAll;
end;

procedure TestLocalScannerHelpers;
var
  S: AnsiString;
begin
  S := '.512345';
  AssertEqualsInt('Scanner parses valid dot-id marker', 512345, MetaScannerParseIdMarker(@S[1], Length(S)));
  S := '.nomedia';
  AssertEqualsInt('Scanner rejects .nomedia as id marker', -1, MetaScannerParseIdMarker(@S[1], Length(S)));
  S := '001.webp';
  AssertEqualsInt('Scanner parses zero-padded webp page number', 1, MetaScannerParsePageNumber(@S[1], Length(S)));
  S := '12.JPG';
  AssertEqualsInt('Scanner parses uppercase JPG page number', 12, MetaScannerParsePageNumber(@S[1], Length(S)));
  S := '000.jpg';
  AssertEqualsInt('Scanner rejects zero page number', -1, MetaScannerParsePageNumber(@S[1], Length(S)));
  S := 'thumb.jpg';
  AssertEqualsInt('Scanner rejects non-numeric image file as page', -1, MetaScannerParsePageNumber(@S[1], Length(S)));
  S := 'cover.webp';
  AssertTrue('Scanner detects cover.webp', MetaScannerIsCoverName(@S[1], Length(S)));
  S := 'cover.txt';
  AssertTrue('Scanner rejects non-image cover.txt', not MetaScannerIsCoverName(@S[1], Length(S)));
end;

procedure TestImageProbeEngine;
var
  Jpg: array[0..31] of Byte;
  Png: array[0..39] of Byte;
  Gif: array[0..15] of Byte;
  Webp: array[0..35] of Byte;
  Out4: array[0..3] of LongInt;
begin
  FillChar(Jpg[0], SizeOf(Jpg), 0);
  Jpg[0] := $FF; Jpg[1] := $D8; Jpg[2] := $FF; Jpg[3] := $E0; Jpg[4] := 0; Jpg[5] := 2;
  Jpg[6] := $FF; Jpg[7] := $C0; Jpg[8] := 0; Jpg[9] := 11; Jpg[10] := 8;
  Jpg[11] := 1; Jpg[12] := $E0; Jpg[13] := 2; Jpg[14] := $80;
  AssertEqualsInt('Probe JPEG header', 1, meta_pascal_probe_image_buffer(@Jpg[0], 16, @Out4[0]));
  AssertEqualsInt('Probe JPEG fmt', META_IMG_FMT_JPEG, Out4[0]);
  AssertEqualsInt('Probe JPEG dims W=640', 640, Out4[1]);
  AssertEqualsInt('Probe JPEG dims H=480', 480, Out4[2]);

  FillChar(Png[0], SizeOf(Png), 0);
  Png[0] := $89; Png[1] := $50; Png[2] := $4E; Png[3] := $47; Png[4] := $0D; Png[5] := $0A; Png[6] := $1A; Png[7] := $0A;
  Png[12] := Ord('I'); Png[13] := Ord('H'); Png[14] := Ord('D'); Png[15] := Ord('R');
  Png[18] := $04; Png[19] := $B0;
  Png[22] := $06; Png[23] := $40;
  AssertEqualsInt('Reject truncated 28B PNG header', 0, meta_pascal_probe_image_buffer(@Png[0], 28, @Out4[0]));
  AssertEqualsInt('Probe valid 33B PNG header', 1, meta_pascal_probe_image_buffer(@Png[0], 33, @Out4[0]));
  AssertEqualsInt('Probe PNG fmt', META_IMG_FMT_PNG, Out4[0]);
  AssertEqualsInt('Probe PNG W=1200', 1200, Out4[1]);
  AssertEqualsInt('Probe PNG H=1600', 1600, Out4[2]);

  FillChar(Gif[0], SizeOf(Gif), 0);
  Gif[0] := Ord('G'); Gif[1] := Ord('I'); Gif[2] := Ord('F'); Gif[3] := Ord('8'); Gif[4] := Ord('9'); Gif[5] := Ord('a');
  Gif[6] := $20; Gif[7] := $03; Gif[8] := $58; Gif[9] := $02;
  AssertEqualsInt('Reject truncated 10B GIF header', 0, meta_pascal_probe_image_buffer(@Gif[0], 10, @Out4[0]));
  AssertEqualsInt('Probe valid 13B GIF header', 1, meta_pascal_probe_image_buffer(@Gif[0], 13, @Out4[0]));
  AssertEqualsInt('Probe GIF fmt', META_IMG_FMT_GIF, Out4[0]);
  AssertEqualsInt('Probe GIF W=800', 800, Out4[1]);
  AssertEqualsInt('Probe GIF H=600', 600, Out4[2]);

  FillChar(Webp[0], SizeOf(Webp), 0);
  Webp[0] := Ord('R'); Webp[1] := Ord('I'); Webp[2] := Ord('F'); Webp[3] := Ord('F');
  Webp[8] := Ord('W'); Webp[9] := Ord('E'); Webp[10] := Ord('B'); Webp[11] := Ord('P');
  Webp[12] := Ord('V'); Webp[13] := Ord('P'); Webp[14] := Ord('8'); Webp[15] := Ord('X');
  Webp[20] := $12;
  Webp[24] := $8F; Webp[25] := $02; Webp[26] := 0;
  Webp[27] := $EF; Webp[28] := $03; Webp[29] := 0;
  AssertEqualsInt('Probe WebP VP8X', 1, meta_pascal_probe_image_buffer(@Webp[0], 30, @Out4[0]));
  AssertEqualsInt('Probe WebP fmt', META_IMG_FMT_WEBP, Out4[0]);
  AssertEqualsInt('Probe WebP W=656', 656, Out4[1]);
  AssertEqualsInt('Probe WebP H=1008', 1008, Out4[2]);
  AssertTrue('Probe WebP ANIMATED+ALPHA flags', (Out4[3] and (META_IMG_FLAG_ANIMATED or META_IMG_FLAG_HAS_ALPHA)) = (META_IMG_FLAG_ANIMATED or META_IMG_FLAG_HAS_ALPHA));

  Jpg[0] := 1;
  AssertEqualsInt('Reject invalid buffer', 0, meta_pascal_probe_image_buffer(@Jpg[0], 16, @Out4[0]));

  FillChar(Jpg[0], SizeOf(Jpg), 0);
  Jpg[0] := $FF; Jpg[1] := $D8;
  Jpg[2] := $FF; Jpg[3] := $FF; Jpg[4] := $FF; Jpg[5] := $FF; Jpg[6] := $C0;
  Jpg[7] := 0; Jpg[8] := 11; Jpg[9] := 8;
  Jpg[10] := 3; Jpg[11] := $20;
  Jpg[12] := 2; Jpg[13] := $58;
  AssertEqualsInt('Probe JPEG with multi-FF padding before SOF0', 1, meta_pascal_probe_image_buffer(@Jpg[0], 16, @Out4[0]));
  AssertEqualsInt('Probe padded JPEG W=600', 600, Out4[1]);
  AssertEqualsInt('Probe padded JPEG H=800', 800, Out4[2]);

  FillChar(Jpg[0], SizeOf(Jpg), 0);
  Jpg[0] := $FF; Jpg[1] := $D8; Jpg[2] := $FF; Jpg[3] := $C0; Jpg[4] := 0; Jpg[5] := 5;
  Jpg[6] := 8; Jpg[7] := 1; Jpg[8] := $E0; Jpg[9] := 2; Jpg[10] := $80;
  AssertEqualsInt('Reject malformed JPEG SOF0 with SegLen=5', 0, meta_pascal_probe_image_buffer(@Jpg[0], 16, @Out4[0]));
end;

procedure TestImageCropEngine;
var
  Buf: array of Byte;
  X, Y, W, H, Offset: LongInt;
  Out10: array[0..9] of LongInt;
begin
  W := 100;
  H := 120;
  SetLength(Buf, W * H * 4);
  for Y := 0 to H - 1 do
    for X := 0 to W - 1 do
    begin
      Offset := (Y * W + X) * 4;
      if (X >= 14) and (X <= 85) and (Y >= 16) and (Y <= 103) then
      begin
        Buf[Offset] := 20; Buf[Offset + 1] := 20; Buf[Offset + 2] := 20; Buf[Offset + 3] := 255;
      end
      else
      begin
        Buf[Offset] := 252; Buf[Offset + 1] := 252; Buf[Offset + 2] := 252; Buf[Offset + 3] := 255;
      end;
    end;
  AssertEqualsInt('Crop analyzer succeeds on white-bordered page', 1, meta_pascal_crop_analyze_rgba8888(@Buf[0], W, H, W * 4, META_PIXEL_FORMAT_RGBA_8888, META_ALPHA_PREMUL, @Out10[0]));
  AssertTrue('Crop left trimmed > 0', Out10[0] > 500);
  AssertTrue('Crop top trimmed > 0', Out10[1] > 500);
  AssertTrue('Crop right trimmed < 10000', Out10[2] < 9500);
  AssertTrue('Crop bottom trimmed < 10000', Out10[3] < 9500);
  AssertTrue('Crop CROPPED flag set', (Out10[6] and META_CROP_FLAG_CROPPED) <> 0);

  W := 200;
  H := 100;
  SetLength(Buf, W * H * 4);
  for Y := 0 to H - 1 do
    for X := 0 to W - 1 do
    begin
      Offset := (Y * W + X) * 4;
      if ((X >= 4) and (X <= 92)) or ((X >= 108) and (X <= 195)) then
      begin
        Buf[Offset] := 15; Buf[Offset + 1] := 15; Buf[Offset + 2] := 15; Buf[Offset + 3] := 255;
      end
      else
      begin
        Buf[Offset] := 254; Buf[Offset + 1] := 254; Buf[Offset + 2] := 254; Buf[Offset + 3] := 255;
      end;
    end;
  AssertEqualsInt('Crop analyzer succeeds on wide spread', 1, meta_pascal_crop_analyze_rgba8888(@Buf[0], W, H, W * 4, META_PIXEL_FORMAT_RGBA_8888, META_ALPHA_PREMUL, @Out10[0]));
  AssertTrue('Wide spread flag set', (Out10[6] and META_CROP_FLAG_WIDE_SPREAD) <> 0);
  AssertTrue('Clean gutter flag set', (Out10[6] and META_CROP_FLAG_CLEAN_GUTTER) <> 0);
  AssertTrue('Gutter center near middle', (Out10[4] > 4200) and (Out10[4] < 5800));
end;

procedure TestLz4AndPresetDictEngine;
var
  Sample, DictStr: AnsiString;
  Comp, Decomp: array of Byte;
  CompLen, DecompLen, Bound: LongInt;
begin
  DictStr := '{"id":1,"title":{"english":"","pretty":""},"pages":';
  Sample := '{"id":1,"title":{"english":"Sample Title","pretty":"Sample Title"},"pages":{"num_pages":32,"cover":"webp","items":["webp"]}}';
  Bound := meta_pascal_lz4_compress_bound(Length(Sample));
  AssertTrue('LZ4 bound > Input', Bound > Length(Sample));
  SetLength(Comp, Bound);
  SetLength(Decomp, Length(Sample));

  CompLen := meta_pascal_lz4_compress(@Sample[1], Length(Sample), @Comp[0], Bound, 0);
  AssertTrue('Raw LZ4 compress succeeds', CompLen > 0);
  DecompLen := meta_pascal_lz4_decompress(@Comp[0], CompLen, @Decomp[0], Length(Sample), 0);
  AssertEqualsInt('Raw LZ4 decompress exact length', Length(Sample), DecompLen);
  AssertTrue('Raw LZ4 roundtrip bytes exact', CompareByte(Sample[1], Decomp[0], Length(Sample)) = 0);

  AssertEqualsInt('LZ4 set preset dict', 1, meta_pascal_lz4_set_preset_dict(@DictStr[1], Length(DictStr)));
  CompLen := meta_pascal_lz4_compress(@Sample[1], Length(Sample), @Comp[0], Bound, 1);
  AssertTrue('Dict LZ4 compress succeeds', CompLen > 0);
  DecompLen := meta_pascal_lz4_decompress(@Comp[0], CompLen, @Decomp[0], Length(Sample), 1);
  AssertEqualsInt('Dict LZ4 decompress exact length', Length(Sample), DecompLen);
  AssertTrue('Dict LZ4 roundtrip bytes exact', CompareByte(Sample[1], Decomp[0], Length(Sample)) = 0);
  AssertEqualsInt('Dict LZ4 rejects mismatched dst_cap', -1, meta_pascal_lz4_decompress(@Comp[0], CompLen, @Decomp[0], Length(Sample) - 1, 1));
  AssertEqualsInt('LZ4 clear preset dict', 1, meta_pascal_lz4_set_preset_dict(nil, 0));
end;

procedure TestTagUtf8FoldingAndScoredSearch;
var
  Ids, Counts, Offsets: array[0..3] of LongInt;
  Types: array[0..3] of Byte;
  Names: AnsiString;
  Q: AnsiString;
  OutIds, OutScores: array[0..3] of LongInt;
  Found: LongInt;
begin
  Ids[0] := 10; Types[0] := 5; Counts[0] := 500; Offsets[0] := 0;
  Names := 'cafe';
  Offsets[1] := Length(Names);
  Ids[1] := 11; Types[1] := 5; Counts[1] := 1200;
  Names := Names + 'sole female';
  Offsets[2] := Length(Names);
  Found := meta_pascal_fuzzy_load(@Ids[0], @Types[0], @Counts[0], @Offsets[0], 2, @Names[1], Length(Names));
  AssertEqualsInt('Scored search loads 2 tags', 2, Found);

  Q := 'caf' + Chr($C3) + Chr($A9);
  Found := meta_pascal_fuzzy_search_with_scores(@Q[1], Length(Q), -1, 0, 10, @OutIds[0], @OutScores[0]);
  AssertEqualsInt('UTF-8 folded cafe finds tag #10', 1, Found);
  AssertEqualsInt('UTF-8 folded cafe exact tag id', 10, OutIds[0]);
  AssertTrue('Scored search returns positive score', OutScores[0] > 0);
  meta_pascal_fuzzy_clear;
end;

procedure TestSimilarityAndLibraryStats;
const
  FIELD_SLOTS = 8;
var
  Ids, Scores, Offsets: array of LongInt;
  Bytes: array of Byte;
  I, Offset, GIdx, FIdx: LongInt;
  S: AnsiString;
  Matrix: array[0..7, 0..7] of AnsiString;
  QOffsets: array[0..8] of LongInt;
  QBytes: array of Byte;
  SeriesOut, SimilarOut: array[0..7] of LongInt;
  SeriesCnt, SimilarCnt, Res: LongInt;
  StatsPtr: PByte;
  StatsLen: LongInt;
begin
  Matrix[0, 0] := 'Alpha Magic Academy Ch. 1'; Matrix[0, 1] := 'shindol'; Matrix[0, 2] := ''; Matrix[0, 3] := 'vocaloid'; Matrix[0, 4] := 'miku hatsune'; Matrix[0, 5] := 'doujinshi'; Matrix[0, 6] := 'english'; Matrix[0, 7] := 'glasses|sole female';
  Matrix[1, 0] := 'Alpha Magic Academy Ch. 2'; Matrix[1, 1] := 'shindol'; Matrix[1, 2] := ''; Matrix[1, 3] := 'vocaloid'; Matrix[1, 4] := 'miku hatsune'; Matrix[1, 5] := 'doujinshi'; Matrix[1, 6] := 'english'; Matrix[1, 7] := 'glasses|sole female';
  Matrix[2, 0] := 'Completely Different Story'; Matrix[2, 1] := 'shindol'; Matrix[2, 2] := ''; Matrix[2, 3] := 'vocaloid'; Matrix[2, 4] := 'hatsune miku'; Matrix[2, 5] := 'doujinshi'; Matrix[2, 6] := 'english'; Matrix[2, 7] := 'glasses|schoolgirl uniform';
  Matrix[3, 0] := 'Unrelated Sport Romance 1'; Matrix[3, 1] := 'otherone'; Matrix[3, 2] := 'grpA'; Matrix[3, 3] := 'sportz'; Matrix[3, 4] := 'charaA'; Matrix[3, 5] := 'manga'; Matrix[3, 6] := 'japanese'; Matrix[3, 7] := 'dark skin';
  Matrix[4, 0] := 'Unrelated Fantasy Quest 2'; Matrix[4, 1] := 'othertwo'; Matrix[4, 2] := 'grpB'; Matrix[4, 3] := 'fantasyx'; Matrix[4, 4] := 'charaB'; Matrix[4, 5] := 'manga'; Matrix[4, 6] := 'japanese'; Matrix[4, 7] := 'kemonomimi';
  Matrix[5, 0] := 'Unrelated Cyber Story 3'; Matrix[5, 1] := 'otherthree'; Matrix[5, 2] := 'grpC'; Matrix[5, 3] := 'cyberz'; Matrix[5, 4] := 'charaC'; Matrix[5, 5] := 'manga'; Matrix[5, 6] := 'chinese'; Matrix[5, 7] := 'mecha';
  Matrix[6, 0] := 'Unrelated Cooking Club 4'; Matrix[6, 1] := 'otherfour'; Matrix[6, 2] := 'grpD'; Matrix[6, 3] := 'cooking'; Matrix[6, 4] := 'charaD'; Matrix[6, 5] := 'manga'; Matrix[6, 6] := 'japanese'; Matrix[6, 7] := 'apron';
  Matrix[7, 0] := 'Unrelated Music Band 5'; Matrix[7, 1] := 'otherfive'; Matrix[7, 2] := 'grpE'; Matrix[7, 3] := 'bandx'; Matrix[7, 4] := 'charaE'; Matrix[7, 5] := 'manga'; Matrix[7, 6] := 'japanese'; Matrix[7, 7] := 'guitar';

  SetLength(Ids, 8);
  SetLength(Scores, 8);
  SetLength(Offsets, 8 * FIELD_SLOTS + 1);
  SetLength(Bytes, 4096);
  for GIdx := 0 to 7 do
  begin
    Ids[GIdx] := 101 + GIdx;
    Scores[GIdx] := 100 + GIdx * 50;
  end;
  Offset := 0;
  for GIdx := 0 to 7 do
    for FIdx := 0 to 7 do
    begin
      Offsets[GIdx * FIELD_SLOTS + FIdx] := Offset;
      S := Matrix[GIdx, FIdx];
      if Length(S) > 0 then
      begin
        Move(S[1], Bytes[Offset], Length(S));
        Inc(Offset, Length(S));
      end;
    end;
  Offsets[8 * FIELD_SLOTS] := Offset;

  AssertEqualsInt('Similarity load 8 galleries', 8, meta_pascal_gallery_load(0, @Ids[0], @Scores[0], @Offsets[0], 8, @Bytes[0], Offset));

  SetLength(QBytes, 512);
  Offset := 0;
  for FIdx := 0 to 7 do
  begin
    QOffsets[FIdx] := Offset;
    S := Matrix[0, FIdx];
    if Length(S) > 0 then
    begin
      Move(S[1], QBytes[Offset], Length(S));
      Inc(Offset, Length(S));
    end;
  end;
  QOffsets[8] := Offset;

  SeriesCnt := 0;
  SimilarCnt := 0;
  Res := meta_pascal_similarity_query(0, 101, @QBytes[0], Offset, @QOffsets[0], 8, @SeriesOut[0], @SeriesCnt, 8, @SimilarOut[0], @SimilarCnt);
  AssertEqualsInt('Similarity query succeeds', 1, Res);
  AssertEqualsInt('Series matches Ch. 2 (#102)', 1, SeriesCnt);
  AssertEqualsInt('Series first id is #102', 102, SeriesOut[0]);
  AssertTrue('Similar finds #103', (SimilarCnt >= 1) and (SimilarOut[0] = 103));

  StatsPtr := nil;
  StatsLen := 0;
  AssertEqualsInt('Library stats character histogram merges swapped names', 1, meta_pascal_library_stats_entity_top(0, META_GF_CHARACTER, 8, 1, @StatsPtr, @StatsLen));
  AssertTrue('Library stats returned non-empty wire payload', (StatsPtr <> nil) and (StatsLen >= 4));
  meta_pascal_library_stats_free(StatsPtr);
  meta_pascal_gallery_clear(0);
end;

begin
  WriteLn('=== Meta Pascal Host Unit Tests (FPC ', {$I %FPCVERSION%}, ' ', {$I %FPCTARGETCPU%}, '-', {$I %FPCTARGETOS%}, ') ===');
  TestPascalCapiV2Metadata;
  TestSha256NistVectorsAndThroughput;
  TestPowBitmaskAndHelpers;
  TestFzyAndRapidFuzzPrimitives;
  TestFuzzyRankingAndBenchmark;
  TestGalleryCorpusSearchAndBenchmark;
  TestLocalScannerHelpers;
  TestImageProbeEngine;
  TestImageCropEngine;
  TestLz4AndPresetDictEngine;
  TestTagUtf8FoldingAndScoredSearch;
  TestSimilarityAndLibraryStats;
  WriteLn('Ran ', TotalTests, ' checks, ', FailedTests, ' failed.');
  if FailedTests > 0 then
    Halt(1);
  WriteLn('ALL PASCAL CORE TESTS PASSED');
end.
