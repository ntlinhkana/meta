unit meta_sha256;

{$mode objfpc}{$H+}

interface

type
  TSha256State = array[0..7] of DWord;
  TSha256Digest = array[0..31] of Byte;
  TSha256Context = record
    State: TSha256State;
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

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; C: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
{$endif}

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

procedure RawCopyBytes(Src: Pointer; Dst: Pointer; Len: SizeInt); inline;
begin
  if Len <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(Dst, Src, PtrUInt(Len));
{$else}
  Move(Src^, Dst^, Len);
{$endif}
end;

procedure RawZeroBytes(Dst: Pointer; Len: SizeInt); inline;
begin
  if Len <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, 0, PtrUInt(Len));
{$else}
  FillChar(Dst^, Len, 0);
{$endif}
end;

function SwapEndian32(V: DWord): DWord; inline;
begin
  Result :=
    ((V and $000000FF) shl 24) or
    ((V and $0000FF00) shl 8) or
    ((V and $00FF0000) shr 8) or
    (V shr 24);
end;

procedure Sha256Transform(var State: TSha256State; Block: PByte);
var
  W: array[0..63] of DWord;
  I: LongInt;
  A, B, C, D, E, F, G, H: DWord;
  W15, W2, S0, S1, Ch, Maj, T1, T2: DWord;
  PWords: PDWord;
  PK: PDWord;
begin
  PWords := PDWord(Block);
  for I := 0 to 15 do
    W[I] := SwapEndian32(PWords[I]);

  for I := 16 to 63 do
  begin
    W15 := W[I - 15];
    W2 := W[I - 2];
    S0 := RorDWord(W15, 7) xor RorDWord(W15, 18) xor (W15 shr 3);
    S1 := RorDWord(W2, 17) xor RorDWord(W2, 19) xor (W2 shr 10);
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
  PK := @SHA256_K[0];

  I := 0;
  while I < 64 do
  begin
    S1 := RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25);
    Ch := (E and F) xor ((not E) and G);
    T1 := DWord(H + S1 + Ch + PK[I] + W[I]);
    S0 := RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22);
    Maj := (A and B) xor (A and C) xor (B and C);
    T2 := DWord(S0 + Maj);
    D := DWord(D + T1);
    H := DWord(T1 + T2);

    S1 := RorDWord(D, 6) xor RorDWord(D, 11) xor RorDWord(D, 25);
    Ch := (D and E) xor ((not D) and F);
    T1 := DWord(G + S1 + Ch + PK[I + 1] + W[I + 1]);
    S0 := RorDWord(H, 2) xor RorDWord(H, 13) xor RorDWord(H, 22);
    Maj := (H and A) xor (H and B) xor (A and B);
    T2 := DWord(S0 + Maj);
    C := DWord(C + T1);
    G := DWord(T1 + T2);

    S1 := RorDWord(C, 6) xor RorDWord(C, 11) xor RorDWord(C, 25);
    Ch := (C and D) xor ((not C) and E);
    T1 := DWord(F + S1 + Ch + PK[I + 2] + W[I + 2]);
    S0 := RorDWord(G, 2) xor RorDWord(G, 13) xor RorDWord(G, 22);
    Maj := (G and H) xor (G and A) xor (H and A);
    T2 := DWord(S0 + Maj);
    B := DWord(B + T1);
    F := DWord(T1 + T2);

    S1 := RorDWord(B, 6) xor RorDWord(B, 11) xor RorDWord(B, 25);
    Ch := (B and C) xor ((not B) and D);
    T1 := DWord(E + S1 + Ch + PK[I + 3] + W[I + 3]);
    S0 := RorDWord(F, 2) xor RorDWord(F, 13) xor RorDWord(F, 22);
    Maj := (F and G) xor (F and H) xor (G and H);
    T2 := DWord(S0 + Maj);
    A := DWord(A + T1);
    E := DWord(T1 + T2);

    S1 := RorDWord(A, 6) xor RorDWord(A, 11) xor RorDWord(A, 25);
    Ch := (A and B) xor ((not A) and C);
    T1 := DWord(D + S1 + Ch + PK[I + 4] + W[I + 4]);
    S0 := RorDWord(E, 2) xor RorDWord(E, 13) xor RorDWord(E, 22);
    Maj := (E and F) xor (E and G) xor (F and G);
    T2 := DWord(S0 + Maj);
    H := DWord(H + T1);
    D := DWord(T1 + T2);

    S1 := RorDWord(H, 6) xor RorDWord(H, 11) xor RorDWord(H, 25);
    Ch := (H and A) xor ((not H) and B);
    T1 := DWord(C + S1 + Ch + PK[I + 5] + W[I + 5]);
    S0 := RorDWord(D, 2) xor RorDWord(D, 13) xor RorDWord(D, 22);
    Maj := (D and E) xor (D and F) xor (E and F);
    T2 := DWord(S0 + Maj);
    G := DWord(G + T1);
    C := DWord(T1 + T2);

    S1 := RorDWord(G, 6) xor RorDWord(G, 11) xor RorDWord(G, 25);
    Ch := (G and H) xor ((not G) and A);
    T1 := DWord(B + S1 + Ch + PK[I + 6] + W[I + 6]);
    S0 := RorDWord(C, 2) xor RorDWord(C, 13) xor RorDWord(C, 22);
    Maj := (C and D) xor (C and E) xor (D and E);
    T2 := DWord(S0 + Maj);
    F := DWord(F + T1);
    B := DWord(T1 + T2);

    S1 := RorDWord(F, 6) xor RorDWord(F, 11) xor RorDWord(F, 25);
    Ch := (F and G) xor ((not F) and H);
    T1 := DWord(A + S1 + Ch + PK[I + 7] + W[I + 7]);
    S0 := RorDWord(B, 2) xor RorDWord(B, 13) xor RorDWord(B, 22);
    Maj := (B and C) xor (B and D) xor (C and D);
    T2 := DWord(S0 + Maj);
    E := DWord(E + T1);
    A := DWord(T1 + T2);

    Inc(I, 8);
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
    RawCopyBytes(@Data[0], @Ctx.Buf[Ctx.BufLen], CopyLen);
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
    RawCopyBytes(@Data[Offset], @Ctx.Buf[0], CopyLen);
    Ctx.BufLen := CopyLen;
  end;
end;

procedure Sha256Final(var Ctx: TSha256Context; out Digest: TSha256Digest);
var
  I: LongInt;
  TotalBits: QWord;
  OutWords: PDWord;
begin
  TotalBits := Ctx.BitLen + (QWord(Ctx.BufLen) shl 3);
  Ctx.Buf[Ctx.BufLen] := $80;
  Inc(Ctx.BufLen);

  if Ctx.BufLen > 56 then
  begin
    if Ctx.BufLen < 64 then
      RawZeroBytes(@Ctx.Buf[Ctx.BufLen], 64 - Ctx.BufLen);
    Sha256Transform(Ctx.State, @Ctx.Buf[0]);
    Ctx.BufLen := 0;
  end;

  if Ctx.BufLen < 56 then
    RawZeroBytes(@Ctx.Buf[Ctx.BufLen], 56 - Ctx.BufLen);

  Ctx.Buf[56] := Byte((TotalBits shr 56) and $FF);
  Ctx.Buf[57] := Byte((TotalBits shr 48) and $FF);
  Ctx.Buf[58] := Byte((TotalBits shr 40) and $FF);
  Ctx.Buf[59] := Byte((TotalBits shr 32) and $FF);
  Ctx.Buf[60] := Byte((TotalBits shr 24) and $FF);
  Ctx.Buf[61] := Byte((TotalBits shr 16) and $FF);
  Ctx.Buf[62] := Byte((TotalBits shr 8) and $FF);
  Ctx.Buf[63] := Byte(TotalBits and $FF);

  Sha256Transform(Ctx.State, @Ctx.Buf[0]);

  OutWords := @Digest[0];
  for I := 0 to 7 do
    OutWords[I] := SwapEndian32(Ctx.State[I]);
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
  Result[0] := AnsiChar(64);
  for I := 0 to 31 do
  begin
    Result[I * 2 + 1] := HEX_DIGITS[Digest[I] shr 4];
    Result[I * 2 + 2] := HEX_DIGITS[Digest[I] and $0F];
  end;
end;

end.
