unit meta_img_probe;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_IMG_FMT_UNKNOWN = 0;
  META_IMG_FMT_JPEG = 1;
  META_IMG_FMT_PNG = 2;
  META_IMG_FMT_WEBP = 3;
  META_IMG_FMT_GIF = 4;

  META_IMG_FLAG_VALID_HEADER = 1;
  META_IMG_FLAG_ANIMATED = 2;
  META_IMG_FLAG_HAS_ALPHA = 4;
  META_IMG_FLAG_TAIL_VERIFIED = 8;
  META_IMG_FLAG_TRUNCATED = 16;

type
  TMetaImageProbeInfo = record
    Format: LongInt;
    Width: LongInt;
    Height: LongInt;
    Flags: LongInt;
    FileSize: Int64;
  end;

function MetaProbeImageBuffer(
  Buf: PByte;
  BufLen: LongInt;
  out Info: TMetaImageProbeInfo
): Boolean;

function MetaProbeImageFd(
  Fd: LongInt;
  FileSize: Int64;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;

function MetaProbeImagePath(
  PathUtf8: PByte;
  PathLen: LongInt;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;

implementation

const
  O_RDONLY = 0;
  MAX_PROBE_PATH_BYTES = 4095;
  PROBE_HEAD_BYTES = 1024;
  JPEG_SCAN_CHUNK = 512;
  MAX_JPEG_MARKER_STEPS = 128;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
type
{$ifdef DARWIN}
  TDarwinProbeStat = record
    st_dev: LongInt;
    st_mode: Word;
    st_nlink: Word;
    st_ino: QWord;
    st_uid: DWord;
    st_gid: DWord;
    st_rdev: LongInt;
    __pad0: LongInt;
    st_atime_sec: Int64;
    st_atime_nsec: Int64;
    st_mtime_sec: Int64;
    st_mtime_nsec: Int64;
    st_ctime_sec: Int64;
    st_ctime_nsec: Int64;
    st_birthtime_sec: Int64;
    st_birthtime_nsec: Int64;
    st_size: Int64;
    st_blocks: Int64;
    st_blksize: LongInt;
    st_flags: DWord;
    st_gen: DWord;
    st_lspare: LongInt;
    st_qspare: array[0..1] of Int64;
  end;
{$else}
{$ifdef CPUAARCH64}
  TLinuxProbeStat = record
    st_dev: QWord;
    st_ino: QWord;
    st_mode: LongWord;
    st_nlink: LongWord;
    st_uid: LongWord;
    st_gid: LongWord;
    st_rdev: QWord;
    __pad1: QWord;
    st_size: Int64;
    st_blksize: LongInt;
    __pad2: LongInt;
    st_blocks: Int64;
    st_atim_sec: Int64;
    st_atim_nsec: Int64;
    st_mtim_sec: Int64;
    st_mtim_nsec: Int64;
    st_ctim_sec: Int64;
    st_ctim_nsec: Int64;
    __unused4: LongWord;
    __unused5: LongWord;
  end;
{$else}
  TLinuxProbeStat = record
    st_dev: QWord;
    __pad0: array[0..3] of Byte;
    __st_ino: LongWord;
    st_mode: LongWord;
    st_nlink: LongWord;
    st_uid: LongWord;
    st_gid: LongWord;
    st_rdev: QWord;
    __pad3: array[0..3] of Byte;
    __align_size: array[0..3] of Byte;
    st_size: Int64;
    st_blksize: LongWord;
    __align_blocks: array[0..3] of Byte;
    st_blocks: QWord;
    st_atim_sec: LongInt;
    st_atim_nsec: LongInt;
    st_mtim_sec: LongInt;
    st_mtim_nsec: LongInt;
    st_ctim_sec: LongInt;
    st_ctim_nsec: LongInt;
    st_ino: QWord;
  end;
{$endif}
{$endif}

function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
{$ifdef DARWIN}
function c_open_ro(Path: PAnsiChar): LongInt; cdecl; external 'c' name 'meta_darwin_open_ro';
{$else}
function c_open(Path: PAnsiChar; Flags: LongInt; Mode: LongWord): LongInt; cdecl; external 'c' name 'open';
{$endif}
function c_fstat(Fd: LongInt; StatBuf: Pointer): LongInt; cdecl; external 'c' name 'fstat';
{$ifdef DARWIN}
function c_pread(Fd: LongInt; Buf: Pointer; Count: PtrUInt; Offset: Int64): PtrInt; cdecl; external 'c' name 'pread';
{$else}
function c_pread(Fd: LongInt; Buf: Pointer; Count: PtrUInt; Offset: Int64): PtrInt; cdecl; external 'c' name 'pread64';
{$endif}
function c_close(Fd: LongInt): LongInt; cdecl; external 'c' name 'close';
{$endif}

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

procedure ResetProbeInfo(out Info: TMetaImageProbeInfo); inline;
begin
  Info.Format := META_IMG_FMT_UNKNOWN;
  Info.Width := 0;
  Info.Height := 0;
  Info.Flags := 0;
  Info.FileSize := 0;
end;

function ReadU16BE(P: PByte): Word; inline;
begin
  Result := (Word(P[0]) shl 8) or Word(P[1]);
end;

function ReadU16LE(P: PByte): Word; inline;
begin
  Result := Word(P[0]) or (Word(P[1]) shl 8);
end;

function ReadU24LE(P: PByte): LongWord; inline;
begin
  Result := LongWord(P[0]) or (LongWord(P[1]) shl 8) or (LongWord(P[2]) shl 16);
end;

function ReadU32BE(P: PByte): LongWord; inline;
begin
  Result := (LongWord(P[0]) shl 24) or (LongWord(P[1]) shl 16) or
            (LongWord(P[2]) shl 8) or LongWord(P[3]);
end;

function ReadU32LE(P: PByte): LongWord; inline;
begin
  Result := LongWord(P[0]) or (LongWord(P[1]) shl 8) or
            (LongWord(P[2]) shl 16) or (LongWord(P[3]) shl 24);
end;

function MatchTag4(P: PByte; C0, C1, C2, C3: AnsiChar): Boolean; inline;
begin
  Result := (P[0] = Byte(C0)) and (P[1] = Byte(C1)) and
            (P[2] = Byte(C2)) and (P[3] = Byte(C3));
end;

function IsJpegSofMarker(Marker: Byte): Boolean; inline;
begin
  case Marker of
    $C0, $C1, $C2, $C3,
    $C5, $C6, $C7,
    $C9, $CA, $CB,
    $CD, $CE, $CF:
      Result := True;
  else
    Result := False;
  end;
end;

function ParsePngBuffer(Buf: PByte; BufLen: LongInt; var Info: TMetaImageProbeInfo): Boolean;
var
  W, H, ChunkLen, Frames: LongWord;
  ColorType: Byte;
  Pos: LongInt;
begin
  if BufLen < 29 then
    Exit(False);
  if not MatchTag4(@Buf[12], 'I', 'H', 'D', 'R') then
    Exit(False);
  W := ReadU32BE(@Buf[16]);
  H := ReadU32BE(@Buf[20]);
  if (W = 0) or (H = 0) or (W > $7FFFFFFF) or (H > $7FFFFFFF) then
    Exit(False);
  ColorType := Buf[25];
  Info.Format := META_IMG_FMT_PNG;
  Info.Width := LongInt(W);
  Info.Height := LongInt(H);
  Info.Flags := META_IMG_FLAG_VALID_HEADER;
  if (ColorType = 4) or (ColorType = 6) then
    Info.Flags := Info.Flags or META_IMG_FLAG_HAS_ALPHA;

  Pos := 8;
  while Pos + 8 <= BufLen do
  begin
    ChunkLen := ReadU32BE(@Buf[Pos]);
    if MatchTag4(@Buf[Pos + 4], 'a', 'c', 'T', 'L') then
    begin
      if Pos + 12 <= BufLen then
      begin
        Frames := ReadU32BE(@Buf[Pos + 8]);
        if Frames > 1 then
          Info.Flags := Info.Flags or META_IMG_FLAG_ANIMATED;
      end;
    end
    else if MatchTag4(@Buf[Pos + 4], 't', 'R', 'N', 'S') then
    begin
      Info.Flags := Info.Flags or META_IMG_FLAG_HAS_ALPHA;
    end
    else if MatchTag4(@Buf[Pos + 4], 'I', 'D', 'A', 'T') or
            MatchTag4(@Buf[Pos + 4], 'I', 'E', 'N', 'D') then
    begin
      Break;
    end;
    if (Pos + 12 > BufLen) or (ChunkLen > LongWord(BufLen - Pos - 12)) then
      Break;
    Pos := Pos + 12 + LongInt(ChunkLen);
  end;
  Result := True;
end;

function ParseWebpBuffer(Buf: PByte; BufLen: LongInt; var Info: TMetaImageProbeInfo): Boolean;
var
  Bits: LongWord;
  W, H: LongInt;
  Vp8xFlags: Byte;
begin
  if BufLen < 30 then
    Exit(False);
  if MatchTag4(@Buf[12], 'V', 'P', '8', ' ') then
  begin
    if (Buf[23] <> $9D) or (Buf[24] <> $01) or (Buf[25] <> $2A) then
      Exit(False);
    W := ReadU16LE(@Buf[26]) and $3FFF;
    H := ReadU16LE(@Buf[28]) and $3FFF;
    if (W <= 0) or (H <= 0) then
      Exit(False);
    Info.Format := META_IMG_FMT_WEBP;
    Info.Width := W;
    Info.Height := H;
    Info.Flags := META_IMG_FLAG_VALID_HEADER;
    Exit(True);
  end;
  if MatchTag4(@Buf[12], 'V', 'P', '8', 'L') then
  begin
    if Buf[20] <> $2F then
      Exit(False);
    Bits := ReadU32LE(@Buf[21]);
    W := LongInt(Bits and $3FFF) + 1;
    H := LongInt((Bits shr 14) and $3FFF) + 1;
    Info.Format := META_IMG_FMT_WEBP;
    Info.Width := W;
    Info.Height := H;
    Info.Flags := META_IMG_FLAG_VALID_HEADER;
    if ((Bits shr 28) and 1) <> 0 then
      Info.Flags := Info.Flags or META_IMG_FLAG_HAS_ALPHA;
    Exit(True);
  end;
  if MatchTag4(@Buf[12], 'V', 'P', '8', 'X') then
  begin
    Vp8xFlags := Buf[20];
    W := LongInt(ReadU24LE(@Buf[24])) + 1;
    H := LongInt(ReadU24LE(@Buf[27])) + 1;
    if (W <= 0) or (H <= 0) then
      Exit(False);
    Info.Format := META_IMG_FMT_WEBP;
    Info.Width := W;
    Info.Height := H;
    Info.Flags := META_IMG_FLAG_VALID_HEADER;
    if (Vp8xFlags and $02) <> 0 then
      Info.Flags := Info.Flags or META_IMG_FLAG_ANIMATED;
    if (Vp8xFlags and $10) <> 0 then
      Info.Flags := Info.Flags or META_IMG_FLAG_HAS_ALPHA;
    Exit(True);
  end;
  Result := False;
end;

function MatchAppTag11(P: PByte; Tag: PAnsiChar): Boolean;
var
  K: LongInt;
begin
  for K := 0 to 10 do
    if P[K] <> Byte(Tag[K]) then
      Exit(False);
  Result := True;
end;

function ParseGifBuffer(Buf: PByte; BufLen: LongInt; var Info: TMetaImageProbeInfo): Boolean;
var
  W, H, Pos, SubLen, FrameCount, GceCount: LongInt;
  PackedByte, BlockId, ExtLabel: Byte;
  IsFirstSub: Boolean;
begin
  if BufLen < 13 then
    Exit(False);
  W := ReadU16LE(@Buf[6]);
  H := ReadU16LE(@Buf[8]);
  if (W <= 0) or (H <= 0) then
    Exit(False);
  Info.Format := META_IMG_FMT_GIF;
  Info.Width := W;
  Info.Height := H;
  Info.Flags := META_IMG_FLAG_VALID_HEADER or META_IMG_FLAG_HAS_ALPHA;

  PackedByte := Buf[10];
  Pos := 13;
  if (PackedByte and $80) <> 0 then
    Pos := Pos + (3 * (1 shl ((PackedByte and 7) + 1)));

  FrameCount := 0;
  GceCount := 0;
  while Pos < BufLen do
  begin
    BlockId := Buf[Pos];
    Inc(Pos);
    if BlockId = $3B then
      Break
    else if BlockId = $21 then
    begin
      if Pos >= BufLen then
        Break;
      ExtLabel := Buf[Pos];
      if ExtLabel = $F9 then
        Inc(GceCount);
      Inc(Pos);
      IsFirstSub := True;
      while Pos < BufLen do
      begin
        SubLen := Buf[Pos];
        Inc(Pos);
        if SubLen = 0 then
          Break;
        if (ExtLabel = $FF) and IsFirstSub and (SubLen = 11) and (Pos + 11 <= BufLen) then
        begin
          if MatchAppTag11(@Buf[Pos], 'NETSCAPE2.0') or MatchAppTag11(@Buf[Pos], 'ANIMEXTS1.0') then
            Info.Flags := Info.Flags or META_IMG_FLAG_ANIMATED;
        end;
        IsFirstSub := False;
        Pos := Pos + SubLen;
      end;
      if ((Info.Flags and META_IMG_FLAG_ANIMATED) <> 0) or (GceCount >= 2) then
      begin
        Info.Flags := Info.Flags or META_IMG_FLAG_ANIMATED;
        Break;
      end;
    end
    else if BlockId = $2C then
    begin
      Inc(FrameCount);
      if FrameCount >= 2 then
      begin
        Info.Flags := Info.Flags or META_IMG_FLAG_ANIMATED;
        Break;
      end;
      if Pos + 9 > BufLen then
        Break;
      PackedByte := Buf[Pos + 8];
      Pos := Pos + 9;
      if (PackedByte and $80) <> 0 then
        Pos := Pos + (3 * (1 shl ((PackedByte and 7) + 1)));
      if Pos >= BufLen then
        Break;
      Inc(Pos);
      while Pos < BufLen do
      begin
        SubLen := Buf[Pos];
        Inc(Pos);
        if SubLen = 0 then
          Break;
        Pos := Pos + SubLen;
      end;
    end
    else
      Break;
  end;
  Result := True;
end;

function ParseJpegBuffer(Buf: PByte; BufLen: LongInt; var Info: TMetaImageProbeInfo): Boolean;
var
  Pos, SegLen, W, H: LongInt;
  Marker: Byte;
begin
  if BufLen < 11 then
    Exit(False);
  Pos := 2;
  while Pos + 4 <= BufLen do
  begin
    if Buf[Pos] <> $FF then
    begin
      Inc(Pos);
      Continue;
    end;
    while (Pos < BufLen) and (Buf[Pos] = $FF) do
      Inc(Pos);
    if Pos >= BufLen then
      Break;
    Marker := Buf[Pos];
    Inc(Pos);
    if (Marker = 0) or (Marker = $01) or ((Marker >= $D0) and (Marker <= $D8)) then
      Continue;
    if (Marker = $D9) or (Marker = $DA) then
      Break;
    if Pos + 2 > BufLen then
      Break;
    SegLen := ReadU16BE(@Buf[Pos]);
    if SegLen < 2 then
      Break;
    if IsJpegSofMarker(Marker) then
    begin
      if (SegLen < 7) or (Pos + 7 > BufLen) then
        Break;
      H := ReadU16BE(@Buf[Pos + 3]);
      W := ReadU16BE(@Buf[Pos + 5]);
      if (W > 0) and (H > 0) then
      begin
        Info.Format := META_IMG_FMT_JPEG;
        Info.Width := W;
        Info.Height := H;
        Info.Flags := META_IMG_FLAG_VALID_HEADER;
        Exit(True);
      end;
      Break;
    end;
    Pos := Pos + SegLen;
  end;
  Result := False;
end;

function MetaProbeImageBuffer(
  Buf: PByte;
  BufLen: LongInt;
  out Info: TMetaImageProbeInfo
): Boolean;
begin
  ResetProbeInfo(Info);
  if (Buf = nil) or (BufLen < 10) then
    Exit(False);
  Info.FileSize := BufLen;

  if (BufLen >= 29) and
     (Buf[0] = $89) and (Buf[1] = $50) and (Buf[2] = $4E) and (Buf[3] = $47) and
     (Buf[4] = $0D) and (Buf[5] = $0A) and (Buf[6] = $1A) and (Buf[7] = $0A) then
    Exit(ParsePngBuffer(Buf, BufLen, Info));

  if (BufLen >= 30) and MatchTag4(@Buf[0], 'R', 'I', 'F', 'F') and MatchTag4(@Buf[8], 'W', 'E', 'B', 'P') then
    Exit(ParseWebpBuffer(Buf, BufLen, Info));

  if (BufLen >= 13) and (Buf[0] = Ord('G')) and (Buf[1] = Ord('I')) and (Buf[2] = Ord('F')) and
     (Buf[3] = Ord('8')) and ((Buf[4] = Ord('7')) or (Buf[4] = Ord('9'))) and (Buf[5] = Ord('a')) then
    Exit(ParseGifBuffer(Buf, BufLen, Info));

  if (BufLen >= 11) and (Buf[0] = $FF) and (Buf[1] = $D8) and (Buf[2] = $FF) then
    Exit(ParseJpegBuffer(Buf, BufLen, Info));

  Result := False;
end;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function ProbeJpegViaPread(Fd: LongInt; FileSize: Int64; var Info: TMetaImageProbeInfo): Boolean;
var
  Chunk: array[0..JPEG_SCAN_CHUNK - 1] of Byte;
  Off: Int64;
  Got: PtrInt;
  Steps, SegLen, W, H, I: LongInt;
  Marker: Byte;
begin
  Off := 2;
  Steps := 0;
  while (Steps < MAX_JPEG_MARKER_STEPS) and ((FileSize <= 0) or (Off + 4 <= FileSize)) do
  begin
    Inc(Steps);
    Got := c_pread(Fd, @Chunk[0], JPEG_SCAN_CHUNK, Off);
    if Got < 4 then
      Exit(False);
    I := 0;
    while (I < Got) and (Chunk[I] <> $FF) do
      Inc(I);
    if I >= Got then
    begin
      Off := Off + Got;
      Continue;
    end;
    while (I < Got) and (Chunk[I] = $FF) do
      Inc(I);
    if I >= Got then
    begin
      Off := Off + I - 1;
      Continue;
    end;
    Marker := Chunk[I];
    Inc(I);
    if (Marker = 0) or (Marker = $01) or ((Marker >= $D0) and (Marker <= $D8)) then
    begin
      Off := Off + I;
      Continue;
    end;
    if (Marker = $D9) or (Marker = $DA) then
      Exit(False);
    if I + 2 > Got then
    begin
      Off := Off + I - 2;
      Continue;
    end;
    SegLen := ReadU16BE(@Chunk[I]);
    if SegLen < 2 then
      Exit(False);
    if IsJpegSofMarker(Marker) then
    begin
      if SegLen < 7 then
        Exit(False);
      if I + 7 > Got then
      begin
        Got := c_pread(Fd, @Chunk[0], 16, Off + I);
        if Got < 7 then
          Exit(False);
        H := ReadU16BE(@Chunk[3]);
        W := ReadU16BE(@Chunk[5]);
      end
      else
      begin
        H := ReadU16BE(@Chunk[I + 3]);
        W := ReadU16BE(@Chunk[I + 5]);
      end;
      if (W > 0) and (H > 0) then
      begin
        Info.Format := META_IMG_FMT_JPEG;
        Info.Width := W;
        Info.Height := H;
        Info.Flags := META_IMG_FLAG_VALID_HEADER;
        Exit(True);
      end;
      Exit(False);
    end;
    Off := Off + I + SegLen;
  end;
  Result := False;
end;

procedure VerifyImageTailFd(Fd: LongInt; FileSize: Int64; const HeadBuf: PByte; HeadLen: LongInt; var Info: TMetaImageProbeInfo);
var
  Tail: array[0..63] of Byte;
  TailOff, ExpectedRiffEnd: Int64;
  TailWant: PtrUInt;
  Got: PtrInt;
  I: LongInt;
  Ok: Boolean;
begin
  if FileSize < 12 then
  begin
    Info.Flags := Info.Flags or META_IMG_FLAG_TRUNCATED;
    Exit;
  end;

  if Info.Format = META_IMG_FMT_WEBP then
  begin
    if HeadLen >= 12 then
    begin
      ExpectedRiffEnd := Int64(ReadU32LE(@HeadBuf[4])) + 8;
      if (ExpectedRiffEnd >= 20) and (FileSize >= ExpectedRiffEnd) then
        Info.Flags := Info.Flags or META_IMG_FLAG_TAIL_VERIFIED
      else
        Info.Flags := Info.Flags or META_IMG_FLAG_TRUNCATED;
    end;
    Exit;
  end;

  if FileSize > 64 then
  begin
    TailOff := FileSize - 64;
    TailWant := 64;
  end
  else
  begin
    TailOff := 0;
    TailWant := PtrUInt(FileSize);
  end;

  Got := c_pread(Fd, @Tail[0], TailWant, TailOff);
  if Got <= 0 then
  begin
    Info.Flags := Info.Flags or META_IMG_FLAG_TRUNCATED;
    Exit;
  end;

  Ok := False;
  if Info.Format = META_IMG_FMT_JPEG then
  begin
    for I := LongInt(Got) - 2 downto 0 do
    begin
      if (Tail[I] = $FF) and (Tail[I + 1] = $D9) then
      begin
        Ok := True;
        Break;
      end;
    end;
  end
  else if Info.Format = META_IMG_FMT_PNG then
  begin
    for I := LongInt(Got) - 8 downto 0 do
    begin
      if (Tail[I] = Ord('I')) and (Tail[I + 1] = Ord('E')) and
         (Tail[I + 2] = Ord('N')) and (Tail[I + 3] = Ord('D')) then
      begin
        Ok := True;
        Break;
      end;
    end;
  end
  else if Info.Format = META_IMG_FMT_GIF then
  begin
    for I := LongInt(Got) - 1 downto 0 do
    begin
      if Tail[I] = 0 then
        Continue;
      Ok := Tail[I] = $3B;
      Break;
    end;
  end;

  if Ok then
    Info.Flags := Info.Flags or META_IMG_FLAG_TAIL_VERIFIED
  else
    Info.Flags := Info.Flags or META_IMG_FLAG_TRUNCATED;
end;

function MetaProbeImageFd(
  Fd: LongInt;
  FileSize: Int64;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;
var
  Head: array[0..PROBE_HEAD_BYTES - 1] of Byte;
{$ifdef DARWIN}
  St: TDarwinProbeStat;
{$else}
  St: TLinuxProbeStat;
{$endif}
  EffectiveSize: Int64;
  Got: PtrInt;
  Parsed: Boolean;
begin
  ResetProbeInfo(Info);
  if Fd < 0 then
    Exit(False);
  EffectiveSize := FileSize;
  if EffectiveSize <= 0 then
  begin
    if c_fstat(Fd, @St) = 0 then
      EffectiveSize := St.st_size;
  end;
  Got := c_pread(Fd, @Head[0], PROBE_HEAD_BYTES, 0);
  if Got < 10 then
    Exit(False);

  Parsed := MetaProbeImageBuffer(@Head[0], LongInt(Got), Info);
  if (not Parsed) and (Got >= 4) and (Head[0] = $FF) and (Head[1] = $D8) and (Head[2] = $FF) then
  begin
    Parsed := ProbeJpegViaPread(Fd, EffectiveSize, Info);
  end;

  Info.FileSize := EffectiveSize;
  if not Parsed then
    Exit(False);

  if VerifyTail and (EffectiveSize > 0) then
    VerifyImageTailFd(Fd, EffectiveSize, @Head[0], LongInt(Got), Info);

  Result := True;
end;

function MetaProbeImagePath(
  PathUtf8: PByte;
  PathLen: LongInt;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;
var
  PathBuf: array[0..MAX_PROBE_PATH_BYTES] of AnsiChar;
  Fd: LongInt;
begin
  ResetProbeInfo(Info);
  if (PathUtf8 = nil) or (PathLen <= 0) or (PathLen > MAX_PROBE_PATH_BYTES) then
    Exit(False);
  RawCopyBytes(PathUtf8, @PathBuf[0], SizeInt(PathLen));
  PathBuf[PathLen] := #0;
{$ifdef DARWIN}
  Fd := c_open_ro(@PathBuf[0]);
{$else}
  Fd := c_open(@PathBuf[0], O_RDONLY, 0);
{$endif}
  if Fd < 0 then
    Exit(False);
  Result := MetaProbeImageFd(Fd, 0, VerifyTail, Info);
  c_close(Fd);
end;
{$else}
function MetaProbeImageFd(
  Fd: LongInt;
  FileSize: Int64;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;
begin
  ResetProbeInfo(Info);
  Result := (Fd < -1) and (FileSize < 0) and VerifyTail;
end;

function MetaProbeImagePath(
  PathUtf8: PByte;
  PathLen: LongInt;
  VerifyTail: Boolean;
  out Info: TMetaImageProbeInfo
): Boolean;
begin
  ResetProbeInfo(Info);
  Result := (PathUtf8 <> nil) and (PathLen < 0) and VerifyTail;
end;
{$endif}

{$ifdef DARWIN}
{$if SizeOf(TDarwinProbeStat) <> 144}
{$error TDarwinProbeStat must equal Darwin 64-bit struct stat size 144 bytes}
{$endif}
{$endif}

end.
