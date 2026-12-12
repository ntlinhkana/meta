library meta_pascal;

{$mode objfpc}{$H+}

uses
{$ifdef ANDROID}
  cthreads,
{$endif}
  jni_minimal;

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

exports
  JNI_OnLoad name 'JNI_OnLoad',
  Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo;

begin
end.
