library meta_pascal;

{$mode objfpc}{$H+}

uses
{$ifdef ANDROID}
  cthreads,
{$endif}
  jni_minimal,
  meta_sha256,
  meta_pow;

const
{$ifdef CPUAARCH64}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (aarch64-android, ABI v1, 16KB-aligned)';
{$else}
  {$ifdef CPUARM}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (arm-android, ABI v1, ARMv7-VFPv3)';
  {$else}
  META_PASCAL_ENGINE_INFO: PAnsiChar =
    'FPC ' + {$I %FPCVERSION%} + ' (' + {$I %FPCTARGETCPU%} + '-' + {$I %FPCTARGETOS%} + ', ABI v1)';
  {$endif}
{$endif}

function JNI_OnLoad(VM: PJavaVM; Reserved: Pointer): jint; cdecl;
begin
  if (VM = nil) and (Reserved = nil) then
    Exit(JNI_VERSION_1_6);
  Result := JNI_VERSION_1_6;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo(
  Env: PJNIEnv;
  Obj: jobject
): jstring; cdecl;
begin
  if Obj = nil then
    Exit(JniNewStringUTF(Env, META_PASCAL_ENGINE_INFO));
  Result := JniNewStringUTF(Env, META_PASCAL_ENGINE_INFO);
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256(
  Env: PJNIEnv;
  Obj: jobject;
  Input: jbyteArray
): jbyteArray; cdecl;
var
  Ctx: TSha256Context;
  Digest: TSha256Digest;
  Chunk: array[0..4095] of Byte;
  TotalLen, Offset, ChunkLen: jsize;
  OutArr: jbyteArray;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(nil);
  Sha256Init(Ctx);
  if Input <> nil then
  begin
    TotalLen := JniGetArrayLength(Env, Input);
    Offset := 0;
    while Offset < TotalLen do
    begin
      ChunkLen := TotalLen - Offset;
      if ChunkLen > SizeOf(Chunk) then
        ChunkLen := SizeOf(Chunk);
      JniGetByteArrayRegion(Env, Input, Offset, ChunkLen, @Chunk[0]);
      Sha256Update(Ctx, @Chunk[0], ChunkLen);
      Inc(Offset, ChunkLen);
    end;
  end;
  Sha256Final(Ctx, Digest);
  OutArr := JniNewByteArray(Env, 32);
  if OutArr <> nil then
    JniSetByteArrayRegion(Env, OutArr, 0, 32, @Digest[0]);
  Result := OutArr;
end;

function Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk(
  Env: PJNIEnv;
  Obj: jobject;
  ChallengeUtf8: jbyteArray;
  Difficulty: jint;
  StartNonce: jlong;
  MaxIterations: jint
): jlong; cdecl;
var
  ChallengeBuf: array[0..511] of Byte;
  ChallengeLen: jsize;
begin
  if (Env = nil) or (Obj = nil) then
    Exit(META_POW_NOT_IMPLEMENTED);
  if Difficulty <= 0 then
    Exit(0);
  if ChallengeUtf8 = nil then
    Exit(META_POW_NOT_IMPLEMENTED);
  ChallengeLen := JniGetArrayLength(Env, ChallengeUtf8);
  if (ChallengeLen <= 0) or (ChallengeLen > SizeOf(ChallengeBuf)) then
    Exit(META_POW_NOT_IMPLEMENTED);
  JniGetByteArrayRegion(Env, ChallengeUtf8, 0, ChallengeLen, @ChallengeBuf[0]);
  Result := MetaSolvePowChunk(@ChallengeBuf[0], ChallengeLen, Difficulty, StartNonce, MaxIterations);
end;

exports
  JNI_OnLoad name 'JNI_OnLoad',
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256,
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk;

begin
end.
