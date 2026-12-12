program test_meta_core;

{$mode objfpc}{$H+}

uses
  SysUtils, jni_minimal;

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

begin
  WriteLn('=== Meta Pascal Host Unit Tests (FPC ', {$I %FPCVERSION%}, ' ', {$I %FPCTARGETCPU%}, '-', {$I %FPCTARGETOS%}, ') ===');
  TestJniTableLayout;
  WriteLn('Ran ', TotalTests, ' checks, ', FailedTests, ' failed.');
  if FailedTests > 0 then
    Halt(1);
  WriteLn('ALL PASCAL CORE TESTS PASSED');
end.
