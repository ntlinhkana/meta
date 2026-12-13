program test_meta_core;

{$mode objfpc}{$H+}

uses
  SysUtils, jni_minimal, meta_sha256, meta_pow, meta_fuzzy_tags, meta_pascal_capi;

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
  AssertTrue('Difficulty > 0 returns stub sentinel for fallback', MetaSolvePowChunk(@SampleChallenge[1], Length(SampleChallenge), 17, 0, 1024) = META_POW_NOT_IMPLEMENTED);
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

procedure TestFuzzyRankingAndBenchmark;
const
  BENCH_COUNT = 86411;
  SAMPLE_NAMES: array[0..17] of AnsiString = (
    'sole female',
    'sole male',
    'big breasts',
    'stockings',
    'schoolgirl uniform',
    'shibari',
    'touhou project',
    'glasses',
    'lalala',
    'female male',
    'female',
    'mikoto',
    'mikoto',
    'mikoto',
    'mikoto',
    'mikoto alpha',
    'mikoto beta',
    'kuro shiro'
  );
  SAMPLE_TYPES: array[0..17] of Byte = (
    4, 4, 4, 4, 4, 4, 3, 4,
    4, 4, 4,
    1, 6, 2, 4, 4, 4, 1
  );
  SAMPLE_COUNTS: array[0..17] of LongInt = (
    125000, 110000, 140000, 82000, 68000, 12000, 54000, 49000,
    5000, 1000, 50000,
    15, 20, 5000, 90000, 85000, 84000, 900
  );
  WORDS_A: array[0..15] of AnsiString = (
    'sakura', 'hikari', 'yume', 'kuro', 'shiro', 'akane', 'haruka', 'mitsuki',
    'ren', 'sora', 'kaede', 'minato', 'tsubasa', 'aoi', 'kanade', 'rin'
  );
  WORDS_B: array[0..15] of AnsiString = (
    'atelier', 'studio', 'project', 'works', 'circle', 'maid', 'uniform', 'ribbon',
    'witch', 'knight', 'shrine', 'summer', 'winter', 'dream', 'story', 'fantasy'
  );
var
  Ids, Counts, Offsets: array of LongInt;
  Types, NameBytes: array of Byte;
  OutIds: array[0..63] of LongInt;
  I, N, Offset, TotalBytes, Found, QIdx, IdxA, IdxB: LongInt;
  S, Q: AnsiString;
  T0, T1: QWord;
  AvgMs: Double;
  BenchQueries: array[0..5] of AnsiString;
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
  AssertTrue('Acronym sf finds sole female first', (Found >= 1) and (OutIds[0] = 100));

  Q := 'touhou';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), 3, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=3 finds touhou project', (Found = 1) and (OutIds[0] = 106));
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), 4, 0, 5, @OutIds[0]);
  AssertTrue('TypeFilter=4 excludes parody touhou project', Found = 0);

  Q := 'shibari';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 50000, 5, @OutIds[0]);
  AssertTrue('MinCount=50000 excludes shibari (12000)', Found = 0);

  Q := 'lallala';
  Found := meta_pascal_fuzzy_search(@Q[1], Length(Q), -1, 0, 5, @OutIds[0]);
  AssertTrue('Bug 1 regression: 1-insertion lallala matches lalala', IndexOfId(OutIds, Found, 108) >= 0);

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
    else
      S := WORDS_A[I and 15] + ' ' + WORDS_B[(I shr 4) and 15] + ' ' + IntToStr(I);
    if Offset + Length(S) > Length(NameBytes) then
      SetLength(NameBytes, Length(NameBytes) * 2);
    Move(S[1], NameBytes[Offset], Length(S));
    Inc(Offset, Length(S));
  end;
  Offsets[BENCH_COUNT] := Offset;

  T0 := GetTickCount64;
  AssertTrue('Load 86,411 varied tags', MetaFuzzyLoad(@Ids[0], @Types[0], @Counts[0], @Offsets[0], BENCH_COUNT, @NameBytes[0], Offset) = BENCH_COUNT);
  T1 := GetTickCount64;
  WriteLn('Loaded ', BENCH_COUNT, ' varied tags in ', (T1 - T0), ' ms');

  BenchQueries[0] := 'sole female';
  BenchQueries[1] := 'stockngs';
  BenchQueries[2] := 'touhou';
  BenchQueries[3] := 'schoolgg';
  BenchQueries[4] := 'hikari witch';
  BenchQueries[5] := 'witch hikari';

  T0 := GetTickCount64;
  for QIdx := 0 to 23 do
  begin
    Q := BenchQueries[QIdx mod 6];
    Found := MetaFuzzySearch(@Q[1], Length(Q), -1, 0, 36, @OutIds[0]);
    AssertTrue('86k realistic benchmark query returns hit', Found > 0);
  end;
  T1 := GetTickCount64;
  AvgMs := (T1 - T0) / 24.0;
  WriteLn('86,411-tag varied fuzzy search avg latency: ', FormatFloat('0.00', AvgMs), ' ms/query');
  AssertTrue('86,411-tag varied fuzzy search < 25 ms/query on host', AvgMs < 25.0);

  meta_pascal_fuzzy_clear();
  AssertTrue('C-ABI clear resets tag count to 0', meta_pascal_fuzzy_count() = 0);
end;

begin
  WriteLn('=== Meta Pascal Host Unit Tests (FPC ', {$I %FPCVERSION%}, ' ', {$I %FPCTARGETCPU%}, '-', {$I %FPCTARGETOS%}, ') ===');
  TestJniTableLayout;
  TestSha256NistVectorsAndThroughput;
  TestPowBitmaskAndHelpers;
  TestFuzzyRankingAndBenchmark;
  WriteLn('Ran ', TotalTests, ' checks, ', FailedTests, ' failed.');
  if FailedTests > 0 then
    Halt(1);
  WriteLn('ALL PASCAL CORE TESTS PASSED');
end.
