unit meta_pow;

{$mode objfpc}{$H+}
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
begin
  if Difficulty <= 0 then
    Exit(0);
  if (Challenge = nil) or (ChallengeLen <= 0) or (Difficulty > 256) or (StartNonce < 0) or (MaxIterations <= 0) then
    Exit(META_POW_NOT_IMPLEMENTED);

  {
    Owner-maintained native PoW nonce-search slot:
    Iterate Offset := 0 to MaxIterations - 1, format Nonce := QWord(StartNonce + Offset)
    with MetaFormatUnsignedInt64, compute SHA-256 over Challenge || NonceAscii using
    Sha256Init/Sha256Update/Sha256Final, check MetaHasLeadingZeroBits(Digest, Difficulty),
    and return Int64(Nonce) on match or META_POW_CHUNK_EXHAUSTED (-2) if the chunk finishes
    without a hit. Returning META_POW_NOT_IMPLEMENTED (-1) delegates cleanly to DefaultPoWSolver.
  }
  Result := META_POW_NOT_IMPLEMENTED;
end;

end.
