unit android_bitmap;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

uses
  jni_minimal;

const
  ANDROID_BITMAP_RESULT_SUCCESS = 0;
  ANDROID_BITMAP_RESULT_BAD_PARAMETER = -1;
  ANDROID_BITMAP_RESULT_JNI_EXCEPTION = -2;
  ANDROID_BITMAP_RESULT_ALLOCATION_FAILED = -3;

  ANDROID_BITMAP_FORMAT_NONE = 0;
  ANDROID_BITMAP_FORMAT_RGBA_8888 = 1;
  ANDROID_BITMAP_FORMAT_RGB_565 = 4;
  ANDROID_BITMAP_FORMAT_RGBA_4444 = 7;
  ANDROID_BITMAP_FORMAT_A_8 = 8;
  ANDROID_BITMAP_FORMAT_RGBA_F16 = 9;
  ANDROID_BITMAP_FORMAT_RGBA_1010102 = 10;

  ANDROID_BITMAP_FLAGS_ALPHA_PREMUL = 0;
  ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE = 1;
  ANDROID_BITMAP_FLAGS_ALPHA_UNPREMUL = 2;
  ANDROID_BITMAP_FLAGS_ALPHA_MASK = 3;
  ANDROID_BITMAP_FLAGS_IS_HARDWARE = LongWord($80000000);

  META_ANDROID_BITMAP_INFO_SIZE = 20;

type
  PAndroidBitmapInfo = ^TAndroidBitmapInfo;
  TAndroidBitmapInfo = record
    width: LongWord;
    height: LongWord;
    stride: LongWord;
    format: LongInt;
    flags: LongWord;
  end;

function MetaBitmapGetInfo(
  Env: PJNIEnv;
  JBitmap: jobject;
  out Info: TAndroidBitmapInfo
): LongInt;

function MetaBitmapLockPixels(
  Env: PJNIEnv;
  JBitmap: jobject;
  out AddrPtr: Pointer
): LongInt;

function MetaBitmapUnlockPixels(
  Env: PJNIEnv;
  JBitmap: jobject
): LongInt;

implementation

{$ifdef ANDROID}
function AndroidBitmap_getInfo(
  Env: PJNIEnv;
  JBitmap: jobject;
  Info: PAndroidBitmapInfo
): LongInt; cdecl; external 'jnigraphics' name 'AndroidBitmap_getInfo';

function AndroidBitmap_lockPixels(
  Env: PJNIEnv;
  JBitmap: jobject;
  out AddrPtr: Pointer
): LongInt; cdecl; external 'jnigraphics' name 'AndroidBitmap_lockPixels';

function AndroidBitmap_unlockPixels(
  Env: PJNIEnv;
  JBitmap: jobject
): LongInt; cdecl; external 'jnigraphics' name 'AndroidBitmap_unlockPixels';
{$endif}

function MetaBitmapGetInfo(
  Env: PJNIEnv;
  JBitmap: jobject;
  out Info: TAndroidBitmapInfo
): LongInt;
begin
  Info.width := 0;
  Info.height := 0;
  Info.stride := 0;
  Info.format := ANDROID_BITMAP_FORMAT_NONE;
  Info.flags := 0;
  if (Env = nil) or (JBitmap = nil) then
    Exit(ANDROID_BITMAP_RESULT_BAD_PARAMETER);
{$ifdef ANDROID}
  Result := AndroidBitmap_getInfo(Env, JBitmap, @Info);
{$else}
  Result := ANDROID_BITMAP_RESULT_BAD_PARAMETER;
{$endif}
end;

function MetaBitmapLockPixels(
  Env: PJNIEnv;
  JBitmap: jobject;
  out AddrPtr: Pointer
): LongInt;
begin
  AddrPtr := nil;
  if (Env = nil) or (JBitmap = nil) then
    Exit(ANDROID_BITMAP_RESULT_BAD_PARAMETER);
{$ifdef ANDROID}
  Result := AndroidBitmap_lockPixels(Env, JBitmap, AddrPtr);
{$else}
  Result := ANDROID_BITMAP_RESULT_BAD_PARAMETER;
{$endif}
end;

function MetaBitmapUnlockPixels(
  Env: PJNIEnv;
  JBitmap: jobject
): LongInt;
begin
  if (Env = nil) or (JBitmap = nil) then
    Exit(ANDROID_BITMAP_RESULT_BAD_PARAMETER);
{$ifdef ANDROID}
  Result := AndroidBitmap_unlockPixels(Env, JBitmap);
{$else}
  Result := ANDROID_BITMAP_RESULT_BAD_PARAMETER;
{$endif}
end;

end.
