unit meta_local_scanner;

{$mode objfpc}{$H-}
{$R-}{$Q-}{$S-}{$I-}
{$IMPLICITEXCEPTIONS OFF}

interface

const
  META_SCANNER_FLAG_VALID_DIR = 1;
  META_SCANNER_FLAG_HAS_NOMEDIA = 2;
  META_SCANNER_FLAG_ACCESS_ERROR = 4;

  META_ROOT_OK_WITH_ENTRIES = 1;
  META_ROOT_OK_EMPTY = 2;
  META_ROOT_MISSING = 3;
  META_ROOT_ACCESS_DENIED = 4;

  META_ERRNO_EPERM = 1;
  META_ERRNO_ENOENT = 2;
  META_ERRNO_EINTR = 4;
  META_ERRNO_EIO = 5;
  META_ERRNO_EACCES = 13;
  META_ERRNO_EBUSY = 16;
  META_ERRNO_ENOTDIR = 20;
  META_ERRNO_EROFS = 30;
{$ifdef DARWIN}
  META_ERRNO_ENOTCONN = 57;
{$else}
  META_ERRNO_ENOTCONN = 107;
{$endif}

{$ifdef DARWIN}
  META_DARWIN_DIRENT_SIZE = 1048;
  META_DARWIN_STAT_SIZE = 144;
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
  ProbeHeaders: Boolean;
  out OutBuf: TMetaScanBuffer
): Boolean;

function MetaScannerParseIdMarker(P: PAnsiChar; Len: LongInt): LongInt;
function MetaScannerParsePageNumber(P: PAnsiChar; Len: LongInt): LongInt;
function MetaScannerIsCoverName(P: PAnsiChar; Len: LongInt): Boolean;

implementation

uses
  meta_img_probe;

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

function AsciiLowerByte(B: Byte): Byte; inline;
begin
  if (B >= Ord('A')) and (B <= Ord('Z')) then
    Result := B + 32
  else
    Result := B;
end;

function ParseIdMarkerAscii(P: PAnsiChar; Len: LongInt): LongInt; inline;
var
  I, Digit, Value: LongInt;
begin
  if (Len < 2) or (Len > 10) or (P[0] <> '.') then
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
  if (Len < 9) or (Len > 10) then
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
  if P = nil then
    Exit(-1);
  Result := ParseIdMarkerAscii(P, Len);
end;

function MetaScannerParsePageNumber(P: PAnsiChar; Len: LongInt): LongInt;
begin
  if P = nil then
    Exit(-1);
  Result := ParsePageNumberAscii(P, Len);
end;

function MetaScannerIsCoverName(P: PAnsiChar; Len: LongInt): Boolean;
begin
  if P = nil then
    Exit(False);
  Result := IsCoverNameAscii(P, Len);
end;

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
type
{$ifdef DARWIN}
  PDarwinDirent = ^TDarwinDirent;
  TDarwinDirent = record
    d_ino: QWord;
    d_seekoff: QWord;
    d_reclen: Word;
    d_namlen: Word;
    d_type: Byte;
    d_name: array[0..1023] of AnsiChar;
  end;

  TDarwinStat = record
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
  PDarwinDirent = ^TAndroidDirent;
  TAndroidDirent = packed record
    d_ino: QWord;
    d_off: Int64;
    d_reclen: Word;
    d_type: Byte;
    d_name: array[0..255] of AnsiChar;
    d_pad: array[0..4] of Byte;
  end;

  TDarwinStat = record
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
    st_atime_sec: Int64;
    st_atime_nsec: Int64;
    st_mtime_sec: Int64;
    st_mtime_nsec: Int64;
    st_ctime_sec: Int64;
    st_ctime_nsec: Int64;
    __unused4: LongWord;
    __unused5: LongWord;
  end;
{$endif}

function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
function c_realloc(P: Pointer; Size: PtrUInt): Pointer; cdecl; external 'c' name 'realloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
function c_memcpy(Dst: Pointer; Src: Pointer; N: PtrUInt): Pointer; cdecl; external 'c' name 'memcpy';
function c_opendir(Path: PAnsiChar): Pointer; cdecl; external 'c' name 'opendir';
function c_readdir(Dir: Pointer): PDarwinDirent; cdecl; external 'c' name 'readdir';
function c_closedir(Dir: Pointer): LongInt; cdecl; external 'c' name 'closedir';
function c_dirfd(Dir: Pointer): LongInt; cdecl; external 'c' name 'dirfd';
function c_fstat(Fd: LongInt; StatBuf: Pointer): LongInt; cdecl; external 'c' name 'fstat';
function c_fstatat(DirFd: LongInt; Path: PAnsiChar; StatBuf: Pointer; Flags: LongInt): LongInt; cdecl; external 'c' name 'fstatat';
{$ifdef DARWIN}
function c_openat_ro(DirFd: LongInt; Path: PAnsiChar): LongInt; cdecl; external 'c' name 'meta_darwin_openat_ro';
{$else}
function c_openat(DirFd: LongInt; Path: PAnsiChar; Flags: LongInt; Mode: LongWord): LongInt; cdecl; external 'c' name 'openat';
{$endif}
function c_read(Fd: LongInt; Buf: Pointer; Count: PtrUInt): PtrInt; cdecl; external 'c' name 'read';
function c_close(Fd: LongInt): LongInt; cdecl; external 'c' name 'close';
{$ifdef DARWIN}
function c_errno_ptr: PLongInt; cdecl; external 'c' name '__error';
{$else}
function c_errno_ptr: PLongInt; cdecl; external 'c' name '__errno';
{$endif}
{$endif}

type
  TPageRec = record
    PageNum: LongInt;
    NameOff: LongInt;
    NameLen: Word;
    ImgW: Word;
    ImgH: Word;
  end;
  PPageRec = ^TPageRec;

function RawAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

function RawRealloc(P: Pointer; Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
  Result := c_realloc(P, Bytes);
{$else}
  ReallocMem(P, Bytes);
  Result := P;
{$endif}
end;

procedure RawFree(P: Pointer); inline;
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

function BufWriteByte(var Buf: TMetaScanBuffer; V: Byte): Boolean;
begin
  if not BufEnsure(Buf, 1) then
    Exit(False);
  Buf.Data[Buf.Len] := V;
  Inc(Buf.Len);
  Result := True;
end;

function BufWriteU16(var Buf: TMetaScanBuffer; V: Word): Boolean;
begin
  if not BufEnsure(Buf, 2) then
    Exit(False);
  Buf.Data[Buf.Len] := Byte(V and $FF);
  Buf.Data[Buf.Len + 1] := Byte((V shr 8) and $FF);
  Inc(Buf.Len, 2);
  Result := True;
end;

function BufWriteI32(var Buf: TMetaScanBuffer; V: LongInt): Boolean;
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

procedure BufPatchI32(var Buf: TMetaScanBuffer; Offset: LongInt; V: LongInt);
var
  U: LongWord;
begin
  U := LongWord(V);
  Buf.Data[Offset] := Byte(U and $FF);
  Buf.Data[Offset + 1] := Byte((U shr 8) and $FF);
  Buf.Data[Offset + 2] := Byte((U shr 16) and $FF);
  Buf.Data[Offset + 3] := Byte((U shr 24) and $FF);
end;

function BufWriteI64(var Buf: TMetaScanBuffer; V: Int64): Boolean;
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

function BufWriteBytes(var Buf: TMetaScanBuffer; Src: PByte; Count: LongInt): Boolean;
begin
  if Count <= 0 then
    Exit(True);
  if not BufEnsure(Buf, Count) then
    Exit(False);
  RawCopyBytes(Src, @Buf.Data[Buf.Len], SizeInt(Count));
  Inc(Buf.Len, Count);
  Result := True;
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

{$if defined(ANDROID) or defined(UNIX) or defined(DARWIN)}
function ReadPosixErrno: LongInt; inline;
var
  P: PLongInt;
begin
  P := c_errno_ptr;
  if P <> nil then
    Result := P^
  else
    Result := 0;
end;

procedure ClearPosixErrno; inline;
var
  P: PLongInt;
begin
  P := c_errno_ptr;
  if P <> nil then
    P^ := 0;
end;

function ExtractDirentNameLen(Entry: PDarwinDirent): LongInt; inline;
begin
{$ifdef DARWIN}
  Result := Entry^.d_namlen;
  if Result > 1023 then
    Result := CStrLenBounded(@Entry^.d_name[0], 1023);
{$else}
  Result := CStrLenBounded(@Entry^.d_name[0], 255);
{$endif}
end;

function MetaListDownloadRootDirs(
  RootPathUtf8: PByte;
  RootPathLen: LongInt;
  out OutBuf: TMetaScanBuffer
): Boolean;
var
  PathBuf: array[0..MAX_PATH_BYTES] of AnsiChar;
  Dir: Pointer;
  DirFd: LongInt;
  Entry: PDarwinDirent;
  NamePtr: PAnsiChar;
  NameLen: LongInt;
  St: TDarwinStat;
  EntryCount, OpenErr, ReadErr, RootStatus: LongInt;
  IsDir: Boolean;
  MtimeSec: Int64;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  if (RootPathUtf8 = nil) or (RootPathLen <= 0) or (RootPathLen > MAX_PATH_BYTES) then
    Exit(False);

  RawCopyBytes(RootPathUtf8, @PathBuf[0], SizeInt(RootPathLen));
  PathBuf[RootPathLen] := #0;

  if (not BufWriteI32(OutBuf, 0)) or
     (not BufWriteI32(OutBuf, 0)) or
     (not BufWriteI32(OutBuf, 0)) then
  begin
    MetaScanBufFree(OutBuf);
    Exit(False);
  end;

  ClearPosixErrno;
  Dir := c_opendir(@PathBuf[0]);
  if Dir = nil then
  begin
    OpenErr := ReadPosixErrno;
    if OpenErr <= 0 then
      OpenErr := META_ERRNO_EIO;
    if (OpenErr = META_ERRNO_ENOENT) or (OpenErr = META_ERRNO_ENOTDIR) then
      RootStatus := META_ROOT_MISSING
    else
      RootStatus := META_ROOT_ACCESS_DENIED;
    BufPatchI32(OutBuf, 0, RootStatus);
    BufPatchI32(OutBuf, 4, OpenErr);
    BufPatchI32(OutBuf, 8, 0);
    Exit(True);
  end;

  DirFd := c_dirfd(Dir);
  EntryCount := 0;
  ClearPosixErrno;
  Entry := c_readdir(Dir);
  while Entry <> nil do
  begin
    NamePtr := @Entry^.d_name[0];
    NameLen := ExtractDirentNameLen(Entry);
    if (NameLen > 0) and (NamePtr[0] <> '.') then
    begin
      IsDir := False;
      MtimeSec := 0;
      if Entry^.d_type = DT_DIR then
      begin
        IsDir := True;
        if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @St, 0) = 0) then
          MtimeSec := St.st_mtime_sec;
      end
      else if (Entry^.d_type = DT_UNKNOWN) or (Entry^.d_type = DT_LNK) then
      begin
        if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @St, 0) = 0) then
        begin
          if (St.st_mode and S_IFMT) = S_IFDIR then
          begin
            IsDir := True;
            MtimeSec := St.st_mtime_sec;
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
    ClearPosixErrno;
    Entry := c_readdir(Dir);
  end;

  ReadErr := ReadPosixErrno;
  c_closedir(Dir);
  if ReadErr <> 0 then
    RootStatus := META_ROOT_ACCESS_DENIED
  else if EntryCount > 0 then
    RootStatus := META_ROOT_OK_WITH_ENTRIES
  else
    RootStatus := META_ROOT_OK_EMPTY;

  BufPatchI32(OutBuf, 0, RootStatus);
  BufPatchI32(OutBuf, 4, ReadErr);
  BufPatchI32(OutBuf, 8, EntryCount);
  Result := True;
end;

function MetaScanGalleryDirsBatch(
  PathsConcatUtf8: PByte;
  PathsBytesLen: LongInt;
  PathOffsets: PLongInt;
  BatchCount: LongInt;
  ProbeHeaders: Boolean;
  out OutBuf: TMetaScanBuffer
): Boolean;
var
  PathBuf: array[0..MAX_PATH_BYTES] of AnsiChar;
  CoverBuf: array[0..1023] of Byte;
  CoverLen: LongInt;
  NomediaBuf: PByte;
  NomediaLen: LongInt;
  Pages: PPageRec;
  PagesCap, PageCount: LongInt;
  PageNames: TMetaScanBuffer;
  Idx, PathStart, PathEnd, PathLen, I: LongInt;
  Dir: Pointer;
  DirFd, FileFd, ImgFd: LongInt;
  DirSt, EntrySt, NoSt: TDarwinStat;
  ProbeInfo: TMetaImageProbeInfo;
  Entry: PDarwinDirent;
  NamePtr: PAnsiChar;
  NameLen: LongInt;
  Flags: Byte;
  DirMtimeSec, NomediaMtimeSec, TotalSizeBytes, FileBytes: Int64;
  DetectedId, ParsedId, PageNum: LongInt;
  PageW, PageH: Word;
  IsReg, HasEntryStat: Boolean;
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
    TotalSizeBytes := 0;
    DetectedId := -1;
    CoverLen := 0;
    NomediaLen := 0;
    PageCount := 0;
    PageNames.Len := 0;

    if (PathStart >= 0) and (PathEnd >= PathStart) and (PathEnd <= PathsBytesLen) and
       (PathLen > 0) and (PathLen <= MAX_PATH_BYTES) then
    begin
      RawCopyBytes(@PathsConcatUtf8[PathStart], @PathBuf[0], SizeInt(PathLen));
      PathBuf[PathLen] := #0;
      ClearPosixErrno;
      Dir := c_opendir(@PathBuf[0]);
      if Dir <> nil then
      begin
        Flags := META_SCANNER_FLAG_VALID_DIR;
        DirFd := c_dirfd(Dir);
        if (DirFd >= 0) and (c_fstat(DirFd, @DirSt) = 0) then
          DirMtimeSec := DirSt.st_mtime_sec;

        ClearPosixErrno;
        Entry := c_readdir(Dir);
        while Entry <> nil do
        begin
          NamePtr := @Entry^.d_name[0];
          NameLen := ExtractDirentNameLen(Entry);
          if (NameLen > 0) and (not IsDotOrDotDot(NamePtr, NameLen)) then
          begin
            IsReg := False;
            HasEntryStat := False;
            if Entry^.d_type = DT_REG then
              IsReg := True
            else if (Entry^.d_type = DT_UNKNOWN) or (Entry^.d_type = DT_LNK) then
            begin
              if (DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @EntrySt, 0) = 0) then
              begin
                IsReg := (EntrySt.st_mode and S_IFMT) = S_IFREG;
                HasEntryStat := True;
              end;
            end;

            if IsReg then
            begin
              if IsNomediaName(NamePtr, NameLen) then
              begin
                Flags := Flags or META_SCANNER_FLAG_HAS_NOMEDIA;
                if DirFd >= 0 then
                begin
{$ifdef DARWIN}
                  FileFd := c_openat_ro(DirFd, NamePtr);
{$else}
                  FileFd := c_openat(DirFd, NamePtr, O_RDONLY, 0);
{$endif}
                  if FileFd >= 0 then
                  begin
                    if c_fstat(FileFd, @NoSt) = 0 then
                    begin
                      NomediaMtimeSec := NoSt.st_mtime_sec;
                      if NoSt.st_size > 0 then
                        Inc(TotalSizeBytes, NoSt.st_size);
                    end;
                    TotalRead := 0;
                    while TotalRead < MAX_NOMEDIA_BYTES do
                    begin
                      ClearPosixErrno;
                      ChunkRead := c_read(FileFd, @NomediaBuf[TotalRead], PtrUInt(MAX_NOMEDIA_BYTES - TotalRead));
                      if ChunkRead < 0 then
                      begin
                        if ReadPosixErrno = META_ERRNO_EINTR then
                          Continue;
                        Break;
                      end;
                      if ChunkRead = 0 then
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
                    FileBytes := 0;
                    PageW := 0;
                    PageH := 0;
                    if DirFd >= 0 then
                    begin
                      if ProbeHeaders and (PageCount < 256) then
                      begin
{$ifdef DARWIN}
                        ImgFd := c_openat_ro(DirFd, NamePtr);
{$else}
                        ImgFd := c_openat(DirFd, NamePtr, O_RDONLY, 0);
{$endif}
                        if ImgFd >= 0 then
                        begin
                          if MetaProbeImageFd(ImgFd, 0, False, ProbeInfo) then
                          begin
                            FileBytes := ProbeInfo.FileSize;
                            if (ProbeInfo.Width > 0) and (ProbeInfo.Width <= 65535) then
                              PageW := Word(ProbeInfo.Width);
                            if (ProbeInfo.Height > 0) and (ProbeInfo.Height <= 65535) then
                              PageH := Word(ProbeInfo.Height);
                          end
                          else if c_fstat(ImgFd, @EntrySt) = 0 then
                            FileBytes := EntrySt.st_size
                          else
                            FileBytes := 0;
                          c_close(ImgFd);
                        end
                        else
                          FileBytes := 0;
                      end
                      else
                      begin
                        if HasEntryStat or (c_fstatat(DirFd, NamePtr, @EntrySt, 0) = 0) then
                          FileBytes := EntrySt.st_size;
                      end;
                    end;

                    if (FileBytes > 0) and (PageCount < MAX_PAGES_PER_GALLERY) then
                    begin
                      Inc(TotalSizeBytes, FileBytes);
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
                        Pages[PageCount].ImgW := PageW;
                        Pages[PageCount].ImgH := PageH;
                        Inc(PageCount);
                      end;
                    end;
                  end
                  else if (CoverLen = 0) and IsCoverNameAscii(NamePtr, NameLen) then
                  begin
                    if HasEntryStat or ((DirFd >= 0) and (c_fstatat(DirFd, NamePtr, @EntrySt, 0) = 0)) then
                    begin
                      if EntrySt.st_size > 0 then
                      begin
                        RawCopyBytes(NamePtr, @CoverBuf[0], SizeInt(NameLen));
                        CoverLen := NameLen;
                      end;
                    end;
                  end;
                end;
              end;
            end;
          end;
          ClearPosixErrno;
          Entry := c_readdir(Dir);
        end;
        if ReadPosixErrno <> 0 then
          Flags := Flags or META_SCANNER_FLAG_ACCESS_ERROR;
        c_closedir(Dir);
      end
      else
      begin
        ParsedId := ReadPosixErrno;
        if (ParsedId <> META_ERRNO_ENOENT) and (ParsedId <> META_ERRNO_ENOTDIR) then
          Flags := Flags or META_SCANNER_FLAG_ACCESS_ERROR;
      end;
    end;

    if PageCount > 1 then
      SortPageRecs(Pages, PageCount);

    if (not BufWriteByte(OutBuf, Flags)) or
       (not BufWriteI64(OutBuf, DirMtimeSec)) or
       (not BufWriteI64(OutBuf, NomediaMtimeSec)) or
       (not BufWriteI64(OutBuf, TotalSizeBytes)) or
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
         (not BufWriteU16(OutBuf, Pages[I].ImgW)) or
         (not BufWriteU16(OutBuf, Pages[I].ImgH)) or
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
  ProbeHeaders: Boolean;
  out OutBuf: TMetaScanBuffer
): Boolean;
begin
  OutBuf.Data := nil;
  OutBuf.Len := 0;
  OutBuf.Cap := 0;
  Result := (PathsConcatUtf8 <> nil) and (PathsBytesLen < 0) and (PathOffsets <> nil) and (BatchCount < 0) and ProbeHeaders;
end;
{$endif}

{$ifdef DARWIN}
{$if SizeOf(TDarwinDirent) <> META_DARWIN_DIRENT_SIZE}
{$fatal TDarwinDirent size mismatch against Apple Darwin 64-bit struct dirent (expected 1048 bytes)}
{$endif}
{$if SizeOf(TDarwinStat) <> META_DARWIN_STAT_SIZE}
{$fatal TDarwinStat size mismatch against Apple Darwin 64-bit struct stat (expected 144 bytes)}
{$endif}
{$endif}

end.
