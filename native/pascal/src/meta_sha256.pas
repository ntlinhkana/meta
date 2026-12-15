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
var
  T: DWord;
begin
  T := V xor RorDWord(V, 16);
  T := T and $FF00FFFF;
  Result := (T shr 8) xor RorDWord(V, 8);
end;

procedure Sha256Transform(var State: TSha256State; Block: PByte);
var
  W: array[0..15] of DWord;
  I, Base: LongInt;
  A, B, C, D, E, F, G, H: DWord;
  T1, V15, V2: DWord;
  PWords: PDWord;
  PK: PDWord;
begin
  PWords := PDWord(Block);
  for I := 0 to 15 do
    W[I] := SwapEndian32(Unaligned(PWords[I]));

  A := State[0];
  B := State[1];
  C := State[2];
  D := State[3];
  E := State[4];
  F := State[5];
  G := State[6];
  H := State[7];
  PK := @SHA256_K[0];

  T1 := DWord(H + (RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25)) + (G xor (E and (F xor G))) + PK[0] + W[0]);
  D := DWord(D + T1);
  H := DWord(T1 + (RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22)) + ((A and (B or C)) or (B and C)));

  T1 := DWord(G + (RorDWord(D, 6) xor RorDWord(D, 11) xor RorDWord(D, 25)) + (F xor (D and (E xor F))) + PK[1] + W[1]);
  C := DWord(C + T1);
  G := DWord(T1 + (RorDWord(H, 2) xor RorDWord(H, 13) xor RorDWord(H, 22)) + ((H and (A or B)) or (A and B)));

  T1 := DWord(F + (RorDWord(C, 6) xor RorDWord(C, 11) xor RorDWord(C, 25)) + (E xor (C and (D xor E))) + PK[2] + W[2]);
  B := DWord(B + T1);
  F := DWord(T1 + (RorDWord(G, 2) xor RorDWord(G, 13) xor RorDWord(G, 22)) + ((G and (H or A)) or (H and A)));

  T1 := DWord(E + (RorDWord(B, 6) xor RorDWord(B, 11) xor RorDWord(B, 25)) + (D xor (B and (C xor D))) + PK[3] + W[3]);
  A := DWord(A + T1);
  E := DWord(T1 + (RorDWord(F, 2) xor RorDWord(F, 13) xor RorDWord(F, 22)) + ((F and (G or H)) or (G and H)));

  T1 := DWord(D + (RorDWord(A, 6) xor RorDWord(A, 11) xor RorDWord(A, 25)) + (C xor (A and (B xor C))) + PK[4] + W[4]);
  H := DWord(H + T1);
  D := DWord(T1 + (RorDWord(E, 2) xor RorDWord(E, 13) xor RorDWord(E, 22)) + ((E and (F or G)) or (F and G)));

  T1 := DWord(C + (RorDWord(H, 6) xor RorDWord(H, 11) xor RorDWord(H, 25)) + (B xor (H and (A xor B))) + PK[5] + W[5]);
  G := DWord(G + T1);
  C := DWord(T1 + (RorDWord(D, 2) xor RorDWord(D, 13) xor RorDWord(D, 22)) + ((D and (E or F)) or (E and F)));

  T1 := DWord(B + (RorDWord(G, 6) xor RorDWord(G, 11) xor RorDWord(G, 25)) + (A xor (G and (H xor A))) + PK[6] + W[6]);
  F := DWord(F + T1);
  B := DWord(T1 + (RorDWord(C, 2) xor RorDWord(C, 13) xor RorDWord(C, 22)) + ((C and (D or E)) or (D and E)));

  T1 := DWord(A + (RorDWord(F, 6) xor RorDWord(F, 11) xor RorDWord(F, 25)) + (H xor (F and (G xor H))) + PK[7] + W[7]);
  E := DWord(E + T1);
  A := DWord(T1 + (RorDWord(B, 2) xor RorDWord(B, 13) xor RorDWord(B, 22)) + ((B and (C or D)) or (C and D)));

  T1 := DWord(H + (RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25)) + (G xor (E and (F xor G))) + PK[8] + W[8]);
  D := DWord(D + T1);
  H := DWord(T1 + (RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22)) + ((A and (B or C)) or (B and C)));

  T1 := DWord(G + (RorDWord(D, 6) xor RorDWord(D, 11) xor RorDWord(D, 25)) + (F xor (D and (E xor F))) + PK[9] + W[9]);
  C := DWord(C + T1);
  G := DWord(T1 + (RorDWord(H, 2) xor RorDWord(H, 13) xor RorDWord(H, 22)) + ((H and (A or B)) or (A and B)));

  T1 := DWord(F + (RorDWord(C, 6) xor RorDWord(C, 11) xor RorDWord(C, 25)) + (E xor (C and (D xor E))) + PK[10] + W[10]);
  B := DWord(B + T1);
  F := DWord(T1 + (RorDWord(G, 2) xor RorDWord(G, 13) xor RorDWord(G, 22)) + ((G and (H or A)) or (H and A)));

  T1 := DWord(E + (RorDWord(B, 6) xor RorDWord(B, 11) xor RorDWord(B, 25)) + (D xor (B and (C xor D))) + PK[11] + W[11]);
  A := DWord(A + T1);
  E := DWord(T1 + (RorDWord(F, 2) xor RorDWord(F, 13) xor RorDWord(F, 22)) + ((F and (G or H)) or (G and H)));

  T1 := DWord(D + (RorDWord(A, 6) xor RorDWord(A, 11) xor RorDWord(A, 25)) + (C xor (A and (B xor C))) + PK[12] + W[12]);
  H := DWord(H + T1);
  D := DWord(T1 + (RorDWord(E, 2) xor RorDWord(E, 13) xor RorDWord(E, 22)) + ((E and (F or G)) or (F and G)));

  T1 := DWord(C + (RorDWord(H, 6) xor RorDWord(H, 11) xor RorDWord(H, 25)) + (B xor (H and (A xor B))) + PK[13] + W[13]);
  G := DWord(G + T1);
  C := DWord(T1 + (RorDWord(D, 2) xor RorDWord(D, 13) xor RorDWord(D, 22)) + ((D and (E or F)) or (E and F)));

  T1 := DWord(B + (RorDWord(G, 6) xor RorDWord(G, 11) xor RorDWord(G, 25)) + (A xor (G and (H xor A))) + PK[14] + W[14]);
  F := DWord(F + T1);
  B := DWord(T1 + (RorDWord(C, 2) xor RorDWord(C, 13) xor RorDWord(C, 22)) + ((C and (D or E)) or (D and E)));

  T1 := DWord(A + (RorDWord(F, 6) xor RorDWord(F, 11) xor RorDWord(F, 25)) + (H xor (F and (G xor H))) + PK[15] + W[15]);
  E := DWord(E + T1);
  A := DWord(T1 + (RorDWord(B, 2) xor RorDWord(B, 13) xor RorDWord(B, 22)) + ((B and (C or D)) or (C and D)));

  Base := 16;
  while Base < 64 do
  begin
    V15 := W[1]; V2 := W[14];
    W[0] := DWord(W[0] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[9] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(H + (RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25)) + (G xor (E and (F xor G))) + PK[Base] + W[0]);
    D := DWord(D + T1);
    H := DWord(T1 + (RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22)) + ((A and (B or C)) or (B and C)));

    V15 := W[2]; V2 := W[15];
    W[1] := DWord(W[1] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[10] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(G + (RorDWord(D, 6) xor RorDWord(D, 11) xor RorDWord(D, 25)) + (F xor (D and (E xor F))) + PK[Base + 1] + W[1]);
    C := DWord(C + T1);
    G := DWord(T1 + (RorDWord(H, 2) xor RorDWord(H, 13) xor RorDWord(H, 22)) + ((H and (A or B)) or (A and B)));

    V15 := W[3]; V2 := W[0];
    W[2] := DWord(W[2] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[11] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(F + (RorDWord(C, 6) xor RorDWord(C, 11) xor RorDWord(C, 25)) + (E xor (C and (D xor E))) + PK[Base + 2] + W[2]);
    B := DWord(B + T1);
    F := DWord(T1 + (RorDWord(G, 2) xor RorDWord(G, 13) xor RorDWord(G, 22)) + ((G and (H or A)) or (H and A)));

    V15 := W[4]; V2 := W[1];
    W[3] := DWord(W[3] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[12] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(E + (RorDWord(B, 6) xor RorDWord(B, 11) xor RorDWord(B, 25)) + (D xor (B and (C xor D))) + PK[Base + 3] + W[3]);
    A := DWord(A + T1);
    E := DWord(T1 + (RorDWord(F, 2) xor RorDWord(F, 13) xor RorDWord(F, 22)) + ((F and (G or H)) or (G and H)));

    V15 := W[5]; V2 := W[2];
    W[4] := DWord(W[4] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[13] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(D + (RorDWord(A, 6) xor RorDWord(A, 11) xor RorDWord(A, 25)) + (C xor (A and (B xor C))) + PK[Base + 4] + W[4]);
    H := DWord(H + T1);
    D := DWord(T1 + (RorDWord(E, 2) xor RorDWord(E, 13) xor RorDWord(E, 22)) + ((E and (F or G)) or (F and G)));

    V15 := W[6]; V2 := W[3];
    W[5] := DWord(W[5] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[14] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(C + (RorDWord(H, 6) xor RorDWord(H, 11) xor RorDWord(H, 25)) + (B xor (H and (A xor B))) + PK[Base + 5] + W[5]);
    G := DWord(G + T1);
    C := DWord(T1 + (RorDWord(D, 2) xor RorDWord(D, 13) xor RorDWord(D, 22)) + ((D and (E or F)) or (E and F)));

    V15 := W[7]; V2 := W[4];
    W[6] := DWord(W[6] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[15] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(B + (RorDWord(G, 6) xor RorDWord(G, 11) xor RorDWord(G, 25)) + (A xor (G and (H xor A))) + PK[Base + 6] + W[6]);
    F := DWord(F + T1);
    B := DWord(T1 + (RorDWord(C, 2) xor RorDWord(C, 13) xor RorDWord(C, 22)) + ((C and (D or E)) or (D and E)));

    V15 := W[8]; V2 := W[5];
    W[7] := DWord(W[7] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[0] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(A + (RorDWord(F, 6) xor RorDWord(F, 11) xor RorDWord(F, 25)) + (H xor (F and (G xor H))) + PK[Base + 7] + W[7]);
    E := DWord(E + T1);
    A := DWord(T1 + (RorDWord(B, 2) xor RorDWord(B, 13) xor RorDWord(B, 22)) + ((B and (C or D)) or (C and D)));

    V15 := W[9]; V2 := W[6];
    W[8] := DWord(W[8] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[1] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(H + (RorDWord(E, 6) xor RorDWord(E, 11) xor RorDWord(E, 25)) + (G xor (E and (F xor G))) + PK[Base + 8] + W[8]);
    D := DWord(D + T1);
    H := DWord(T1 + (RorDWord(A, 2) xor RorDWord(A, 13) xor RorDWord(A, 22)) + ((A and (B or C)) or (B and C)));

    V15 := W[10]; V2 := W[7];
    W[9] := DWord(W[9] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[2] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(G + (RorDWord(D, 6) xor RorDWord(D, 11) xor RorDWord(D, 25)) + (F xor (D and (E xor F))) + PK[Base + 9] + W[9]);
    C := DWord(C + T1);
    G := DWord(T1 + (RorDWord(H, 2) xor RorDWord(H, 13) xor RorDWord(H, 22)) + ((H and (A or B)) or (A and B)));

    V15 := W[11]; V2 := W[8];
    W[10] := DWord(W[10] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[3] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(F + (RorDWord(C, 6) xor RorDWord(C, 11) xor RorDWord(C, 25)) + (E xor (C and (D xor E))) + PK[Base + 10] + W[10]);
    B := DWord(B + T1);
    F := DWord(T1 + (RorDWord(G, 2) xor RorDWord(G, 13) xor RorDWord(G, 22)) + ((G and (H or A)) or (H and A)));

    V15 := W[12]; V2 := W[9];
    W[11] := DWord(W[11] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[4] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(E + (RorDWord(B, 6) xor RorDWord(B, 11) xor RorDWord(B, 25)) + (D xor (B and (C xor D))) + PK[Base + 11] + W[11]);
    A := DWord(A + T1);
    E := DWord(T1 + (RorDWord(F, 2) xor RorDWord(F, 13) xor RorDWord(F, 22)) + ((F and (G or H)) or (G and H)));

    V15 := W[13]; V2 := W[10];
    W[12] := DWord(W[12] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[5] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(D + (RorDWord(A, 6) xor RorDWord(A, 11) xor RorDWord(A, 25)) + (C xor (A and (B xor C))) + PK[Base + 12] + W[12]);
    H := DWord(H + T1);
    D := DWord(T1 + (RorDWord(E, 2) xor RorDWord(E, 13) xor RorDWord(E, 22)) + ((E and (F or G)) or (F and G)));

    V15 := W[14]; V2 := W[11];
    W[13] := DWord(W[13] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[6] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(C + (RorDWord(H, 6) xor RorDWord(H, 11) xor RorDWord(H, 25)) + (B xor (H and (A xor B))) + PK[Base + 13] + W[13]);
    G := DWord(G + T1);
    C := DWord(T1 + (RorDWord(D, 2) xor RorDWord(D, 13) xor RorDWord(D, 22)) + ((D and (E or F)) or (E and F)));

    V15 := W[15]; V2 := W[12];
    W[14] := DWord(W[14] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[7] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(B + (RorDWord(G, 6) xor RorDWord(G, 11) xor RorDWord(G, 25)) + (A xor (G and (H xor A))) + PK[Base + 14] + W[14]);
    F := DWord(F + T1);
    B := DWord(T1 + (RorDWord(C, 2) xor RorDWord(C, 13) xor RorDWord(C, 22)) + ((C and (D or E)) or (D and E)));

    V15 := W[0]; V2 := W[13];
    W[15] := DWord(W[15] + (RorDWord(V15, 7) xor RorDWord(V15, 18) xor (V15 shr 3)) + W[8] + (RorDWord(V2, 17) xor RorDWord(V2, 19) xor (V2 shr 10)));
    T1 := DWord(A + (RorDWord(F, 6) xor RorDWord(F, 11) xor RorDWord(F, 25)) + (H xor (F and (G xor H))) + PK[Base + 15] + W[15]);
    E := DWord(E + T1);
    A := DWord(T1 + (RorDWord(B, 2) xor RorDWord(B, 13) xor RorDWord(B, 22)) + ((B and (C or D)) or (C and D)));

    Inc(Base, 16);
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
