unit meta_local_scanner;

{$mode objfpc}{$H+}

interface

const
  META_SCANNER_FLAG_VALID_DIR = 1;
  META_SCANNER_FLAG_HAS_NOMEDIA = 2;

{$ifdef DARWIN}
  META_DARWIN_DIRENT_SIZE = 1048;
  META_DARWIN_DIRENT_DINO_OFFSET = 0;
  META_DARWIN_DIRENT_DSEEKOFF_OFFSET = 8;
  META_DARWIN_DIRENT_DRECLEN_OFFSET = 16;
  META_DARWIN_DIRENT_DNAMLEN_OFFSET = 18;
  META_DARWIN_DIRENT_DTYPE_OFFSET = 20;
  META_DARWIN_DIRENT_DNAME_OFFSET = 21;
  META_DARWIN_STAT_SIZE = 144;
  META_DARWIN_STAT_MODE_OFFSET = 4;
  META_DARWIN_STAT_MTIME_SEC_OFFSET = 48;
  META_DARWIN_STAT_SIZE_OFFSET = 96;
  META_DARWIN_AT_SYMLINK_NOFOLLOW = $0020;

type
  PDarwinDirent = ^TDarwinDirent;
  TDarwinDirent = packed record
    d_ino: QWord;
    d_seekoff: QWord;
    d_reclen: Word;
    d_namlen: Word;
    d_type: Byte;
    d_name: array[0..1023] of AnsiChar;
    d_pad: array[0..2] of Byte;
  end;

  TDarwinTimespec = packed record
    tv_sec: Int64;
    tv_nsec: Int64;
  end;

  TDarwinStat = packed record
    st_dev: LongInt;
    st_mode: Word;
    st_nlink: Word;
    st_ino: QWord;
    st_uid: LongWord;
    st_gid: LongWord;
    st_rdev: LongInt;
    __pad0: LongInt;
    st_atimespec: TDarwinTimespec;
    st_mtimespec: TDarwinTimespec;
    st_ctimespec: TDarwinTimespec;
    st_birthtimespec: TDarwinTimespec;
    st_size: Int64;
    st_blocks: Int64;
    st_blksize: LongInt;
    st_flags: LongWord;
    st_gen: LongWord;
    st_lspare: LongInt;
    st_qspare: array[0..1] of Int64;
  end;
{$endif}

type
  TMetaScanBuffer = record
    Data: PByte;
    Len: LongInt;
    Cap: LongInt;
  end;

function MetaScanAlloc(Bytes: PtrUInt): Pointer;
procedure MetaScanFree(P: Pointer);
procedure MetaScanBufFree(var Buf: TMetaScanBuffer);
function MetaListDownloadRootDirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
function MetaScanGalleryDirsBatch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;

function MetaScannerParseIdMarker(P: PAnsiChar; Len: LongInt): LongInt;
function MetaScannerParsePageNumber(P: PAnsiChar; Len: LongInt): LongInt;
function MetaScannerIsCoverName(P: PAnsiChar; Len: LongInt): Boolean;

implementation

const
  DT_UNKNOWN = 0;
  DT_DIR = 4;
  DT_REG = 8;
  DT_LNK = 10;

  S_IFMT = $F000;
  S_IFDIR = $4000;
  S_IFREG = $8000;

  O_RDONLY = 0;

  MAX_PATH_BYTES = 4095;
  MAX_NOMEDIA_BYTES = 262144;
  MAX_PAGES_PER_GALLERY = 16384;

{$ifdef ANDROID}
type
  PAndroidDirent = ^TAndroidDirent;
  TAndroidDirent = packed record
    d_ino: QWord;
    d_off: Int64;
    d_reclen: Word;
    d_type: Byte;
    d_name: array[0..255] of AnsiChar;
    d_pad: array[0..4] of Byte;
  end;

{$ifdef CPUAARCH64}
  TAndroidStat = packed record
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
  {$ifdef CPUARM}
  TAndroidStat = packed record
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
{$endif}

{$if defined(ANDROID) or defined(DARWIN)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
function c_realloc(P: Pointer; Size: PtrUInt): Pointer; cdecl; external 'c' name 'realloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_opendir(Path: PAnsiChar): Pointer; cdecl; external 'c' name 'opendir';
{$ifdef DARWIN}
function c_readdir(Dir: Pointer): PDarwinDirent; cdecl; external 'c' name 'readdir';
{$else}
function c_readdir(Dir: Pointer): PAndroidDirent; cdecl; external 'c' name 'readdir';
{$endif}
function c_closedir(Dir: Pointer): LongInt; cdecl; external 'c' name 'closedir';
function c_dirfd(Dir: Pointer): LongInt; cdecl; external 'c' name 'dirfd';
function c_fstat(Fd: LongInt; StatBuf: Pointer): LongInt; cdecl; external 'c' name 'fstat';
function c_fstatat(DirFd: LongInt; Path: PAnsiChar; StatBuf: Pointer; Flags: LongInt): LongInt; cdecl; external 'c' name 'fstatat';
function c_openat(DirFd: LongInt; Path: PAnsiChar; Flags: LongInt; Mode: LongWord): LongInt; cdecl; external 'c' name 'openat';
function c_read(Fd: LongInt; Buf: Pointer; Count: PtrUInt): PtrInt; cdecl; external 'c' name 'read';
function c_close(Fd: LongInt): LongInt; cdecl; external 'c' name 'close';
{$endif}

type
  TPageRec = record
    PageNum: LongInt;
    NameOff: LongInt;
    NameLen: Word;
  end;
  PPageRec = ^TPageRec;

function RawAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(DARWIN)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

function RawRealloc(P: Pointer; Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(DARWIN)}
  Result := c_realloc(P, Bytes);
{$else}
  Result := ReallocMem(P, Bytes);
{$endif}
end;

procedure RawFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(DARWIN)}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

procedure RawCopyBytes(Src, Dst: PByte; Count: LongInt); inline;
var
  I: LongInt;
begin
  if (Count <= 0) or (Src = nil) or (Dst = nil) then
    Exit;
{$if defined(ANDROID) or defined(DARWIN)}
  c_memcpy(Dst, Src, PtrUInt(Count));
{$else}
  for I := 0 to Count - 1 do
    Dst[I] := Src[I];
{$endif}
end;

function MetaScanAlloc(Bytes: PtrUInt): Pointer;
begin
  Result := RawAlloc(Bytes);
end;

procedure MetaScanFree(P: Pointer);
begin
  RawFree(P);
end;

procedure MetaScanBufFree(var Buf: TMetaScanBuffer);
begin
  RawFree(Buf.Data);
  Buf.Data := nil;
  Buf.Len := 0;
  Buf.Cap := 0;
end;

function BufEnsure(var Buf: TMetaScanBuffer; Extra: LongInt): Boolean;
var
  Need, NewCap: LongInt;
  NewPtr: PByte;
begin
  if Extra <= 0 then
    Exit(True);
  if Buf.Len > High(LongInt) - Extra then
    Exit(False);
  Need := Buf.Len + Extra;
  if Need <= Buf.Cap then
    Exit(True);
  NewCap := Buf.Cap;
  if NewCap < 4096 then
    NewCap := 4096;
  while NewCap < Need do
  begin
    if NewCap > High(LongInt) div 2 then
    begin
      NewCap := Need;
      Break;
    end;
    NewCap := NewCap * 2;
  end;
  NewPtr := PByte(RawRealloc(Buf.Data, PtrUInt(NewCap)));
  if NewPtr = nil then
    Exit(False);
  Buf.Data := NewPtr;
  Buf.Cap := NewCap;
  Result := True;
end;

function BufWriteByte(var Buf: TMetaScanBuffer; V: Byte): Boolean; inline;
begin
  if not BufEnsure(Buf, 1) then
    Exit(False);
  Buf.Data[Buf.Len] := V;
  Inc(Buf.Len);
  Result := True;
end;

function BufWriteU16(var Buf: TMetaScanBuffer; V: Word): Boolean; inline;
begin
  if not BufEnsure(Buf, 2) then
    Exit(False);
  Buf.Data[Buf.Len] := Byte(V and $FF);
  Buf.Data[Buf.Len + 1] := Byte((V shr 8) and $FF);
  Inc(Buf.Len, 2);
  Result := True;
end;

function BufWriteI32(var Buf: TMetaScanBuffer; V: LongInt): Boolean; inline;
var
  U: LongWord;
begin
  if not BufEnsure(Buf, 4) then
    Exit(False);
  U := LongWord(V);
  Buf.Data[Buf.Len] := Byte(U and $FF);
  Buf.Data[Buf.Len + 1] := Byte((U shr 8) and $FF);
  Buf.Data[Buf.Len + 2] := Byte((U shr 16) and $FF);
  Buf.Data[Buf.Len + 3] := Byte((U shr 24) and $FF);
  Inc(Buf.Len, 4);
  Result := True;
end;

procedure BufPatchI32(var Buf: TMetaScanBuffer; Offset: LongInt; V: LongInt); inline;
var
  U: LongWord;
begin
  U := LongWord(V);
  Buf.Data[Offset] := Byte(U and $FF);
  Buf.Data[Offset + 1] := Byte((U shr 8) and $FF);
  Buf.Data[Offset + 2] := Byte((U shr 16) and $FF);
  Buf.Data[Offset + 3] := Byte((U shr 24) and $FF);
end;

function BufWriteI64(var Buf: TMetaScanBuffer; V: Int64): Boolean; inline;
var
  U: QWord;
  I: LongInt;
begin
  if not BufEnsure(Buf, 8) then
    Exit(False);
  U := QWord(V);
  for I := 0 to 7 do
    Buf.Data[Buf.Len + I] := Byte((U shr (I * 8)) and $FF);
  Inc(Buf.Len, 8);
  Result := True;
end;

function BufWriteBytes(var Buf: TMetaScanBuffer; Src: PByte; Count: LongInt): Boolean; inline;
begin
  if Count <= 0 then
    Exit(True);
  if not BufEnsure(Buf, Count) then
    Exit(False);
  RawCopyBytes(Src, @Buf.Data[Buf.Len], Count);
  Inc(Buf.Len, Count);
  Result := True;
end;

function AsciiLowerByte(B: Byte): Byte; inline;
begin
  if (B >= Ord('A')) and (B <= Ord('Z')) then
    Result := B + 32
  else
    Result := B;
end;

function CStrLenBounded(P: PAnsiChar; MaxLen: LongInt): LongInt; inline;
var
  I: LongInt;
begin
  I := 0;
  while (I < MaxLen) and (P[I] <> #0) do
    Inc(I);
  Result := I;
end;

function IsDotOrDotDot(P: PAnsiChar; Len: LongInt): Boolean; inline;
begin
  if Len = 1 then
    Exit(P[0] = '.');
  if Len = 2 then
    Exit((P[0] = '.') and (P[1] = '.'));
  Result := False;
end;

function IsNomediaName(P: PAnsiChar; Len: LongInt): Boolean; inline;
begin
  Result := (Len = 8) and
    (P[0] = '.') and (P[1] = 'n') and (P[2] = 'o') and (P[3] = 'm') and
    (P[4] = 'e') and (P[5] = 'd') and (P[6] = 'i') and (P[7] = 'a');
end;

function ParseIdMarkerAscii(P: PAnsiChar; Len: LongInt): LongInt; inline;
var
  I, Digit, Value: LongInt;
begin
  if (P = nil) or (Len < 2) or (Len > 10) or (P[0] <> '.') then
    Exit(-1);
  Value := 0;
  for I := 1 to Len - 1 do
  begin
    Digit := Ord(P[I]) - Ord('0');
    if (Digit < 0) or (Digit > 9) then
      Exit(-1);
    if Value > (High(LongInt) - Digit) div 10 then
      Exit(-1);
    Value := Value * 10 + Digit;
  end;
  if Value > 0 then
    Result := Value
  else
    Result := -1;
end;

function IsSupportedImageExtAscii(P: PAnsiChar; ExtStart, Len: LongInt): Boolean; inline;
var
  ExtLen: LongInt;
  B0, B1, B2, B3: Byte;
begin
  ExtLen := Len - ExtStart;
  if ExtLen = 3 then
  begin
    B0 := AsciiLowerByte(Byte(P[ExtStart]));
    B1 := AsciiLowerByte(Byte(P[ExtStart + 1]));
    B2 := AsciiLowerByte(Byte(P[ExtStart + 2]));
    Result :=
      ((B0 = Ord('j')) and (B1 = Ord('p')) and (B2 = Ord('g'))) or
      ((B0 = Ord('p')) and (B1 = Ord('n')) and (B2 = Ord('g'))) or
      ((B0 = Ord('g')) and (B1 = Ord('i')) and (B2 = Ord('f')));
    Exit;
  end;
  if ExtLen = 4 then
  begin
    B0 := AsciiLowerByte(Byte(P[ExtStart]));
    B1 := AsciiLowerByte(Byte(P[ExtStart + 1]));
    B2 := AsciiLowerByte(Byte(P[ExtStart + 2]));
    B3 := AsciiLowerByte(Byte(P[ExtStart + 3]));
    Result :=
      ((B0 = Ord('w')) and (B1 = Ord('e')) and (B2 = Ord('b')) and (B3 = Ord('p'))) or
      ((B0 = Ord('j')) and (B1 = Ord('p')) and (B2 = Ord('e')) and (B3 = Ord('g')));
    Exit;
  end;
  Result := False;
end;

function ParsePageNumberAscii(P: PAnsiChar; Len: LongInt): LongInt; inline;
var
  Dot, I, Digit, Value: LongInt;
begin
  if (P = nil) or (Len <= 0) then
    Exit(-1);
  Dot := Len - 1;
  while (Dot >= 0) and (P[Dot] <> '.') do
    Dec(Dot);
  if (Dot <= 0) or (Dot >= Len - 1) or (Dot > 9) then
    Exit(-1);
  if not IsSupportedImageExtAscii(P, Dot + 1, Len) then
    Exit(-1);
  Value := 0;
  for I := 0 to Dot - 1 do
  begin
    Digit := Ord(P[I]) - Ord('0');
    if (Digit < 0) or (Digit > 9) then
      Exit(-1);
    Value := Value * 10 + Digit;
  end;
  if Value > 0 then
    Result := Value
  else
    Result := -1;
end;

function IsCoverNameAscii(P: PAnsiChar; Len: LongInt): Boolean; inline;
begin
  if (P = nil) or (Len < 9) or (Len > 10) then
    Exit(False);
  if (AsciiLowerByte(Byte(P[0])) <> Ord('c')) or
     (AsciiLowerByte(Byte(P[1])) <> Ord('o')) or
     (AsciiLowerByte(Byte(P[2])) <> Ord('v')) or
     (AsciiLowerByte(Byte(P[3])) <> Ord('e')) or
     (AsciiLowerByte(Byte(P[4])) <> Ord('r')) or
     (P[5] <> '.') then
    Exit(False);
  Result := IsSupportedImageExtAscii(P, 6, Len);
end;

function MetaScannerParseIdMarker(P: PAnsiChar; Len: LongInt): LongInt;
begin
  Result := ParseIdMarkerAscii(P, Len);
end;

function MetaScannerParsePageNumber(P: PAnsiChar; Len: LongInt): LongInt;
begin
  Result := ParsePageNumberAscii(P, Len);
end;

function MetaScannerIsCoverName(P: PAnsiChar; Len: LongInt): Boolean;
begin
  Result := IsCoverNameAscii(P, Len);
end;

procedure SortPageRecs(Recs: PPageRec; Count: LongInt);
var
  I, J, Gap: LongInt;
  Tmp: TPageRec;
  Sorted: Boolean;
begin
  if Count <= 1 then
    Exit;
  Sorted := True;
  for I := 1 to Count - 1 do
  begin
    if Recs[I].PageNum < Recs[I - 1].PageNum then
    begin
      Sorted := False;
      Break;
    end;
  end;
  if Sorted then
    Exit;

  Gap := Count shr 1;
  while Gap > 0 do
  begin
    for I := Gap to Count - 1 do
    begin
      Tmp := Recs[I];
      J := I;
      while (J >= Gap) and (Recs[J - Gap].PageNum > Tmp.PageNum) do
      begin
        Recs[J] := Recs[J - Gap];
        Dec(J, Gap);
      end;
      Recs[J] := Tmp;
    end;
    Gap := Gap shr 1;
  end;
end;

{$if defined(ANDROID) or defined(DARWIN)}
{$ifdef DARWIN}
type
  PPosixDirent = PDarwinDirent;
  TPosixStat = TDarwinStat;

function ExtractStatMtimeSec(const St: TDarwinStat): Int64; inline;
begin
  Result := St.st_mtimespec.tv_sec;
end;

function ExtractDirentNameLen(Entry: PDarwinDirent): LongInt; inline;
var
  L: LongInt;
begin
  L := LongInt(Entry^.d_namlen);
  if (L <= 0) or (L > 1023) then
    Result := CStrLenBounded(@Entry^.d_name[0], 1023)
  else
    Result := CStrLenBounded(@Entry^.d_name[0], L);
end;
{$else}
type
  PPosixDirent = PAndroidDirent;
  TPosixStat = TAndroidStat;

function ExtractStatMtimeSec(const St: TAndroidStat): Int64; inline;
begin
{$ifdef CPUAARCH64}
  Result := St.st_mtim_sec;
{$else}
  Result := Int64(St.st_mtim_sec);
{$endif}
end;

function ExtractDirentNameLen(Entry: PAndroidDirent): LongInt; inline;
begin
  Result := CStrLenBounded(@Entry^.d_name[0], 255);
end;
{$endif}

function MetaListDownloadRootDirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
var
  PathBuf: array[0..MAX_PATH_BYTES] of AnsiChar;
  Dir: Pointer;
  DirFd: LongInt;
  Entry: PPosixDirent;
  NamePtr: PAnsiChar;
  NameLen: LongInt;
  St: TPosixStat;
  EntryCount: LongInt;
  IsDir: Boolean;
  MtimeSec: Int64;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  if (RootPathUtf8 = nil) or (RootPathLen <= 0) or (RootPathLen > MAX_PATH_BYTES) then
    Exit(False);

  RawCopyBytes(RootPathUtf8, @PathBuf[0], RootPathLen);
  PathBuf[RootPathLen] := #0;

  Dir := c_opendir(@PathBuf[0]);
  if Dir = nil then
    Exit(False);

  if not BufWriteI32(OutBuf, 0) then
  begin
    c_closedir(Dir);
    MetaScanBufFree(OutBuf);
    Exit(False);
  end;

  DirFd := c_dirfd(Dir);
  EntryCount := 0;
  Entry := c_readdir(Dir);
  while Entry <> nil do
  begin
    NamePtr := @Entry^.d_name[0];
    NameLen := ExtractDirentNameLen(Entry);
    if (NameLen > 0) and (not IsDotOrDotDot(NamePtr, NameLen)) then
    begin
      IsDir := False;
      MtimeSec := 0;
      if Entry^.d_type = DT_DIR then
      begin
        IsDir := True;
        if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @St, 0) = 0) then
          MtimeSec := ExtractStatMtimeSec(St);
      end
      else if (Entry^.d_type = DT_UNKNOWN) or (Entry^.d_type = DT_LNK) then
      begin
        if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @St, 0) = 0) then
        begin
          if (LongWord(St.st_mode) and S_IFMT) = S_IFDIR then
          begin
            IsDir := True;
            MtimeSec := ExtractStatMtimeSec(St);
          end;
        end;
      end;

      if IsDir then
      begin
        if (not BufWriteU16(OutBuf, Word(NameLen))) or
           (not BufWriteBytes(OutBuf, PByte(NamePtr), NameLen)) or
           (not BufWriteI64(OutBuf, MtimeSec)) then
        begin
          c_closedir(Dir);
          MetaScanBufFree(OutBuf);
          Exit(False);
        end;
        Inc(EntryCount);
      end;
    end;
    Entry := c_readdir(Dir);
  end;

  c_closedir(Dir);
  BufPatchI32(OutBuf, 0, EntryCount);
  Result := True;
end;

function MetaScanGalleryDirsBatch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
var
  PathBuf: array[0..MAX_PATH_BYTES] of AnsiChar;
  CoverBuf: array[0..255] of Byte;
  CoverLen: LongInt;
  NomediaBuf: PByte;
  NomediaLen: LongInt;
  Pages: PPageRec;
  PagesCap, PageCount: LongInt;
  PageNames: TMetaScanBuffer;
  Idx, PathStart, PathEnd, PathLen, I: LongInt;
  Dir: Pointer;
  DirFd, FileFd: LongInt;
  DirSt, EntrySt, NoSt: TPosixStat;
  Entry: PPosixDirent;
  NamePtr: PAnsiChar;
  NameLen: LongInt;
  Flags: Byte;
  DirMtimeSec, NomediaMtimeSec: Int64;
  DetectedId, ParsedId, PageNum: LongInt;
  IsReg: Boolean;
  TotalRead, ChunkRead: PtrInt;
  NewCap: LongInt;
  NewPages: PPageRec;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  if (PathsConcatUtf8 = nil) or (PathOffsets = nil) or (BatchCount <= 0) or (PathsBytesLen < 0) then
    Exit(False);

  if not BufWriteI32(OutBuf, BatchCount) then
    Exit(False);

  NomediaBuf := PByte(RawAlloc(MAX_NOMEDIA_BYTES));
  if NomediaBuf = nil then
  begin
    MetaScanBufFree(OutBuf);
    Exit(False);
  end;

  PagesCap := 128;
  Pages := PPageRec(RawAlloc(PtrUInt(PagesCap) * SizeOf(TPageRec)));
  if Pages = nil then
  begin
    RawFree(NomediaBuf);
    MetaScanBufFree(OutBuf);
    Exit(False);
  end;

  PageNames.Data := nil;
  PageNames.Len := 0;
  PageNames.Cap := 0;

  Result := True;
  for Idx := 0 to BatchCount - 1 do
  begin
    PathStart := PathOffsets[Idx];
    PathEnd := PathOffsets[Idx + 1];
    PathLen := PathEnd - PathStart;
    Flags := 0;
    DirMtimeSec := 0;
    NomediaMtimeSec := 0;
    DetectedId := -1;
    CoverLen := 0;
    NomediaLen := 0;
    PageCount := 0;
    PageNames.Len := 0;

    if (PathStart >= 0) and (PathEnd >= PathStart) and (PathEnd <= PathsBytesLen) and
       (PathLen > 0) and (PathLen <= MAX_PATH_BYTES) then
    begin
      RawCopyBytes(@PathsConcatUtf8[PathStart], @PathBuf[0], PathLen);
      PathBuf[PathLen] := #0;
      Dir := c_opendir(@PathBuf[0]);
      if Dir <> nil then
      begin
        Flags := META_SCANNER_FLAG_VALID_DIR;
        DirFd := c_dirfd(Dir);
        if (DirFd >= 0) and (c_fstat(DirFd, @DirSt) = 0) then
          DirMtimeSec := ExtractStatMtimeSec(DirSt);

        Entry := c_readdir(Dir);
        while Entry <> nil do
        begin
          NamePtr := @Entry^.d_name[0];
          NameLen := ExtractDirentNameLen(Entry);
          if (NameLen > 0) and (not IsDotOrDotDot(NamePtr, NameLen)) then
          begin
            IsReg := False;
            if Entry^.d_type = DT_REG then
              IsReg := True
            else if (Entry^.d_type = DT_UNKNOWN) or (Entry^.d_type = DT_LNK) then
            begin
              if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @EntrySt, 0) = 0) then
                IsReg := (LongWord(EntrySt.st_mode) and S_IFMT) = S_IFREG;
            end;

            if IsReg then
            begin
              if IsNomediaName(NamePtr, NameLen) then
              begin
                Flags := Flags or META_SCANNER_FLAG_HAS_NOMEDIA;
                if DirFd >= 0 then
                begin
                  FileFd := c_openat(DirFd, NamePtr, O_RDONLY, 0);
                  if FileFd >= 0 then
                  begin
                    if c_fstat(FileFd, @NoSt) = 0 then
                      NomediaMtimeSec := ExtractStatMtimeSec(NoSt);
                    TotalRead := 0;
                    while TotalRead < MAX_NOMEDIA_BYTES do
                    begin
                      ChunkRead := c_read(FileFd, @NomediaBuf[TotalRead], PtrUInt(MAX_NOMEDIA_BYTES - TotalRead));
                      if ChunkRead <= 0 then
                        Break;
                      Inc(TotalRead, ChunkRead);
                    end;
                    NomediaLen := LongInt(TotalRead);
                    c_close(FileFd);
                  end;
                end;
              end
              else
              begin
                ParsedId := ParseIdMarkerAscii(NamePtr, NameLen);
                if ParsedId > 0 then
                begin
                  DetectedId := ParsedId;
                end
                else
                begin
                  PageNum := ParsePageNumberAscii(NamePtr, NameLen);
                  if PageNum > 0 then
                  begin
                    if PageCount < MAX_PAGES_PER_GALLERY then
                    begin
                      if PageCount >= PagesCap then
                      begin
                        NewCap := PagesCap * 2;
                        NewPages := PPageRec(RawRealloc(Pages, PtrUInt(NewCap) * SizeOf(TPageRec)));
                        if NewPages <> nil then
                        begin
                          Pages := NewPages;
                          PagesCap := NewCap;
                        end;
                      end;
                      if (PageCount < PagesCap) and BufWriteBytes(PageNames, PByte(NamePtr), NameLen) then
                      begin
                        Pages[PageCount].PageNum := PageNum;
                        Pages[PageCount].NameOff := PageNames.Len - NameLen;
                        Pages[PageCount].NameLen := Word(NameLen);
                        Inc(PageCount);
                      end;
                    end;
                  end
                  else if (CoverLen = 0) and IsCoverNameAscii(NamePtr, NameLen) then
                  begin
                    RawCopyBytes(PByte(NamePtr), @CoverBuf[0], NameLen);
                    CoverLen := NameLen;
                  end;
                end;
              end;
            end;
          end;
          Entry := c_readdir(Dir);
        end;
        c_closedir(Dir);
      end;
    end;

    if PageCount > 1 then
      SortPageRecs(Pages, PageCount);

    if (not BufWriteByte(OutBuf, Flags)) or
       (not BufWriteI64(OutBuf, DirMtimeSec)) or
       (not BufWriteI64(OutBuf, NomediaMtimeSec)) or
       (not BufWriteI32(OutBuf, DetectedId)) or
       (not BufWriteU16(OutBuf, Word(CoverLen))) or
       (not BufWriteBytes(OutBuf, @CoverBuf[0], CoverLen)) or
       (not BufWriteI32(OutBuf, NomediaLen)) or
       (not BufWriteBytes(OutBuf, NomediaBuf, NomediaLen)) or
       (not BufWriteI32(OutBuf, PageCount)) then
    begin
      Result := False;
      Break;
    end;

    for I := 0 to PageCount - 1 do
    begin
      if (not BufWriteI32(OutBuf, Pages[I].PageNum)) or
         (not BufWriteU16(OutBuf, Pages[I].NameLen)) or
         (not BufWriteBytes(OutBuf, @PageNames.Data[Pages[I].NameOff], Pages[I].NameLen)) then
      begin
        Result := False;
        Break;
      end;
    end;
    if not Result then
      Break;
  end;

  MetaScanBufFree(PageNames);
  RawFree(Pages);
  RawFree(NomediaBuf);
  if not Result then
    MetaScanBufFree(OutBuf);
end;

{$else}
function MetaListDownloadRootDirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  Result := (RootPathUtf8 <> nil) and (RootPathLen < 0);
end;

function MetaScanGalleryDirsBatch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  Result := (PathsConcatUtf8 <> nil) and (PathsBytesLen < 0) and (PathOffsets <> nil) and (BatchCount < 0);
end;
{$endif}

{$ifdef DARWIN}
initialization
  {$if SizeOf(TDarwinDirent) <> META_DARWIN_DIRENT_SIZE}
    {$fatal TDarwinDirent size mismatch against Apple Darwin arm64 dirent}
  {$endif}
  {$if SizeOf(TDarwinStat) <> META_DARWIN_STAT_SIZE}
    {$fatal TDarwinStat size mismatch against Apple Darwin arm64 stat}
  {$endif}
{$endif}

end.
