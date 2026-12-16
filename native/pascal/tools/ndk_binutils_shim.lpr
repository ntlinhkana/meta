program ndk_binutils_shim;

{$mode objfpc}{$H+}

uses
  SysUtils, Classes, Process;

function ResolveNdkBinDir: string;
var
  ConfigPath: string;
  Lines: TStringList;
begin
  Result := Trim(GetEnvironmentVariable('META_NDK_BIN'));
  if (Result <> '') and DirectoryExists(Result) then
    Exit;
  ConfigPath := IncludeTrailingPathDelimiter(ExtractFilePath(ParamStr(0))) + 'ndk_bin_path.txt';
  if FileExists(ConfigPath) then
  begin
    Lines := TStringList.Create;
    try
      Lines.LoadFromFile(ConfigPath);
      if Lines.Count > 0 then
        Result := Trim(Lines[0]);
    finally
      Lines.Free;
    end;
  end;
end;

procedure SanitizeLinkRes(const FilePath: string);
var
  Lines, OutLines: TStringList;
  I, J, ScanLimit: Integer;
  Trimmed: string;
  InFpcSections, FoundInsert: Boolean;
begin
  if not FileExists(FilePath) then
    Exit;
  Lines := TStringList.Create;
  OutLines := TStringList.Create;
  try
    Lines.LoadFromFile(FilePath);
    InFpcSections := False;
    for I := 0 to Lines.Count - 1 do
    begin
      Trimmed := Trim(Lines[I]);
      if (not InFpcSections) and (Trimmed = 'SECTIONS') then
      begin
        FoundInsert := False;
        ScanLimit := I + 12;
        if ScanLimit >= Lines.Count then
          ScanLimit := Lines.Count - 1;
        for J := I + 1 to ScanLimit do
        begin
          if Pos('INSERT AFTER .data1', Lines[J]) > 0 then
          begin
            FoundInsert := True;
            Break;
          end;
        end;
        if FoundInsert then
        begin
          InFpcSections := True;
          Continue;
        end;
      end;
      if InFpcSections then
      begin
        if Pos('INSERT AFTER .data1', Trimmed) > 0 then
          InFpcSections := False;
        Continue;
      end;
      OutLines.Add(Lines[I]);
    end;
    OutLines.SaveToFile(FilePath);
  finally
    OutLines.Free;
    Lines.Free;
  end;
end;

function ShouldSkipGasFlag(const Arg: string): Boolean;
begin
  Result :=
    (Arg = '-EL') or
    (Arg = '-EB') or
    (Arg = '--no-warn') or
    (Arg = '-k') or
    (Arg = '-mthumb-interwork') or
    (Pos('-meabi=', Arg) = 1) or
    (Pos('-march=', Arg) = 1) or
    (Pos('-mfpu=', Arg) = 1) or
    (Pos('-mfloat-abi=', Arg) = 1) or
    (Pos('-mcpu=', Arg) = 1) or
    (Pos('--gdwarf', Arg) = 1);
end;

function RunTool(const ExePath: string; const Args: TStringList): Integer;
var
  Proc: TProcess;
  I: Integer;
begin
  Proc := TProcess.Create(nil);
  try
    Proc.Executable := ExePath;
    for I := 0 to Args.Count - 1 do
      Proc.Parameters.Add(Args[I]);
    Proc.Options := [poWaitOnExit];
    Proc.Execute;
    Result := Proc.ExitStatus;
  finally
    Proc.Free;
  end;
end;

var
  NdkBinDir, SelfName, TargetExe, Arg, NextArg, InputFile, TempAsmFile, SymName, SymVal: string;
  Args, DefSyms, AsmLines: TStringList;
  I, EqPos, ExitCode: Integer;
  IsArm64, IsArm32, HasMaxPageSize: Boolean;
begin
  NdkBinDir := ResolveNdkBinDir;
  if (NdkBinDir = '') or (not DirectoryExists(NdkBinDir)) then
  begin
    WriteLn(StdErr, 'ndk_binutils_shim: META_NDK_BIN or ndk_bin_path.txt not found.');
    Halt(2);
  end;
  NdkBinDir := IncludeTrailingPathDelimiter(NdkBinDir);
  SelfName := LowerCase(ExtractFileName(ParamStr(0)));
  IsArm64 := Pos('aarch64', SelfName) > 0;
  IsArm32 := (not IsArm64) and (Pos('arm', SelfName) > 0);

  Args := TStringList.Create;
  DefSyms := TStringList.Create;
  TempAsmFile := '';
  try
    if Pos('-as', SelfName) > 0 then
    begin
      TargetExe := NdkBinDir + 'clang.exe';
      if IsArm64 then
        Args.Add('--target=aarch64-linux-android26')
      else if IsArm32 then
      begin
        Args.Add('--target=armv7a-linux-androideabi26');
        Args.Add('-marm');
        Args.Add('-mfpu=vfpv3-d16');
        Args.Add('-mfloat-abi=softfp');
      end;
      Args.Add('-c');
      Args.Add('-x');
      Args.Add('assembler');
      Args.Add('-Wno-unused-command-line-argument');
      InputFile := '';
      I := 1;
      while I <= ParamCount do
      begin
        Arg := ParamStr(I);
        if ShouldSkipGasFlag(Arg) then
        begin
          Inc(I);
          Continue;
        end;
        if (Arg = '--defsym') and (I < ParamCount) then
        begin
          DefSyms.Add(ParamStr(I + 1));
          Inc(I, 2);
          Continue;
        end;
        if Pos('--defsym=', Arg) = 1 then
        begin
          DefSyms.Add(Copy(Arg, 10, Length(Arg)));
          Inc(I);
          Continue;
        end;
        if (Arg = '-o') and (I < ParamCount) then
        begin
          Args.Add('-o');
          Args.Add(ParamStr(I + 1));
          Inc(I, 2);
          Continue;
        end;
        if (Length(Arg) > 0) and (Arg[1] <> '-') and FileExists(Arg) then
        begin
          InputFile := Arg;
          Inc(I);
          Continue;
        end;
        Args.Add(Arg);
        Inc(I);
      end;
      if InputFile <> '' then
      begin
        if DefSyms.Count > 0 then
        begin
          TempAsmFile := GetTempFileName(GetTempDir(False), 'meta_as_') + '.s';
          AsmLines := TStringList.Create;
          try
            for I := 0 to DefSyms.Count - 1 do
            begin
              EqPos := Pos('=', DefSyms[I]);
              if EqPos > 0 then
              begin
                SymName := Copy(DefSyms[I], 1, EqPos - 1);
                SymVal := Copy(DefSyms[I], EqPos + 1, Length(DefSyms[I]));
                AsmLines.Add('.set ' + SymName + ', ' + SymVal);
              end
              else
                AsmLines.Add('.set ' + DefSyms[I] + ', 1');
            end;
            AsmLines.Add('.include "' + StringReplace(ExpandFileName(InputFile), '\', '/', [rfReplaceAll]) + '"');
            AsmLines.SaveToFile(TempAsmFile);
          finally
            AsmLines.Free;
          end;
          Args.Add(TempAsmFile);
        end
        else
          Args.Add(InputFile);
      end;
    end
    else if Pos('-ld', SelfName) > 0 then
    begin
      TargetExe := NdkBinDir + 'ld.lld.exe';
      HasMaxPageSize := False;
      I := 1;
      while I <= ParamCount do
      begin
        Arg := ParamStr(I);
        if (Arg = '-z') and (I < ParamCount) then
        begin
          NextArg := ParamStr(I + 1);
          if (NextArg = 'max-page-size=0x1000') or (NextArg = 'max-page-size=4096') or (NextArg = 'max-page-size=16384') or (NextArg = 'max-page-size=0x4000') then
          begin
            Args.Add('-z');
            Args.Add('max-page-size=16384');
            HasMaxPageSize := True;
            Inc(I, 2);
            Continue;
          end;
          if (NextArg = 'common-page-size=0x1000') or (NextArg = 'common-page-size=4096') or (NextArg = 'common-page-size=16384') or (NextArg = 'common-page-size=0x4000') then
          begin
            Args.Add('-z');
            Args.Add('common-page-size=16384');
            Inc(I, 2);
            Continue;
          end;
          Args.Add('-z');
          Args.Add(NextArg);
          Inc(I, 2);
          Continue;
        end;
        if (Arg = '-T') and (I < ParamCount) then
        begin
          NextArg := ParamStr(I + 1);
          SanitizeLinkRes(NextArg);
          Args.Add('-T');
          Args.Add(NextArg);
          Inc(I, 2);
          Continue;
        end;
        Args.Add(Arg);
        Inc(I);
      end;
      if not HasMaxPageSize then
      begin
        Args.Insert(0, 'common-page-size=16384');
        Args.Insert(0, '-z');
        Args.Insert(0, 'max-page-size=16384');
        Args.Insert(0, '-z');
      end;
      Args.Insert(0, '--icf=safe');
      Args.Insert(0, '-O2');
    end
    else if Pos('-ar', SelfName) > 0 then
    begin
      TargetExe := NdkBinDir + 'llvm-ar.exe';
      for I := 1 to ParamCount do
        Args.Add(ParamStr(I));
    end
    else if Pos('-strip', SelfName) > 0 then
    begin
      TargetExe := NdkBinDir + 'llvm-strip.exe';
      for I := 1 to ParamCount do
        Args.Add(ParamStr(I));
    end
    else
    begin
      WriteLn(StdErr, 'ndk_binutils_shim: unrecognized tool name ', SelfName);
      Halt(3);
    end;

    ExitCode := RunTool(TargetExe, Args);
  finally
    if (TempAsmFile <> '') and FileExists(TempAsmFile) then
      DeleteFile(TempAsmFile);
    DefSyms.Free;
    Args.Free;
  end;
  Halt(ExitCode);
end.
