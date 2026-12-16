unit jni_minimal;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

uses
  ctypes;

const
  JNI_VERSION_1_6 = $00010006;
  JNI_OK = 0;
  JNI_FALSE = 0;
  JNI_TRUE = 1;
  JNI_ABORT = 2;

  JNI_SLOT_GET_VERSION = 4;
  JNI_SLOT_NEW_STRING_UTF = 167;
  JNI_SLOT_GET_ARRAY_LENGTH = 171;
  JNI_SLOT_NEW_BYTE_ARRAY = 176;
  JNI_SLOT_NEW_INT_ARRAY = 179;
  JNI_SLOT_GET_BYTE_ARRAY_REGION = 200;
  JNI_SLOT_GET_INT_ARRAY_REGION = 203;
  JNI_SLOT_SET_BYTE_ARRAY_REGION = 208;
  JNI_SLOT_SET_INT_ARRAY_REGION = 211;

type
  jboolean = Byte;
  jbyte = ShortInt;
  jint = cint32;
  jlong = cint64;
  jsize = jint;

  jobject = Pointer;
  jclass = jobject;
  jstring = jobject;
  jarray = jobject;
  jbyteArray = jarray;
  jintArray = jarray;

  PJavaVM = Pointer;
  PJNIEnv = ^TJNIEnv;
  TJNINativeInterface = array[0..232] of Pointer;
  PJNINativeInterface = ^TJNINativeInterface;
  TJNIEnv = PJNINativeInterface;

  TNewStringUTF = function(Env: PJNIEnv; const Bytes: PAnsiChar): jstring; cdecl;
  TGetArrayLength = function(Env: PJNIEnv; Arr: jarray): jsize; cdecl;
  TNewByteArray = function(Env: PJNIEnv; Len: jsize): jbyteArray; cdecl;
  TNewIntArray = function(Env: PJNIEnv; Len: jsize): jintArray; cdecl;
  TGetByteArrayRegion = procedure(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; Buf: Pointer); cdecl;
  TGetIntArrayRegion = procedure(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; Buf: Pointer); cdecl;
  TSetByteArrayRegion = procedure(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; const Buf: Pointer); cdecl;
  TSetIntArrayRegion = procedure(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; const Buf: Pointer); cdecl;

function JniNewStringUTF(Env: PJNIEnv; const Bytes: PAnsiChar): jstring; inline;
function JniGetArrayLength(Env: PJNIEnv; Arr: jarray): jsize; inline;
function JniNewByteArray(Env: PJNIEnv; Len: jsize): jbyteArray; inline;
function JniNewIntArray(Env: PJNIEnv; Len: jsize): jintArray; inline;
procedure JniGetByteArrayRegion(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; Buf: Pointer); inline;
procedure JniGetIntArrayRegion(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; Buf: Pointer); inline;
procedure JniSetByteArrayRegion(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; const Buf: Pointer); inline;
procedure JniSetIntArrayRegion(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; const Buf: Pointer); inline;

implementation

function JniNewStringUTF(Env: PJNIEnv; const Bytes: PAnsiChar): jstring; inline;
var
  Fn: TNewStringUTF;
begin
  if (Env = nil) or (Env^ = nil) then
    Exit(nil);
  Fn := TNewStringUTF(Env^^[JNI_SLOT_NEW_STRING_UTF]);
  Result := Fn(Env, Bytes);
end;

function JniGetArrayLength(Env: PJNIEnv; Arr: jarray): jsize; inline;
var
  Fn: TGetArrayLength;
begin
  if (Env = nil) or (Env^ = nil) or (Arr = nil) then
    Exit(0);
  Fn := TGetArrayLength(Env^^[JNI_SLOT_GET_ARRAY_LENGTH]);
  Result := Fn(Env, Arr);
end;

function JniNewByteArray(Env: PJNIEnv; Len: jsize): jbyteArray; inline;
var
  Fn: TNewByteArray;
begin
  if (Env = nil) or (Env^ = nil) or (Len < 0) then
    Exit(nil);
  Fn := TNewByteArray(Env^^[JNI_SLOT_NEW_BYTE_ARRAY]);
  Result := Fn(Env, Len);
end;

function JniNewIntArray(Env: PJNIEnv; Len: jsize): jintArray; inline;
var
  Fn: TNewIntArray;
begin
  if (Env = nil) or (Env^ = nil) or (Len < 0) then
    Exit(nil);
  Fn := TNewIntArray(Env^^[JNI_SLOT_NEW_INT_ARRAY]);
  Result := Fn(Env, Len);
end;

procedure JniGetByteArrayRegion(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; Buf: Pointer); inline;
var
  Fn: TGetByteArrayRegion;
begin
  if (Env = nil) or (Env^ = nil) or (Arr = nil) or (Len <= 0) or (Buf = nil) then
    Exit;
  Fn := TGetByteArrayRegion(Env^^[JNI_SLOT_GET_BYTE_ARRAY_REGION]);
  Fn(Env, Arr, Start, Len, Buf);
end;

procedure JniGetIntArrayRegion(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; Buf: Pointer); inline;
var
  Fn: TGetIntArrayRegion;
begin
  if (Env = nil) or (Env^ = nil) or (Arr = nil) or (Len <= 0) or (Buf = nil) then
    Exit;
  Fn := TGetIntArrayRegion(Env^^[JNI_SLOT_GET_INT_ARRAY_REGION]);
  Fn(Env, Arr, Start, Len, Buf);
end;

procedure JniSetByteArrayRegion(Env: PJNIEnv; Arr: jbyteArray; Start, Len: jsize; const Buf: Pointer); inline;
var
  Fn: TSetByteArrayRegion;
begin
  if (Env = nil) or (Env^ = nil) or (Arr = nil) or (Len <= 0) or (Buf = nil) then
    Exit;
  Fn := TSetByteArrayRegion(Env^^[JNI_SLOT_SET_BYTE_ARRAY_REGION]);
  Fn(Env, Arr, Start, Len, Buf);
end;

procedure JniSetIntArrayRegion(Env: PJNIEnv; Arr: jintArray; Start, Len: jsize; const Buf: Pointer); inline;
var
  Fn: TSetIntArrayRegion;
begin
  if (Env = nil) or (Env^ = nil) or (Arr = nil) or (Len <= 0) or (Buf = nil) then
    Exit;
  Fn := TSetIntArrayRegion(Env^^[JNI_SLOT_SET_INT_ARRAY_REGION]);
  Fn(Env, Arr, Start, Len, Buf);
end;

end.
