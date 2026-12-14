program test_meta_core;

{$mode objfpc}{$H+}

uses
  SysUtils, jni_minimal, meta_sha256, meta_pow, meta_fuzzy_core, meta_fuzzy_tags, meta_fuzzy_galleries;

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

procedure TestJniTableLayout;
begin
  AssertTrue('JNI_VERSION_1_6 constant', JNI_VERSION_1_6 = $00010006);
  AssertTrue('JNINativeInterface has 233 slots', SizeOf(TJNINativeInterface) = 233 * SizeOf(Pointer));
  AssertTrue('NewStringUTF slot index', JNI_SLOT_NEW_STRING_UTF = 167);
  AssertTrue('GetArrayLength slot index', JNI_SLOT_GET_ARRAY_LENGTH = 171);
  AssertTrue('NewByteArray slot index', JNI_SLOT_NEW_BYTE_ARRAY = 176);
  AssertTrue('NewIntArray slot index', JNI_SLOT_NEW_INT_ARRAY = 179);
  AssertTrue('GetByteArrayRegion slot index', JNI_SLOT_GET_BYTE_ARRAY_REGION = 200);
  AssertTrue('GetIntArrayRegion slot index', JNI_SLOT_GET_INT_ARRAY_REGION = 203);
  AssertTrue('SetByteArrayRegion slot index', JNI_SLOT_SET_BYTE_ARRAY_REGION = 208);
  AssertTrue('SetIntArrayRegion slot index', JNI_SLOT_SET_INT_ARRAY_REGION = 211);
  AssertTrue('Null Env safety on NewStringUTF', JniNewStringUTF(nil, 'meta') = nil);
  AssertTrue('Null Env safety on GetArrayLength', JniGetArrayLength(nil, nil) = 0);
end;

procedure TestSha256NistVectors;
var
  Ctx: TSha256Context;
  Digest: TSha256Digest;
  BlockA: array[0..999] of Byte;
  I: LongInt;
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
  AssertTrue('Difficulty > 0 returns stub sentinel for fallback', MetaSolvePowChunk(@SampleChallenge[1], Length(SampleChallenge), 17, 0, 1024) = META_POW_NOT_IMPLEMENTED);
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
  SAMPLE_NAMES: array[0..16] of AnsiString = (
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
    'full color',
    'face',
    'safe',
    'shindol',
    'blue archive',
    'loli',
    'witch hat'
  );
  SAMPLE_TYPES: array[0..16] of Byte = (
    4, 4, 4, 4, 4, 4, 3, 4, 4, 4, 4, 4, 4, 1, 3, 4, 4
  );
  SAMPLE_COUNTS: array[0..16] of LongInt = (
    125000, 110000, 140000, 82000, 68000, 12000, 54000, 49000, 31000, 15000,
    95000, 200000, 200000, 2500, 18000, 160000, 4200
  );
  REALISTIC_WORDS: array[0..15] of AnsiString = (
    'sole', 'female', 'male', 'big', 'breasts', 'stockings', 'schoolgirl', 'uniform',
    'glasses', 'maid', 'dark', 'skin', 'anal', 'lingerie', 'catgirl', 'ears'
  );
var
  Ids, Counts, Offsets: array of LongInt;
  Types, NameBytes: array of Byte;
  OutIds: array[0..63] of LongInt;
  I, N, Offset, TotalBytes, Found, QIdx: LongInt;
  S, Q: AnsiString;
  T0, T1: QWord;
  AvgMs: Double;
  BenchQueries: array[0..4] of AnsiString;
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

  AssertTrue('Load small sample index', MetaFuzzyLoad(@Ids[0], @Types[0], @Counts[0], @Offsets[0], N, @NameBytes[0], TotalBytes) = N);
  AssertTrue('Loaded count matches', MetaFuzzyCount = N);

  Q := 'stockings';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Exact match finds stockings first', (Found >= 1) and (OutIds[0] = 103));

  Q := 'stockngs';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Typo 1-deletion finds stockings', (Found >= 1) and (OutIds[0] = 103));

  Q := 'sole femlae';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Typo 1-transposition finds sole female', (Found >= 1) and (OutIds[0] = 100));

  Q := 'sf';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Acronym sf ranks sole female ahead of higher-count safe', (Found >= 1) and (OutIds[0] = 100));

  Q := 'fc';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Acronym fc ranks full color ahead of higher-count face', (Found >= 1) and (OutIds[0] = 110));

  Q := 'shindlo';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Transposition shindlo finds shindol first', (Found >= 1) and (OutIds[0] = 113));

  Q := 'color full';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Swapped tokens color full finds full color first', (Found >= 1) and (OutIds[0] = 110));

  Q := 'female sole';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Swapped tokens female sole finds sole female first', (Found >= 1) and (OutIds[0] = 100));

  Q := 'full collor';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Extra letter full collor finds full color first', (Found >= 1) and (OutIds[0] = 110));

  Q := 'archve';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Token typo archve finds blue archive', (Found >= 1) and (OutIds[0] = 114));

  SwappedQ := 'hatsune miku';
  AssertTrue('Prepare swapped character query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := 'miku hatsune';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  CandStr := 'miku hatsune cosplay album';
  S2 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  AssertTrue('Exact swapped character name outranks longer extra-word tag', (S1 > 710000) and (S1 > S2));

  SwappedQ := 'miku hatsun';
  AssertTrue('Prepare swapped character typo query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := 'hatsune miku';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  AssertTrue('Swapped name with 1 typo still hits high token-set tier', S1 > 690000);

  SwappedQ := 'takahashi rumiko';
  AssertTrue('Prepare swapped artist query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := 'rumiko takahashi';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_SHORT_TAG, 0);
  AssertTrue('Swapped artist name scores in exact token-set tier', S1 >= 713500);

  SwappedQ := 'witchhat ateler';
  AssertTrue('Prepare merged multi-word typo query', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := '[artist] witch hat atelier side story';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_LONG_GALLERY, 0);
  AssertTrue('Merged multi-word typo witchhat ateler matches long title via partial_ratio', S1 >= 460000);

  SwappedQ := 'bluearchive';
  AssertTrue('Prepare merged compound query bluearchive', MetaFuzzyPrepareQuery(@SwappedQ[1], Length(SwappedQ), PQCore));
  CandStr := '[circle] blue archive sensei anthology';
  S1 := MetaHybridScoreCandidate(PQCore, @CandStr[1], Length(CandStr), @CandStr[1], META_PROFILE_LONG_GALLERY, 0);
  AssertTrue('Merged query bluearchive matches long title', S1 >= 460000);

  Long45 := 't01 t02 t03 t04 t05 t06 t07 t08 t09 t10 t11 t12 t13 t14 t15 t16 ' +
            't17 t18 t19 t20 t21 t22 t23 t24 t25 t26 t27 t28 t29 t30 t31 t32 ' +
            't33 t34 t35 t36 t37 t38 t39 doujinshi t41 t42 t43 t44 full color';
  QTok40 := 'doujinshi color';
  AssertTrue('Prepare >32-token query', MetaFuzzyPrepareQuery(@QTok40[1], Length(QTok40), PQCore));
  S1 := MetaHybridScoreCandidate(PQCore, @Long45[1], Length(Long45), @Long45[1], META_PROFILE_LONG_GALLERY, 0);
  AssertTrue('Token #40+ inside 45-token candidate is matched cleanly', S1 >= 650000);

  Q := 'touhou';
  Found := MetaFuzzySearch(@Q[1], Length(Q), 3, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=3 finds touhou project', (Found = 1) and (OutIds[0] = 106));
  Found := MetaFuzzySearch(@Q[1], Length(Q), 4, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=4 excludes parody touhou project', Found = 0);

  Q := 'shibari';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 50000, 5, @OutIds[0]);
  AssertTrue('MinCount=50000 excludes shibari (12000)', Found = 0);

  Q := 'olita';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Deletion with leading char swap finds lolita', (Found >= 1) and (OutIds[0] = 108));

  Q := 'male';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Word-boundary match finds sole male / female male', (Found >= 2) and ((OutIds[0] = 101) or (OutIds[1] = 109)));

  Q := 'schoolgg';
  Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Extra-keystroke prefix typo finds schoolgirl uniform', (Found >= 1) and (OutIds[0] = 104));

  SetLength(Ids, BENCH_COUNT);
  SetLength(Types, BENCH_COUNT);
  SetLength(Counts, BENCH_COUNT);
  SetLength(Offsets, BENCH_COUNT + 1);
  SetLength(NameBytes, BENCH_COUNT * 28);
  Offset := 0;
  for I := 0 to BENCH_COUNT - 1 do
  begin
    Ids[I] := I + 1;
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
      S := 'tag_80000_meta'
    else
      S := REALISTIC_WORDS[I and 15] + ' ' + REALISTIC_WORDS[(I shr 4) and 15] + ' ' + IntToStr(I mod 97);
    if Offset + Length(S) > Length(NameBytes) then
      SetLength(NameBytes, Length(NameBytes) * 2);
    Move(S[1], NameBytes[Offset], Length(S));
    Inc(Offset, Length(S));
  end;
  Offsets[BENCH_COUNT] := Offset;

  T0 := GetTickCount64;
  AssertTrue('Load 86,411 tags', MetaFuzzyLoad(@Ids[0], @Types[0], @Counts[0], @Offsets[0], BENCH_COUNT, @NameBytes[0], Offset) = BENCH_COUNT);
  T1 := GetTickCount64;
  WriteLn('Loaded ', BENCH_COUNT, ' tags in ', (T1 - T0), ' ms');

  BenchQueries[0] := 'loli';
  BenchQueries[1] := 'fc';
  BenchQueries[2] := 'shindlo';
  BenchQueries[3] := 'color full';
  BenchQueries[4] := 'full collor';

  for QIdx := 0 to 4 do
  begin
    Q := BenchQueries[QIdx];
    Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 36, @OutIds[0]);
    AssertTrue('86k worst-case query finds hit: ' + Q, Found > 0);
  end;

  T0 := GetTickCount64;
  for QIdx := 0 to 49 do
  begin
    Q := BenchQueries[QIdx mod 5];
    Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 36, @OutIds[0]);
    if Found <= 0 then
      AssertTrue('86k benchmark hit', False);
  end;
  T1 := GetTickCount64;
  AvgMs := (T1 - T0) / 50.0;
  WriteLn('86,411-tag hybrid fzy+RapidFuzz avg latency (loli/fc/shindlo/color full/full collor): ', FormatFloat('0.00', AvgMs), ' ms/query');
  AssertTrue('86,411-tag hybrid search < 3.0 ms/query on host', AvgMs < 3.0);

  MetaFuzzyClear;
  AssertTrue('Clear resets tag count to 0', MetaFuzzyCount = 0);
end;

procedure TestGalleryCorpusSearchAndBenchmark;
const
  GALLERY_BENCH_COUNT = 1200;
  SAMPLE_TITLES: array[0..5] of AnsiString = (
    '[Shindol] Metamorphosis Emergence [English] [Digital] | shindol | sole female | story arc | #177013',
    '(C98) [Studio Alpha (Kana)] Blue Archive Sensei After School [English] | blue archive | full color | #412345',
    '(C101) [Circle Beta] Re:Zero Rem Maid Service [English] | re zero | rem | maid | #501234',
    '[Author Gamma] Witch Hat Atelier Anthology [Japanese] | witch hat | fantasy | #602211',
    '(Comiket 99) [Artist Delta] Touhou Project Marisa Magic Lesson | touhou project | glasses | #334455',
    '[Creator Epsilon] Full Color Summer Beach Story [Chinese] | full color | swimsuit | #691551'
  );
  SAMPLE_IDS: array[0..5] of LongInt = (
    177013, 412345, 501234, 602211, 334455, 691551
  );
var
  Ids, Scores, Offsets: array of LongInt;
  Bytes: array of Byte;
  OutIds: array[0..63] of LongInt;
  I, Offset, Found, QIdx: LongInt;
  S, Q: AnsiString;
  T0, T1: QWord;
  AvgMs: Double;
  BenchQ: array[0..4] of AnsiString;
begin
  SetLength(Ids, GALLERY_BENCH_COUNT);
  SetLength(Scores, GALLERY_BENCH_COUNT);
  SetLength(Offsets, GALLERY_BENCH_COUNT + 1);
  SetLength(Bytes, GALLERY_BENCH_COUNT * 140);
  Offset := 0;

  for I := 0 to GALLERY_BENCH_COUNT - 1 do
  begin
    Offsets[I] := Offset;
    if I < Length(SAMPLE_TITLES) then
    begin
      Ids[I] := SAMPLE_IDS[I];
      Scores[I] := 5000 - I * 10;
      S := SAMPLE_TITLES[I];
    end
    else
    begin
      Ids[I] := 800000 + I;
      Scores[I] := 1000 - (I mod 500);
      S := '(C' + IntToStr(80 + (I mod 25)) + ') [Group' + IntToStr(I mod 40) + ' (Artist' + IntToStr(I mod 90) +
           ')] Long Doujin Title Volume ' + IntToStr(I) + ' [English] [Digital] | parody' + IntToStr(I mod 30) +
           ' | sole female | stockings | #' + IntToStr(800000 + I);
    end;
    if Offset + Length(S) > Length(Bytes) then
      SetLength(Bytes, Length(Bytes) * 2);
    Move(S[1], Bytes[Offset], Length(S));
    Inc(Offset, Length(S));
  end;
  Offsets[GALLERY_BENCH_COUNT] := Offset;

  AssertTrue('Load 1200 galleries into corpus 0', MetaGalleryLoadCorpus(0, @Ids[0], @Scores[0], @Offsets[0], GALLERY_BENCH_COUNT, @Bytes[0], Offset) = GALLERY_BENCH_COUNT);
  AssertEqualsInt('Corpus 0 count', GALLERY_BENCH_COUNT, MetaGalleryCorpusCount(0));
  AssertEqualsInt('Independent corpus 1 still empty', 0, MetaGalleryCorpusCount(1));

  Q := 'shindlo metamorposis';
  Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Gallery typo query shindlo metamorposis finds #177013 first', (Found >= 1) and (OutIds[0] = 177013));

  Q := 'rem re zro';
  Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Swapped + typo query rem re zro finds #501234 first', (Found >= 1) and (OutIds[0] = 501234));

  Q := 'color full english kana';
  Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Out-of-order multi-token finds Blue Archive #412345 first', (Found >= 1) and (OutIds[0] = 412345));

  Q := '#691551';
  Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Exact #ID query finds #691551 first', (Found >= 1) and (OutIds[0] = 691551));

  Q := 'ba';
  Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 10, @OutIds[0]);
  AssertTrue('Acronym ba matches gallery corpus', Found >= 1);

  BenchQ[0] := 'shindlo metamorposis';
  BenchQ[1] := 'rem re zro';
  BenchQ[2] := 'blue archive';
  BenchQ[3] := 'witch hat';
  BenchQ[4] := 'color full english';

  T0 := GetTickCount64;
  for QIdx := 0 to 49 do
  begin
    Q := BenchQ[QIdx mod 5];
    Found := MetaGallerySearchCorpus(0, @Q[1], Length(Q), 36, @OutIds[0]);
    if Found <= 0 then
      AssertTrue('Gallery benchmark returns hit', False);
  end;
  T1 := GetTickCount64;
  AvgMs := (T1 - T0) / 50.0;
  WriteLn('1,200-gallery hybrid fzy+RapidFuzz avg latency: ', FormatFloat('0.00', AvgMs), ' ms/query');
  AssertTrue('1,200-gallery search < 2.0 ms/query on host', AvgMs < 2.0);

  MetaGalleryClearAll;
  AssertEqualsInt('ClearAll resets corpus 0', 0, MetaGalleryCorpusCount(0));
end;

begin
  WriteLn('=== Meta Pascal Host Unit Tests (FPC ', {$I %FPCVERSION%}, ' ', {$I %FPCTARGETCPU%}, '-', {$I %FPCTARGETOS%}, ') ===');
  TestJniTableLayout;
  TestSha256NistVectors;
  TestPowBitmaskAndHelpers;
  TestFzyAndRapidFuzzPrimitives;
  TestFuzzyRankingAndBenchmark;
  TestGalleryCorpusSearchAndBenchmark;
  WriteLn('Ran ', TotalTests, ' checks, ', FailedTests, ' failed.');
  if FailedTests > 0 then
    Halt(1);
  WriteLn('ALL PASCAL CORE TESTS PASSED');
end.
