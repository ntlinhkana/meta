unit meta_lz4;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_LZ4_MAX_INPUT_SIZE = 67108864;

function MetaLz4CompressBound(InputSize: LongInt): LongInt;
function MetaLz4Compress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
function MetaLz4Decompress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;

implementation

const
  LZ4_HASH_LOG = 12;
  LZ4_HASH_BUCKETS = 1 shl LZ4_HASH_LOG;
  LZ4_HASH_SLOTS = LZ4_HASH_BUCKETS * 2;
  LZ4_MIN_MATCH = 4;
  LZ4_LAST_LITERALS = 5;
  LZ4_MFLIMIT = 12;
  LZ4_MAX_DISTANCE = 65535;
  LZ4_PRIME32 = DWord(2654435761);

type
  PLz4HashTable = ^TLz4HashTable;
  TLz4HashTable = array[0..LZ4_HASH_SLOTS - 1] of LongInt;

{$ifdef ANDROID}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

function Lz4Alloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$ifdef ANDROID}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure Lz4Free(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$ifdef ANDROID}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

function MetaLz4CompressBound(InputSize: LongInt): LongInt;
begin
  if (InputSize < 0) or (InputSize > META_LZ4_MAX_INPUT_SIZE) then
    Exit(0);
  Result := InputSize + (InputSize div 255) + 16;
end;

function ReadLe32(P: PByte): DWord; inline;
begin
{$ifdef ENDIAN_LITTLE}
  Result := Unaligned(PDWord(P)^);
{$else}
  Result := DWord(P[0]) or (DWord(P[1]) shl 8) or (DWord(P[2]) shl 16) or (DWord(P[3]) shl 24);
{$endif}
end;

function HashSeq4(Seq: DWord): LongInt; inline;
begin
  Result := LongInt((DWord(Seq * LZ4_PRIME32)) shr (32 - LZ4_HASH_LOG));
end;

function CountMatchBytes(A, B: PByte; MaxAdditional: LongInt): LongInt; inline;
var
  Done: LongInt;
begin
  Done := 0;
  while Done + 8 <= MaxAdditional do
  begin
    if Unaligned(PQWord(A + Done)^) <> Unaligned(PQWord(B + Done)^) then
      Break;
    Inc(Done, 8);
  end;
  while (Done < MaxAdditional) and (A[Done] = B[Done]) do
    Inc(Done);
  Result := Done;
end;

function FindBestTwoWayMatch(
  Src: PByte;
  Pos: LongInt;
  MatchLimit: LongInt;
  Seq: DWord;
  BucketBase: LongInt;
  Table: PLz4HashTable;
  out BestRef: LongInt
): LongInt; inline;
var
  Cand0, Cand1, MaxAdd, Len: LongInt;
begin
  Result := 0;
  BestRef := -1;
  MaxAdd := MatchLimit - (Pos + LZ4_MIN_MATCH);
  if MaxAdd < 0 then
    Exit(0);

  Cand0 := Table^[BucketBase];
  if (Cand0 >= 0) and ((Pos - Cand0) <= LZ4_MAX_DISTANCE) and (Pos > Cand0) then
  begin
    if ReadLe32(Src + Cand0) = Seq then
    begin
      Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Src + Cand0 + LZ4_MIN_MATCH, MaxAdd);
      Result := Len;
      BestRef := Cand0;
    end;
  end;

  Cand1 := Table^[BucketBase + 1];
  if (Cand1 >= 0) and (Cand1 <> Cand0) and ((Pos - Cand1) <= LZ4_MAX_DISTANCE) and (Pos > Cand1) then
  begin
    if ReadLe32(Src + Cand1) = Seq then
    begin
      Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Src + Cand1 + LZ4_MIN_MATCH, MaxAdd);
      if Len > Result then
      begin
        Result := Len;
        BestRef := Cand1;
      end;
    end;
  end;
end;

procedure InsertTwoWayPos(Table: PLz4HashTable; BucketBase: LongInt; Pos: LongInt); inline;
begin
  if Table^[BucketBase] <> Pos then
  begin
    Table^[BucketBase + 1] := Table^[BucketBase];
    Table^[BucketBase] := Pos;
  end;
end;

function EmitFinalLiterals(
  Src: PByte;
  Anchor: LongInt;
  LitLen: LongInt;
  Dst: PByte;
  DstPos: LongInt;
  DstCap: LongInt
): LongInt;
var
  Rem: LongInt;
  Token: Byte;
begin
  if LitLen < 0 then
    Exit(0);
  if LitLen >= 15 then
    Token := Byte(15 shl 4)
  else
    Token := Byte(LitLen shl 4);

  if DstPos >= DstCap then
    Exit(0);
  Dst[DstPos] := Token;
  Inc(DstPos);

  if LitLen >= 15 then
  begin
    Rem := LitLen - 15;
    while Rem >= 255 do
    begin
      if DstPos >= DstCap then
        Exit(0);
      Dst[DstPos] := 255;
      Inc(DstPos);
      Dec(Rem, 255);
    end;
    if DstPos >= DstCap then
      Exit(0);
    Dst[DstPos] := Byte(Rem);
    Inc(DstPos);
  end;

  if LitLen > 0 then
  begin
    if DstPos + LitLen > DstCap then
      Exit(0);
    Move(Src[Anchor], Dst[DstPos], LitLen);
    Inc(DstPos, LitLen);
  end;
  Result := DstPos;
end;

function MetaLz4Compress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
var
  Table: PLz4HashTable;
  Pos, Anchor, SearchLimit, MatchLimit, DstPos: LongInt;
  Seq, NextSeq: DWord;
  Bucket, NextBucket: LongInt;
  MatchLen, MatchRef, LazyLen, LazyRef: LongInt;
  LitLen, Offset, MatchExtra, Rem, StepShift, Step: LongInt;
  TokenPos: LongInt;
  TokenByte: Byte;
begin
  if (Src = nil) or (Dst = nil) or (SrcLen <= 0) or (SrcLen > META_LZ4_MAX_INPUT_SIZE) or (DstCap <= 0) then
    Exit(0);

  if SrcLen < LZ4_MFLIMIT + 1 then
    Exit(EmitFinalLiterals(Src, 0, SrcLen, Dst, 0, DstCap));

  Table := PLz4HashTable(Lz4Alloc(SizeOf(TLz4HashTable)));
  if Table = nil then
    Exit(0);

  FillByte(Table^, SizeOf(TLz4HashTable), $FF);
  Anchor := 0;
  Pos := 0;
  DstPos := 0;
  MatchLimit := SrcLen - LZ4_LAST_LITERALS;
  SearchLimit := SrcLen - LZ4_MFLIMIT;

  Seq := ReadLe32(Src);
  InsertTwoWayPos(Table, HashSeq4(Seq) * 2, 0);
  Pos := 1;
  StepShift := 6;

  while Pos <= SearchLimit do
  begin
    Seq := ReadLe32(Src + Pos);
    Bucket := HashSeq4(Seq) * 2;
    MatchLen := FindBestTwoWayMatch(Src, Pos, MatchLimit, Seq, Bucket, Table, MatchRef);
    InsertTwoWayPos(Table, Bucket, Pos);

    if MatchLen < LZ4_MIN_MATCH then
    begin
      Step := 1 + ((Pos - Anchor) shr StepShift);
      Inc(Pos, Step);
      Continue;
    end;

    { 1-byte lazy match evaluation when current match is modest }
    if (MatchLen < 64) and (Pos + 1 <= SearchLimit) then
    begin
      NextSeq := ReadLe32(Src + Pos + 1);
      NextBucket := HashSeq4(NextSeq) * 2;
      LazyLen := FindBestTwoWayMatch(Src, Pos + 1, MatchLimit, NextSeq, NextBucket, Table, LazyRef);
      if LazyLen >= MatchLen + 2 then
      begin
        InsertTwoWayPos(Table, NextBucket, Pos + 1);
        Inc(Pos);
        MatchLen := LazyLen;
        MatchRef := LazyRef;
      end;
    end;

    { Backwards match extension into pending literal range }
    while (Pos > Anchor) and (MatchRef > 0) and (Src[Pos - 1] = Src[MatchRef - 1]) do
    begin
      Dec(Pos);
      Dec(MatchRef);
      Inc(MatchLen);
    end;

    LitLen := Pos - Anchor;
    MatchExtra := MatchLen - LZ4_MIN_MATCH;
    if LitLen >= 15 then
      TokenByte := Byte(15 shl 4)
    else
      TokenByte := Byte(LitLen shl 4);
    if MatchExtra >= 15 then
      TokenByte := TokenByte or $0F
    else
      TokenByte := TokenByte or Byte(MatchExtra);

    if DstPos >= DstCap then
    begin
      Lz4Free(Table);
      Exit(0);
    end;
    TokenPos := DstPos;
    Dst[TokenPos] := TokenByte;
    Inc(DstPos);

    if LitLen >= 15 then
    begin
      Rem := LitLen - 15;
      while Rem >= 255 do
      begin
        if DstPos >= DstCap then
        begin
          Lz4Free(Table);
          Exit(0);
        end;
        Dst[DstPos] := 255;
        Inc(DstPos);
        Dec(Rem, 255);
      end;
      if DstPos >= DstCap then
      begin
        Lz4Free(Table);
        Exit(0);
      end;
      Dst[DstPos] := Byte(Rem);
      Inc(DstPos);
    end;

    if LitLen > 0 then
    begin
      if DstPos + LitLen > DstCap then
      begin
        Lz4Free(Table);
        Exit(0);
      end;
      Move(Src[Anchor], Dst[DstPos], LitLen);
      Inc(DstPos, LitLen);
    end;

    Offset := Pos - MatchRef;
    if (Offset <= 0) or (Offset > LZ4_MAX_DISTANCE) or (DstPos + 2 > DstCap) then
    begin
      Lz4Free(Table);
      Exit(0);
    end;
    Dst[DstPos] := Byte(Offset and $FF);
    Dst[DstPos + 1] := Byte((Offset shr 8) and $FF);
    Inc(DstPos, 2);

    if MatchExtra >= 15 then
    begin
      Rem := MatchExtra - 15;
      while Rem >= 255 do
      begin
        if DstPos >= DstCap then
        begin
          Lz4Free(Table);
          Exit(0);
        end;
        Dst[DstPos] := 255;
        Inc(DstPos);
        Dec(Rem, 255);
      end;
      if DstPos >= DstCap then
      begin
        Lz4Free(Table);
        Exit(0);
      end;
      Dst[DstPos] := Byte(Rem);
      Inc(DstPos);
    end;

    Inc(Pos, MatchLen);
    Anchor := Pos;

    if (Pos - 2 >= 0) and (Pos - 2 <= SearchLimit) then
    begin
      NextSeq := ReadLe32(Src + Pos - 2);
      InsertTwoWayPos(Table, HashSeq4(NextSeq) * 2, Pos - 2);
    end;
  end;

  Result := EmitFinalLiterals(Src, Anchor, SrcLen - Anchor, Dst, DstPos, DstCap);
  Lz4Free(Table);
end;

function MetaLz4Decompress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
var
  SrcPos, DstPos: LongInt;
  Token, ExtraByte: Byte;
  LitLen, MatchExtra, MatchLen, Offset, MatchSrc, Copied: LongInt;
begin
  if (Src = nil) or (Dst = nil) or (SrcLen <= 0) or (DstCap < 0) or (DstCap > META_LZ4_MAX_INPUT_SIZE) then
    Exit(-1);
  if DstCap = 0 then
    Exit(-1);

  SrcPos := 0;
  DstPos := 0;

  while SrcPos < SrcLen do
  begin
    Token := Src[SrcPos];
    Inc(SrcPos);

    LitLen := LongInt(Token shr 4);
    if LitLen = 15 then
    begin
      repeat
        if SrcPos >= SrcLen then
          Exit(-1);
        ExtraByte := Src[SrcPos];
        Inc(SrcPos);
        if LitLen > DstCap - DstPos - LongInt(ExtraByte) then
          Exit(-1);
        Inc(LitLen, LongInt(ExtraByte));
      until ExtraByte <> 255;
    end;

    if (LitLen < 0) or (SrcPos + LitLen > SrcLen) or (DstPos + LitLen > DstCap) then
      Exit(-1);

    if LitLen > 0 then
    begin
      Move(Src[SrcPos], Dst[DstPos], LitLen);
      Inc(SrcPos, LitLen);
      Inc(DstPos, LitLen);
    end;

    if SrcPos = SrcLen then
      Break;

    if SrcPos + 2 > SrcLen then
      Exit(-1);
    Offset := LongInt(Src[SrcPos]) or (LongInt(Src[SrcPos + 1]) shl 8);
    Inc(SrcPos, 2);

    if (Offset <= 0) or (Offset > DstPos) then
      Exit(-1);

    MatchExtra := LongInt(Token and $0F);
    MatchLen := MatchExtra + LZ4_MIN_MATCH;
    if MatchExtra = 15 then
    begin
      repeat
        if SrcPos >= SrcLen then
          Exit(-1);
        ExtraByte := Src[SrcPos];
        Inc(SrcPos);
        if MatchLen > DstCap - DstPos - LongInt(ExtraByte) then
          Exit(-1);
        Inc(MatchLen, LongInt(ExtraByte));
      until ExtraByte <> 255;
    end;

    if (MatchLen < LZ4_MIN_MATCH) or (DstPos + MatchLen > DstCap) then
      Exit(-1);

    MatchSrc := DstPos - Offset;
    Copied := 0;
    if Offset >= 8 then
    begin
      while Copied + 8 <= MatchLen do
      begin
        Unaligned(PQWord(Dst + DstPos + Copied)^) := Unaligned(PQWord(Dst + MatchSrc + Copied)^);
        Inc(Copied, 8);
      end;
    end;
    while Copied < MatchLen do
    begin
      Dst[DstPos + Copied] := Dst[MatchSrc + Copied];
      Inc(Copied);
    end;
    Inc(DstPos, MatchLen);
  end;

  if DstPos <> DstCap then
    Exit(-1);
  Result := DstPos;
end;

end.
