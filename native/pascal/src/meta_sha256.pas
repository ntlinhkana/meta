unit meta_sha256;

{$mode objfpc}{$H+}

interface

type
  TSha256Digest = array[0..31] of Byte;
  TSha256Context = record
    State: array[0..7] of DWord;
    BitLen: QWord;
    Buf: array[0..63] of Byte;
    BufLen: LongInt;
  end;

procedure Sha256Init(out Ctx: TSha256Context);
procedure Sha256Update(var Ctx: TSha256Context; Data: PByte; Len: SizeInt);
procedure Sha256Final(var Ctx: TSha256Context; out Digest: TSha256Digest);
procedure Sha256Compute(Data: PByte; Len: SizeInt; out Digest: TSha256Digest);
function Sha256ToHex(const Digest: TSha256Digest): ShortString;

implementation

const
  SHA256_K: array[0..63] of DWord = (
    $428a2f98, $71374491, $b5c0fbcf, $e9b5dba5,
    $3956c25b, $59f111f1, $923f82a4, $ab1c5ed5,
    $d807aa98, $12835b01, $243185be, $550c7dc3,
    $72be5d74, $80deb1fe, $9bdc06a7, $c19bf174,
    $e49b69c1, $efbe4786, $0fc19dc6, $240ca1cc,
    $2de92c6f, $4a7484aa, $5cb0a9dc, $76f988da,
    $983e5152, $a831c66d, $b00327c8, $bf597fc7,
    $c6e00bf3, $d5a79147, $06ca6351, $14292967,
    $27b70a85, $2e1b2138, $4d2c6dfc, $53380d13,
    $650a7354, $766a0abb, $81c2c92e, $92722c85,
    $a2bfe8a1, $a81a664b, $c24b8b70, $c76c51a3,
    $d192e819, $d6990624, $f40e3585, $106aa070,
    $19a4c116, $1e376c08, $2748774c, $34b0bcb5,
    $391c0cb3, $4ed8aa4a, $5b9cca4f, $682e6ff3,
    $748f82ee, $78a5636f, $84c87814, $8cc70208,
    $90befffa, $a4506ceb, $bef9a3f7, $c67178f2
  );

  HEX_DIGITS: array[0..15] of AnsiChar = '0123456789abcdef';

procedure Sha256Transform(var State: array of DWord; Block: PByte); inline;
var
  W: array[0..63] of DWord;
  I: LongInt;
  A, B, C, D, E, F, G, H: DWord;
  S0, S1, Ch, Maj, Temp1, Temp2: DWord;
begin
  for I := 0 to 15 do
  begin
    W[I] :=
      (DWord(Block[I * 4]) shl 24) or
      (DWord(Block[I * 4 + 1]) shl 16) or
      (DWord(Block[I * 4 + 2]) shl 8) or
      DWord(Block[I * 4 + 3]);
  end;

  for I := 16 to 63 do
  begin
    S0 := RorDWord(W[I - 15], 7) xor RorDWord(W[I - 15], 18) xor (W[I - 15] shr 3);
    S1 := RorDWord(W[I - 2], 17) xor RorDWord(W[I - 2], 19) xor (W[I - 2] shr 10);
    W[I] := DWord(W[I - 16] + S0 + W[I - 7] + S1);
  end;

  A := State[0];
  B := State[1];
  C := State[2];
  D := State[3];
  E := State[4];
  F := State[5];
  G := State[6];
  H := State[7];

  for I := 0 to 63 do
  begin
    S1 := RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25);
    Ch := (E and F) xor ((not E) and G);
    Temp1 := DWord(H + S1 + Ch + SHA256_K[I] + W[I]);
    S0 := RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22);
    Maj := (A and B) xor (A and C) xor (B and C);
    Temp2 := DWord(S0 + Maj);

    H := G;
    G := F;
    F := E;
    E := DWord(D + Temp1);
    D := C;
    C := B;
    B := A;
    A := DWord(Temp1 + Temp2);
  end;

  State[0] := DWord(State[0] + A);
  State[1] := DWord(State[1] + B);
  State[2] := DWord(State[2] + C);
  State[3] := DWord(State[3] + D);
  State[4] := DWord(State[4] + E);
  State[5] := DWord(State[5] + F);
  State[6] := DWord(State[6] + G);
  State[7] := DWord(State[7] + H);
end;

procedure Sha256Init(out Ctx: TSha256Context);
begin
  Ctx.State[0] := $6a09e667;
  Ctx.State[1] := $bb67ae85;
  Ctx.State[2] := $3c6ef372;
  Ctx.State[3] := $a54ff53a;
  Ctx.State[4] := $510e527f;
  Ctx.State[5] := $9b05688c;
  Ctx.State[6] := $1f83d9ab;
  Ctx.State[7] := $5be0cd19;
  Ctx.BitLen := 0;
  Ctx.BufLen := 0;
end;

procedure Sha256Update(var Ctx: TSha256Context; Data: PByte; Len: SizeInt);
var
  Offset, CopyLen: SizeInt;
begin
  if (Data = nil) or (Len <= 0) then
    Exit;

  Offset := 0;
  if Ctx.BufLen > 0 then
  begin
    CopyLen := 64 - Ctx.BufLen;
    if Len < CopyLen then
      CopyLen := Len;
    Move(Data[0], Ctx.Buf[Ctx.BufLen], CopyLen);
    Inc(Ctx.BufLen, CopyLen);
    Inc(Offset, CopyLen);
    if Ctx.BufLen = 64 then
    begin
      Sha256Transform(Ctx.State, @Ctx.Buf[0]);
      Inc(Ctx.BitLen, 512);
      Ctx.BufLen := 0;
    end;
  end;

  while Offset + 64 <= Len do
  begin
    Sha256Transform(Ctx.State, @Data[Offset]);
    Inc(Ctx.BitLen, 512);
    Inc(Offset, 64);
  end;

  if Offset < Len then
  begin
    CopyLen := Len - Offset;
    Move(Data[Offset], Ctx.Buf[0], CopyLen);
    Ctx.BufLen := CopyLen;
  end;
end;

procedure Sha256Final(var Ctx: TSha256Context; out Digest: TSha256Digest);
var
  I: LongInt;
  TotalBits: QWord;
begin
  TotalBits := Ctx.BitLen + (QWord(Ctx.BufLen) shl 3);
  Ctx.Buf[Ctx.BufLen] := $80;
  Inc(Ctx.BufLen);

  if Ctx.BufLen > 56 then
  begin
    if Ctx.BufLen < 64 then
      FillChar(Ctx.Buf[Ctx.BufLen], 64 - Ctx.BufLen, 0);
    Sha256Transform(Ctx.State, @Ctx.Buf[0]);
    Ctx.BufLen := 0;
  end;

  if Ctx.BufLen < 56 then
    FillChar(Ctx.Buf[Ctx.BufLen], 56 - Ctx.BufLen, 0);

  Ctx.Buf[56] := Byte((TotalBits shr 56) and $FF);
  Ctx.Buf[57] := Byte((TotalBits shr 48) and $FF);
  Ctx.Buf[58] := Byte((TotalBits shr 40) and $FF);
  Ctx.Buf[59] := Byte((TotalBits shr 32) and $FF);
  Ctx.Buf[60] := Byte((TotalBits shr 24) and $FF);
  Ctx.Buf[61] := Byte((TotalBits shr 16) and $FF);
  Ctx.Buf[62] := Byte((TotalBits shr 8) and $FF);
  Ctx.Buf[63] := Byte(TotalBits and $FF);

  Sha256Transform(Ctx.State, @Ctx.Buf[0]);

  for I := 0 to 7 do
  begin
    Digest[I * 4] := Byte((Ctx.State[I] shr 24) and $FF);
    Digest[I * 4 + 1] := Byte((Ctx.State[I] shr 16) and $FF);
    Digest[I * 4 + 2] := Byte((Ctx.State[I] shr 8) and $FF);
    Digest[I * 4 + 3] := Byte(Ctx.State[I] and $FF);
  end;
end;

procedure Sha256Compute(Data: PByte; Len: SizeInt; out Digest: TSha256Digest);
var
  Ctx: TSha256Context;
begin
  Sha256Init(Ctx);
  if (Data <> nil) and (Len > 0) then
    Sha256Update(Ctx, Data, Len);
  Sha256Final(Ctx, Digest);
end;

function Sha256ToHex(const Digest: TSha256Digest): ShortString;
var
  I: LongInt;
begin
  SetLength(Result, 64);
  for I := 0 to 31 do
  begin
    Result[I * 2 + 1] := HEX_DIGITS[Digest[I] shr 4];
    Result[I * 2 + 2] := HEX_DIGITS[Digest[I] and $0F];
  end;
end;

end.
