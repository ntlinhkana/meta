unit meta_pow;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

uses
  meta_sha256;

const
  META_POW_NOT_IMPLEMENTED = -1;
  META_POW_CHUNK_EXHAUSTED = -2;

function MetaHasLeadingZeroBits(const Digest: TSha256Digest; Difficulty: LongInt): Boolean;
function MetaFormatUnsignedInt64(Value: QWord; Buf: PByte): LongInt;
function MetaSolvePowChunk(
  Challenge: PByte;
  ChallengeLen: LongInt;
  Difficulty: LongInt;
  StartNonce: Int64;
  MaxIterations: LongInt
): Int64;

implementation

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
{$endif}

procedure CopySha256Ctx(out Dst: TSha256Context; constref Src: TSha256Context); inline;
begin
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(@Dst, @Src, SizeOf(TSha256Context));
{$else}
  Dst := Src;
{$endif}
end;

function MetaHasLeadingZeroBits(const Digest: TSha256Digest; Difficulty: LongInt): Boolean;
var
  FullBytes, RemainingBits, I: LongInt;
  Mask: Byte;
begin
  if Difficulty <= 0 then
    Exit(True);
  if Difficulty > 256 then
    Exit(False);

  FullBytes := Difficulty shr 3;
  RemainingBits := Difficulty and 7;

  for I := 0 to FullBytes - 1 do
  begin
    if Digest[I] <> 0 then
      Exit(False);
  end;

  if (RemainingBits > 0) and (FullBytes < 32) then
  begin
    Mask := Byte(($FF shl (8 - RemainingBits)) and $FF);
    if (Digest[FullBytes] and Mask) <> 0 then
      Exit(False);
  end;

  Result := True;
end;

function MetaFormatUnsignedInt64(Value: QWord; Buf: PByte): LongInt;
var
  Temp: array[0..23] of Byte;
  Count, I: LongInt;
  Q: QWord;
begin
  if Value = 0 then
  begin
    Buf[0] := Ord('0');
    Exit(1);
  end;
  Count := 0;
  while Value > 0 do
  begin
    Q := Value div 10;
    Temp[Count] := Byte(Ord('0') + (Value - Q * 10));
    Value := Q;
    Inc(Count);
  end;
  for I := 0 to Count - 1 do
    Buf[I] := Temp[Count - 1 - I];
  Result := Count;
end;

function MetaSolvePowChunk(
  Challenge: PByte;
  ChallengeLen: LongInt;
  Difficulty: LongInt;
  StartNonce: Int64;
  MaxIterations: LongInt
): Int64;
var
  Offset, NonceLen: LongInt;
  Nonce: QWord;
  NonceBuf: array[0..23] of Byte;
  BaseCtx, WorkCtx: TSha256Context;
  Digest: TSha256Digest;
begin
  if Difficulty <= 0 then
    Exit(0);
  if (Challenge = nil) or (ChallengeLen <= 0) or (Difficulty > 256) or (StartNonce < 0) or (MaxIterations <= 0) then
    Exit(META_POW_NOT_IMPLEMENTED);

  Sha256Init(BaseCtx);
  Sha256Update(BaseCtx, Challenge, SizeInt(ChallengeLen));

  Offset := 0;
  while Offset < MaxIterations do
  begin
    Nonce := QWord(StartNonce) + QWord(Offset);
    NonceLen := MetaFormatUnsignedInt64(Nonce, @NonceBuf[0]);
    CopySha256Ctx(WorkCtx, BaseCtx);
    Sha256Update(WorkCtx, @NonceBuf[0], SizeInt(NonceLen));
    Sha256Final(WorkCtx, Digest);
    if MetaHasLeadingZeroBits(Digest, Difficulty) then
      Exit(Int64(Nonce));
    Inc(Offset);
  end;

  Result := META_POW_CHUNK_EXHAUSTED;
end;

end.
