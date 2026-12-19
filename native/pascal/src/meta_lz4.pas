unit meta_lz4;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_LZ4_MAX_INPUT_SIZE = 67108864;
  META_LZ4_MAX_DICT_SIZE = 8192;

function MetaLz4CompressBound(InputSize: LongInt): LongInt;
function MetaLz4SetPresetDict(Dict: PByte; DictLen: LongInt): Boolean;
procedure MetaLz4ClearPresetDict;
function MetaLz4GetPresetDictLen: LongInt;
function MetaLz4Compress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
function MetaLz4CompressWithDict(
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
function MetaLz4DecompressWithDict(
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
  LZ4_MAX_OFFSET = LZ4_MAX_DISTANCE;
  LZ4_PRIME32 = DWord(2654435761);

type
  PLz4HashTable = ^TLz4HashTable;
  TLz4HashTable = array[0..LZ4_HASH_SLOTS - 1] of LongInt;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_memset(Dst: Pointer; C: LongInt; N: PtrUInt): Pointer; cdecl; external 'c' name 'memset';
{$endif}
{$ifdef DARWIN}
procedure c_fence_rel; cdecl; external 'c' name 'meta_darwin_fence_rel';
procedure c_fence_acq; cdecl; external 'c' name 'meta_darwin_fence_acq';
{$endif}

procedure MetaWriteFence; inline;
begin
{$ifdef DARWIN}
  c_fence_rel;
{$else}
  WriteBarrier;
{$endif}
end;

procedure MetaReadFence; inline;
begin
{$ifdef DARWIN}
  c_fence_acq;
{$else}
  ReadBarrier;
{$endif}
end;

var
  FPresetDict: PByte = nil;
  FPresetDictLen: LongInt = 0;
  FPresetTable: PLz4HashTable = nil;

function Lz4Alloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure Lz4Free(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

procedure RawCopyBytes(Src: Pointer; Dst: Pointer; Len: SizeInt); inline;
var
  I: SizeInt;
  S, D: PByte;
begin
  if Len <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memcpy(Dst, Src, PtrUInt(Len));
{$else}
  S := PByte(Src);
  D := PByte(Dst);
  for I := 0 to Len - 1 do
    D[I] := S[I];
{$endif}
end;

procedure RawFillBytes(Dst: Pointer; Len: SizeInt; Val: Byte); inline;
var
  I: SizeInt;
  D: PByte;
begin
  if Len <= 0 then
    Exit;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  c_memset(Dst, LongInt(Val), PtrUInt(Len));
{$else}
  D := PByte(Dst);
  for I := 0 to Len - 1 do
    D[I] := Val;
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

procedure InsertTwoWayPos(Table: PLz4HashTable; BucketBase: LongInt; Pos: LongInt); inline;
begin
  if Table^[BucketBase] <> Pos then
  begin
    Table^[BucketBase + 1] := Table^[BucketBase];
    Table^[BucketBase] := Pos;
  end;
end;

function CountMatchBytes(A, B: PByte; MaxAdditional: LongInt): LongInt;
var
  Done: LongInt;
{$ifdef CPUAARCH64}
  Diff64: QWord;
{$else}
  Diff32: DWord;
{$endif}
begin
  Done := 0;
{$ifdef CPUAARCH64}
  while Done + 8 <= MaxAdditional do
  begin
    Diff64 := Unaligned(PQWord(A + Done)^) xor Unaligned(PQWord(B + Done)^);
    if Diff64 <> 0 then
    begin
{$ifdef ENDIAN_LITTLE}
      Exit(Done + LongInt(BsfQWord(Diff64) shr 3));
{$else}
      Break;
{$endif}
    end;
    Inc(Done, 8);
  end;
{$else}
  while Done + 4 <= MaxAdditional do
  begin
    Diff32 := Unaligned(PDWord(A + Done)^) xor Unaligned(PDWord(B + Done)^);
    if Diff32 <> 0 then
    begin
{$ifdef ENDIAN_LITTLE}
      Exit(Done + LongInt(BsfDWord(Diff32) shr 3));
{$else}
      Break;
{$endif}
    end;
    Inc(Done, 4);
  end;
{$endif}
  while (Done < MaxAdditional) and (A[Done] = B[Done]) do
    Inc(Done);
  Result := Done;
end;

procedure MetaLz4ClearPresetDict;
var
  OldDict: PByte;
  OldTable: PLz4HashTable;
begin
  OldDict := FPresetDict;
  OldTable := FPresetTable;
  FPresetDictLen := 0;
  MetaWriteFence;
  FPresetDict := nil;
  FPresetTable := nil;
  MetaWriteFence;
  if OldDict <> nil then
    Lz4Free(OldDict);
  if OldTable <> nil then
    Lz4Free(OldTable);
end;

function MetaLz4SetPresetDict(Dict: PByte; DictLen: LongInt): Boolean;
var
  NewDict, OldDict: PByte;
  NewTable, OldTable: PLz4HashTable;
  I: LongInt;
  Seq: DWord;
begin
  if (Dict = nil) or (DictLen < LZ4_MIN_MATCH) or (DictLen > META_LZ4_MAX_DICT_SIZE) then
    Exit(False);

  NewDict := PByte(Lz4Alloc(PtrUInt(DictLen)));
  if NewDict = nil then
    Exit(False);
  NewTable := PLz4HashTable(Lz4Alloc(SizeOf(TLz4HashTable)));
  if NewTable = nil then
  begin
    Lz4Free(NewDict);
    Exit(False);
  end;

  RawCopyBytes(Dict, NewDict, SizeInt(DictLen));
  RawFillBytes(NewTable, SizeOf(TLz4HashTable), $FF);
  for I := 0 to DictLen - LZ4_MIN_MATCH do
  begin
    Seq := ReadLe32(NewDict + I);
    InsertTwoWayPos(NewTable, HashSeq4(Seq) * 2, I);
  end;

  OldDict := FPresetDict;
  OldTable := FPresetTable;
  FPresetDict := NewDict;
  FPresetTable := NewTable;
  MetaWriteFence;
  FPresetDictLen := DictLen;
  MetaWriteFence;
  if OldDict <> nil then
    Lz4Free(OldDict);
  if OldTable <> nil then
    Lz4Free(OldTable);
  Result := True;
end;

function MetaLz4GetPresetDictLen: LongInt;
begin
  Result := FPresetDictLen;
end;

function FindBestTwoWayMatchExt(
  Dict: PByte;
  DictLen: LongInt;
  Src: PByte;
  Pos: LongInt;
  MatchLimit: LongInt;
  Seq: DWord;
  BucketBase: LongInt;
  Table: PLz4HashTable;
  MinBeatLen: LongInt;
  out BestRef: LongInt
): LongInt;
var
  VPos, Cand0, Cand1, MaxAdd, MaxPossible, MaxDictAdd, LocalRef, Len, CheckLen: LongInt;
begin
  Result := 0;
  BestRef := -1;
  MaxAdd := MatchLimit - (Pos + LZ4_MIN_MATCH);
  if MaxAdd < 0 then
    Exit(0);
  MaxPossible := LZ4_MIN_MATCH + MaxAdd;
  CheckLen := MinBeatLen;
  if CheckLen >= MaxPossible then
    Exit(0);
  VPos := DictLen + Pos;

  Cand0 := Table^[BucketBase];
  if (Cand0 >= 0) and (VPos > Cand0) and ((VPos - Cand0) <= LZ4_MAX_DISTANCE) then
  begin
    if Cand0 >= DictLen then
    begin
      LocalRef := Cand0 - DictLen;
      if ((CheckLen = 0) or (Src[LocalRef + CheckLen] = Src[Pos + CheckLen])) and
         (ReadLe32(Src + LocalRef) = Seq) then
      begin
        Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Src + LocalRef + LZ4_MIN_MATCH, MaxAdd);
        if Len > CheckLen then
        begin
          Result := Len;
          BestRef := Cand0;
          CheckLen := Len;
        end;
      end;
    end
    else if (Dict <> nil) and (Cand0 + LZ4_MIN_MATCH <= DictLen) then
    begin
      MaxDictAdd := DictLen - (Cand0 + LZ4_MIN_MATCH);
      if MaxDictAdd > MaxAdd then
        MaxDictAdd := MaxAdd;
      if (CheckLen < LZ4_MIN_MATCH + MaxDictAdd) and
         ((CheckLen = 0) or (Dict[Cand0 + CheckLen] = Src[Pos + CheckLen])) and
         (ReadLe32(Dict + Cand0) = Seq) then
      begin
        Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Dict + Cand0 + LZ4_MIN_MATCH, MaxDictAdd);
        if Len > CheckLen then
        begin
          Result := Len;
          BestRef := Cand0;
          CheckLen := Len;
        end;
      end;
    end;
  end;

  if CheckLen >= MaxPossible then
    Exit;

  Cand1 := Table^[BucketBase + 1];
  if (Cand1 >= 0) and (Cand1 <> Cand0) and (VPos > Cand1) and ((VPos - Cand1) <= LZ4_MAX_DISTANCE) then
  begin
    if Cand1 >= DictLen then
    begin
      LocalRef := Cand1 - DictLen;
      if ((CheckLen = 0) or (Src[LocalRef + CheckLen] = Src[Pos + CheckLen])) and
         (ReadLe32(Src + LocalRef) = Seq) then
      begin
        Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Src + LocalRef + LZ4_MIN_MATCH, MaxAdd);
        if Len > CheckLen then
        begin
          Result := Len;
          BestRef := Cand1;
        end;
      end;
    end
    else if (Dict <> nil) and (Cand1 + LZ4_MIN_MATCH <= DictLen) then
    begin
      MaxDictAdd := DictLen - (Cand1 + LZ4_MIN_MATCH);
      if MaxDictAdd > MaxAdd then
        MaxDictAdd := MaxAdd;
      if (CheckLen < LZ4_MIN_MATCH + MaxDictAdd) and
         ((CheckLen = 0) or (Dict[Cand1 + CheckLen] = Src[Pos + CheckLen])) and
         (ReadLe32(Dict + Cand1) = Seq) then
      begin
        Len := LZ4_MIN_MATCH + CountMatchBytes(Src + Pos + LZ4_MIN_MATCH, Dict + Cand1 + LZ4_MIN_MATCH, MaxDictAdd);
        if Len > CheckLen then
        begin
          Result := Len;
          BestRef := Cand1;
        end;
      end;
    end;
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
    RawCopyBytes(@Src[Anchor], @Dst[DstPos], SizeInt(LitLen));
    Inc(DstPos, LitLen);
  end;
  Result := DstPos;
end;

function CompressInternal(
  Dict: PByte;
  DictLen: LongInt;
  InitTable: PLz4HashTable;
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

  if (Dict <> nil) and (DictLen > 0) and (InitTable <> nil) then
    RawCopyBytes(InitTable, Table, SizeOf(TLz4HashTable))
  else
  begin
    Dict := nil;
    DictLen := 0;
    RawFillBytes(Table, SizeOf(TLz4HashTable), $FF);
  end;

  Anchor := 0;
  Pos := 0;
  DstPos := 0;
  MatchLimit := SrcLen - LZ4_LAST_LITERALS;
  SearchLimit := SrcLen - LZ4_MFLIMIT;
  StepShift := 6;

  if DictLen = 0 then
  begin
    Seq := ReadLe32(Src);
    InsertTwoWayPos(Table, HashSeq4(Seq) * 2, 0);
    Pos := 1;
  end;

  while Pos <= SearchLimit do
  begin
    Seq := ReadLe32(Src + Pos);
    Bucket := HashSeq4(Seq) * 2;
    MatchLen := FindBestTwoWayMatchExt(Dict, DictLen, Src, Pos, MatchLimit, Seq, Bucket, Table, 0, MatchRef);
    InsertTwoWayPos(Table, Bucket, DictLen + Pos);

    if MatchLen < LZ4_MIN_MATCH then
    begin
      Step := 1 + ((Pos - Anchor) shr StepShift);
      Inc(Pos, Step);
      Continue;
    end;

    if (MatchLen < 64) and (Pos + 1 <= SearchLimit) then
    begin
      NextSeq := ReadLe32(Src + Pos + 1);
      NextBucket := HashSeq4(NextSeq) * 2;
      LazyLen := FindBestTwoWayMatchExt(Dict, DictLen, Src, Pos + 1, MatchLimit, NextSeq, NextBucket, Table, MatchLen + 1, LazyRef);
      if LazyLen >= MatchLen + 2 then
      begin
        InsertTwoWayPos(Table, NextBucket, DictLen + Pos + 1);
        Inc(Pos);
        MatchLen := LazyLen;
        MatchRef := LazyRef;
      end;
    end;

    if MatchRef > DictLen then
    begin
      while (Pos > Anchor) and (MatchRef > DictLen) and (Src[Pos - 1] = Src[MatchRef - DictLen - 1]) do
      begin
        Dec(Pos);
        Dec(MatchRef);
        Inc(MatchLen);
      end;
    end
    else if (Dict <> nil) and (MatchRef > 0) then
    begin
      while (Pos > Anchor) and (MatchRef > 0) and
            ((DictLen - (MatchRef - 1) + (Pos - 1)) <= LZ4_MAX_OFFSET) and
            (Src[Pos - 1] = Dict[MatchRef - 1]) do
      begin
        Dec(Pos);
        Dec(MatchRef);
        Inc(MatchLen);
      end;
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
      RawCopyBytes(@Src[Anchor], @Dst[DstPos], SizeInt(LitLen));
      Inc(DstPos, LitLen);
    end;

    Offset := (DictLen + Pos) - MatchRef;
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
    if (Anchor + 2 >= 0) and (Anchor + 2 < Pos - 2) and (Anchor + 2 <= SearchLimit) then
    begin
      NextSeq := ReadLe32(Src + Anchor + 2);
      InsertTwoWayPos(Table, HashSeq4(NextSeq) * 2, DictLen + Anchor + 2);
    end;
    Anchor := Pos;

    if (Pos - 2 >= 0) and (Pos - 2 <= SearchLimit) then
    begin
      NextSeq := ReadLe32(Src + Pos - 2);
      InsertTwoWayPos(Table, HashSeq4(NextSeq) * 2, DictLen + Pos - 2);
    end;
  end;

  Result := EmitFinalLiterals(Src, Anchor, SrcLen - Anchor, Dst, DstPos, DstCap);
  Lz4Free(Table);
end;

function DecompressInternal(
  Dict: PByte;
  DictLen: LongInt;
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
var
  SrcPos, DstPos: LongInt;
  Token, ExtraByte: Byte;
  LitLen, MatchExtra, MatchLen, Offset, MatchSrc, Copied: LongInt;
  DictBack, DictOff, DictTake, Rem: LongInt;
begin
  if (Src = nil) or (Dst = nil) or (SrcLen <= 0) or (DstCap <= 0) or (DstCap > META_LZ4_MAX_INPUT_SIZE) then
    Exit(-1);
  if (Int64(DstCap) > (Int64(SrcLen) * 255 + 16)) then
    Exit(-1);
  if (SrcLen < 3) and (DstCap > 15) then
    Exit(-1);
  if (Dict = nil) or (DictLen < 0) then
  begin
    Dict := nil;
    DictLen := 0;
  end;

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

    if (LitLen < 0) or (LitLen > SrcLen - SrcPos) or (LitLen > DstCap - DstPos) then
      Exit(-1);

    if LitLen > 0 then
    begin
      RawCopyBytes(@Src[SrcPos], @Dst[DstPos], SizeInt(LitLen));
      Inc(SrcPos, LitLen);
      Inc(DstPos, LitLen);
    end;

    if SrcPos = SrcLen then
      Break;

    if SrcLen - SrcPos < 2 then
      Exit(-1);
    Offset := LongInt(Src[SrcPos]) or (LongInt(Src[SrcPos + 1]) shl 8);
    Inc(SrcPos, 2);

    if (Offset <= 0) or (Offset > DstPos + DictLen) then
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

    if Offset <= DstPos then
    begin
      MatchSrc := DstPos - Offset;
      if Offset >= MatchLen then
      begin
        RawCopyBytes(@Dst[MatchSrc], @Dst[DstPos], SizeInt(MatchLen));
      end
      else
      begin
        Copied := 0;
{$ifdef CPUAARCH64}
        if Offset >= 8 then
        begin
          while Copied + 8 <= MatchLen do
          begin
            Unaligned(PQWord(Dst + DstPos + Copied)^) := Unaligned(PQWord(Dst + MatchSrc + Copied)^);
            Inc(Copied, 8);
          end;
        end;
{$else}
        if Offset >= 4 then
        begin
          while Copied + 4 <= MatchLen do
          begin
            Unaligned(PDWord(Dst + DstPos + Copied)^) := Unaligned(PDWord(Dst + MatchSrc + Copied)^);
            Inc(Copied, 4);
          end;
        end;
{$endif}
        while Copied < MatchLen do
        begin
          Dst[DstPos + Copied] := Dst[MatchSrc + Copied];
          Inc(Copied);
        end;
      end;
      Inc(DstPos, MatchLen);
    end
    else
    begin
      DictBack := Offset - DstPos;
      if (Dict = nil) or (DictBack > DictLen) then
        Exit(-1);
      DictOff := DictLen - DictBack;
      DictTake := DictBack;
      if DictTake > MatchLen then
        DictTake := MatchLen;
      RawCopyBytes(@Dict[DictOff], @Dst[DstPos], SizeInt(DictTake));
      Inc(DstPos, DictTake);
      Rem := MatchLen - DictTake;
      Copied := 0;
      while Copied < Rem do
      begin
        Dst[DstPos + Copied] := Dst[Copied];
        Inc(Copied);
      end;
      Inc(DstPos, Rem);
    end;
  end;

  if DstPos <> DstCap then
    Exit(-1);
  Result := DstPos;
end;

function MetaLz4Compress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
begin
  Result := CompressInternal(nil, 0, nil, Src, SrcLen, Dst, DstCap);
end;

function MetaLz4CompressWithDict(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
begin
  MetaReadFence;
  if (FPresetDict = nil) or (FPresetDictLen <= 0) or (FPresetTable = nil) then
    Exit(0);
  Result := CompressInternal(FPresetDict, FPresetDictLen, FPresetTable, Src, SrcLen, Dst, DstCap);
end;

function MetaLz4Decompress(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
begin
  Result := DecompressInternal(nil, 0, Src, SrcLen, Dst, DstCap);
end;

function MetaLz4DecompressWithDict(
  Src: PByte;
  SrcLen: LongInt;
  Dst: PByte;
  DstCap: LongInt
): LongInt;
begin
  MetaReadFence;
  if (FPresetDict = nil) or (FPresetDictLen <= 0) then
    Exit(-1);
  Result := DecompressInternal(FPresetDict, FPresetDictLen, Src, SrcLen, Dst, DstCap);
end;

end.
