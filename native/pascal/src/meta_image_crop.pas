unit meta_image_crop;

{$mode objfpc}{$H+}

interface

uses
  jni_minimal,
  android_bitmap;

const
  META_CROP_NORM_SCALE = 10000;
  META_CROP_MIN_RETAINED_PCT = 60;
  META_CROP_MAX_PROXY_DIM = 512;

  META_CROP_FLAG_WIDE_SPREAD = 1;
  META_CROP_FLAG_CLEAN_GUTTER = 2;
  META_CROP_FLAG_ASYMMETRIC_PADDING = 4;
  META_CROP_FLAG_CROPPED = 8;

type
  TMetaCropResult = record
    Left10k: LongInt;
    Top10k: LongInt;
    Right10k: LongInt;
    Bottom10k: LongInt;
    GutterX10k: LongInt;
    BgArgb: LongInt;
    Flags: LongInt;
    RetainedAreaPct: LongInt;
  end;

function MetaAnalyzePixelBufferCrop(
  Pixels: PByte;
  Width, Height, Stride: LongInt;
  BitmapFormat: LongInt;
  out Res: TMetaCropResult
): Boolean;

function MetaAnalyzeJBitmapCrop(
  Env: PJNIEnv;
  JBitmap: jobject;
  out Res: TMetaCropResult
): Boolean;

implementation

{$ifdef ANDROID}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

function CropAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$ifdef ANDROID}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure CropFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$ifdef ANDROID}
  c_free(P);
{$else}
  FreeMem(P);
{$endif}
end;

procedure InitDefaultCropResult(out Res: TMetaCropResult); inline;
begin
  Res.Left10k := 0;
  Res.Top10k := 0;
  Res.Right10k := META_CROP_NORM_SCALE;
  Res.Bottom10k := META_CROP_NORM_SCALE;
  Res.GutterX10k := 5000;
  Res.BgArgb := LongInt($FFFFFFFF);
  Res.Flags := 0;
  Res.RetainedAreaPct := 100;
end;

function AbsInt(V: LongInt): LongInt; inline;
begin
  if V < 0 then
    Result := -V
  else
    Result := V;
end;

function ClampInt(V, Lo, Hi: LongInt): LongInt; inline;
begin
  if V < Lo then
    Result := Lo
  else if V > Hi then
    Result := Hi
  else
    Result := V;
end;

procedure ExtractPixelRgbLuma(
  RowPtr: PByte;
  X: LongInt;
  BitmapFormat: LongInt;
  out R, G, B, Luma: LongInt
); inline;
var
  P: PByte;
  A, InvA: LongInt;
  Pix16: Word;
begin
  if BitmapFormat = ANDROID_BITMAP_FORMAT_RGBA_8888 then
  begin
    P := RowPtr + (X * 4);
    R := P[0];
    G := P[1];
    B := P[2];
    A := P[3];
    if A < 255 then
    begin
      if A <= 0 then
      begin
        R := 255;
        G := 255;
        B := 255;
      end
      else
      begin
        InvA := 255 - A;
        R := ClampInt(R + InvA, 0, 255);
        G := ClampInt(G + InvA, 0, 255);
        B := ClampInt(B + InvA, 0, 255);
      end;
    end;
  end
  else
  begin
    P := RowPtr + (X * 2);
    Pix16 := Word(P[0]) or (Word(P[1]) shl 8);
    R := ((Pix16 shr 11) and $1F);
    R := (R shl 3) or (R shr 2);
    G := ((Pix16 shr 5) and $3F);
    G := (G shl 2) or (G shr 4);
    B := (Pix16 and $1F);
    B := (B shl 3) or (B shr 2);
  end;
  Luma := (77 * R + 150 * G + 29 * B) shr 8;
end;

function HistogramMedian256(const Hist: array of LongInt; Total: LongInt): LongInt;
var
  Target, Acc, I: LongInt;
begin
  if Total <= 0 then
    Exit(255);
  Target := (Total + 1) shr 1;
  Acc := 0;
  for I := 0 to 255 do
  begin
    Acc := Acc + Hist[I];
    if Acc >= Target then
      Exit(I);
  end;
  Result := 255;
end;

function HistogramPercentile(const Hist: array of LongInt; MaxBucket, Total, Pct: LongInt): LongInt;
var
  Target, Acc, I: LongInt;
begin
  if Total <= 0 then
    Exit(0);
  Target := (Total * Pct) div 100;
  if Target <= 0 then
    Target := 1;
  Acc := 0;
  for I := 0 to MaxBucket do
  begin
    Acc := Acc + Hist[I];
    if Acc >= Target then
      Exit(I);
  end;
  Result := MaxBucket;
end;

function MetaAnalyzePixelBufferCrop(
  Pixels: PByte;
  Width, Height, Stride: LongInt;
  BitmapFormat: LongInt;
  out Res: TMetaCropResult
): Boolean;
var
  LumaBuf: PByte;
  GradBuf: PWord;
  ColEnergy, SmoothEnergy: PLongInt;
  WorkBytes: PtrUInt;
  WorkMem: PByte;
  HistR, HistG, HistB: array[0..255] of LongInt;
  NoiseHist: array[0..64] of LongInt;
  BorderSamples, NoiseSamples: LongInt;
  MedR, MedG, MedB, BgLuma, NoiseP90, GradThresh, ContrastThresh: LongInt;
  X, Y, R, G, B, LVal, Gx, Gy, GSum, Idx: LongInt;
  RowPtr: PByte;
  IsBorder: Boolean;
  MinX, MaxX, MinY, MaxY, ActiveCount: LongInt;
  Nx, Ny, GradVotes, ContrastVotes: LongInt;
  PadX, PadY, MaxTrimX, MaxTrimY: LongInt;
  CropL, CropT, CropR, CropB, CropW, CropH: LongInt;
  TotalArea, RetainedArea, MinArea, GrowStep: LongInt;
  BandStart, BandEnd, BestX: LongInt;
  MeanColEnergy, BestEnergy, CandEnergy, CenterX, DistPenalty: Int64;
  LeftMarginPct, RightMarginPct: LongInt;
begin
  InitDefaultCropResult(Res);
  if (Pixels = nil) or (Width < 16) or (Height < 16) or
     (Width > META_CROP_MAX_PROXY_DIM) or (Height > META_CROP_MAX_PROXY_DIM) then
    Exit(False);
  if (BitmapFormat <> ANDROID_BITMAP_FORMAT_RGBA_8888) and
     (BitmapFormat <> ANDROID_BITMAP_FORMAT_RGB_565) then
    Exit(False);
  if Stride < Width * 2 then
    Exit(False);

  WorkBytes := PtrUInt(Width * Height) +
               PtrUInt(Width * Height * SizeOf(Word)) +
               PtrUInt(Width * 2 * SizeOf(LongInt));
  WorkMem := PByte(CropAlloc(WorkBytes));
  if WorkMem = nil then
    Exit(False);

  LumaBuf := WorkMem;
  GradBuf := PWord(WorkMem + PtrUInt(Width * Height));
  ColEnergy := PLongInt(PByte(GradBuf) + PtrUInt(Width * Height * SizeOf(Word)));
  SmoothEnergy := PLongInt(PByte(ColEnergy) + PtrUInt(Width * SizeOf(LongInt)));

  FillChar(HistR, SizeOf(HistR), 0);
  FillChar(HistG, SizeOf(HistG), 0);
  FillChar(HistB, SizeOf(HistB), 0);
  FillChar(NoiseHist, SizeOf(NoiseHist), 0);
  BorderSamples := 0;
  NoiseSamples := 0;

  for Y := 0 to Height - 1 do
  begin
    RowPtr := Pixels + (Y * Stride);
    for X := 0 to Width - 1 do
    begin
      ExtractPixelRgbLuma(RowPtr, X, BitmapFormat, R, G, B, LVal);
      LumaBuf[Y * Width + X] := Byte(LVal);
      IsBorder := (Y < 2) or (Y >= Height - 2) or (X < 2) or (X >= Width - 2);
      if IsBorder then
      begin
        Inc(HistR[R]);
        Inc(HistG[G]);
        Inc(HistB[B]);
        Inc(BorderSamples);
      end;
    end;
  end;

  MedR := HistogramMedian256(HistR, BorderSamples);
  MedG := HistogramMedian256(HistG, BorderSamples);
  MedB := HistogramMedian256(HistB, BorderSamples);
  BgLuma := (77 * MedR + 150 * MedG + 29 * MedB) shr 8;
  Res.BgArgb := LongInt(LongWord($FF000000) or
                        (LongWord(MedR and $FF) shl 16) or
                        (LongWord(MedG and $FF) shl 8) or
                        LongWord(MedB and $FF));

  for Y := 0 to Height - 1 do
  begin
    for X := 0 to Width - 1 do
    begin
      Idx := Y * Width + X;
      LVal := LumaBuf[Idx];
      if X + 1 < Width then
        Gx := AbsInt(LVal - LumaBuf[Idx + 1])
      else
        Gx := 0;
      if Y + 1 < Height then
        Gy := AbsInt(LVal - LumaBuf[Idx + Width])
      else
        Gy := 0;
      GSum := Gx + Gy;
      GradBuf[Idx] := Word(GSum);
      if ((Y < 2) or (Y >= Height - 2) or (X < 2) or (X >= Width - 2)) and
         (X + 1 < Width) and (Y + 1 < Height) then
      begin
        Inc(NoiseHist[ClampInt(GSum, 0, 64)]);
        Inc(NoiseSamples);
      end;
    end;
  end;

  NoiseP90 := HistogramPercentile(NoiseHist, 64, NoiseSamples, 90);
  GradThresh := ClampInt(NoiseP90 * 2 + 5, 11, 24);
  ContrastThresh := ClampInt(NoiseP90 * 2 + 38, 42, 68);

  MinX := Width;
  MaxX := -1;
  MinY := Height;
  MaxY := -1;
  ActiveCount := 0;

  for Y := 1 to Height - 2 do
  begin
    for X := 1 to Width - 2 do
    begin
      GradVotes := 0;
      ContrastVotes := 0;
      for Ny := Y - 1 to Y + 1 do
      begin
        Idx := Ny * Width + (X - 1);
        for Nx := 0 to 2 do
        begin
          if GradBuf[Idx + Nx] >= GradThresh then
            Inc(GradVotes);
          if AbsInt(LongInt(LumaBuf[Idx + Nx]) - BgLuma) >= ContrastThresh then
            Inc(ContrastVotes);
        end;
      end;

      if (GradVotes >= 3) or (ContrastVotes >= 5) then
      begin
        Inc(ActiveCount);
        if X < MinX then MinX := X;
        if X > MaxX then MaxX := X;
        if Y < MinY then MinY := Y;
        if Y > MaxY then MaxY := Y;
      end;
    end;
  end;

  TotalArea := Width * Height;
  if (ActiveCount < (TotalArea div 120)) or (MaxX <= MinX) or (MaxY <= MinY) then
  begin
    CropL := 0;
    CropT := 0;
    CropR := Width;
    CropB := Height;
  end
  else
  begin
    PadX := (Width * 12 + 500) div 1000;
    if PadX < 1 then PadX := 1;
    PadY := (Height * 12 + 500) div 1000;
    if PadY < 1 then PadY := 1;

    CropL := ClampInt(MinX - PadX, 0, Width - 1);
    CropT := ClampInt(MinY - PadY, 0, Height - 1);
    CropR := ClampInt(MaxX + 1 + PadX, CropL + 1, Width);
    CropB := ClampInt(MaxY + 1 + PadY, CropT + 1, Height);

    MaxTrimX := (Width * 22) div 100;
    MaxTrimY := (Height * 20) div 100;
    if CropL > MaxTrimX then CropL := MaxTrimX;
    if CropR < Width - MaxTrimX then CropR := Width - MaxTrimX;
    if CropT > MaxTrimY then CropT := MaxTrimY;
    if CropB < Height - MaxTrimY then CropB := Height - MaxTrimY;

    MinArea := (TotalArea * META_CROP_MIN_RETAINED_PCT) div 100;
    while ((CropR - CropL) * (CropB - CropT) < MinArea) and
          ((CropL > 0) or (CropT > 0) or (CropR < Width) or (CropB < Height)) do
    begin
      GrowStep := 2;
      CropL := ClampInt(CropL - GrowStep, 0, Width);
      CropR := ClampInt(CropR + GrowStep, 0, Width);
      CropT := ClampInt(CropT - GrowStep, 0, Height);
      CropB := ClampInt(CropB + GrowStep, 0, Height);
    end;
  end;

  CropW := CropR - CropL;
  CropH := CropB - CropT;
  RetainedArea := (CropW * CropH * 100) div TotalArea;
  Res.RetainedAreaPct := ClampInt(RetainedArea, 1, 100);

  if (CropL <= 1) and (CropR >= Width - 1) then
  begin
    CropL := 0;
    CropR := Width;
  end;
  if (CropT <= 1) and (CropB >= Height - 1) then
  begin
    CropT := 0;
    CropB := Height;
  end;

  Res.Left10k := (CropL * META_CROP_NORM_SCALE) div Width;
  Res.Top10k := (CropT * META_CROP_NORM_SCALE) div Height;
  Res.Right10k := (CropR * META_CROP_NORM_SCALE) div Width;
  Res.Bottom10k := (CropB * META_CROP_NORM_SCALE) div Height;

  if (Res.Left10k > 0) or (Res.Top10k > 0) or
     (Res.Right10k < META_CROP_NORM_SCALE) or (Res.Bottom10k < META_CROP_NORM_SCALE) then
    Res.Flags := Res.Flags or META_CROP_FLAG_CROPPED;

  LeftMarginPct := (CropL * 100) div Width;
  RightMarginPct := ((Width - CropR) * 100) div Width;
  if AbsInt(LeftMarginPct - RightMarginPct) >= 4 then
    Res.Flags := Res.Flags or META_CROP_FLAG_ASYMMETRIC_PADDING;

  if (Width * 100) >= (Height * 115) then
  begin
    Res.Flags := Res.Flags or META_CROP_FLAG_WIDE_SPREAD;
    MeanColEnergy := 0;
    for X := 0 to Width - 1 do
    begin
      ColEnergy[X] := 0;
      for Y := CropT to CropB - 1 do
      begin
        Idx := Y * Width + X;
        ColEnergy[X] := ColEnergy[X] + LongInt(GradBuf[Idx]) + (AbsInt(LongInt(LumaBuf[Idx]) - BgLuma) shr 2);
      end;
      MeanColEnergy := MeanColEnergy + ColEnergy[X];
    end;
    MeanColEnergy := MeanColEnergy div Width;

    for X := 2 to Width - 3 do
    begin
      SmoothEnergy[X] :=
        (ColEnergy[X - 2] + 2 * ColEnergy[X - 1] + 3 * ColEnergy[X] +
         2 * ColEnergy[X + 1] + ColEnergy[X + 2]) div 9;
    end;

    BandStart := ClampInt((Width * 44) div 100, 2, Width - 3);
    BandEnd := ClampInt((Width * 56) div 100, BandStart, Width - 3);
    CenterX := Width div 2;
    BestX := LongInt(CenterX);
    BestEnergy := High(Int64);

    for X := BandStart to BandEnd do
    begin
      DistPenalty := AbsInt(X - LongInt(CenterX)) * 2;
      CandEnergy := Int64(SmoothEnergy[X]) + DistPenalty;
      if CandEnergy < BestEnergy then
      begin
        BestEnergy := CandEnergy;
        BestX := X;
      end;
    end;

    Res.GutterX10k := ClampInt((BestX * META_CROP_NORM_SCALE) div Width, 4400, 5600);
    if (MeanColEnergy > 0) and (SmoothEnergy[BestX] * 100 < MeanColEnergy * 38) then
      Res.Flags := Res.Flags or META_CROP_FLAG_CLEAN_GUTTER;
  end;

  CropFree(WorkMem);
  Result := True;
end;

function MetaAnalyzeJBitmapCrop(
  Env: PJNIEnv;
  JBitmap: jobject;
  out Res: TMetaCropResult
): Boolean;
var
  Info: TAndroidBitmapInfo;
  Pixels: Pointer;
begin
  InitDefaultCropResult(Res);
  if MetaBitmapGetInfo(Env, JBitmap, Info) <> ANDROID_BITMAP_RESULT_SUCCESS then
    Exit(False);
  if (Info.flags and ANDROID_BITMAP_FLAGS_IS_HARDWARE) <> 0 then
    Exit(False);
  if (Info.width < 16) or (Info.height < 16) or
     (Info.width > META_CROP_MAX_PROXY_DIM) or (Info.height > META_CROP_MAX_PROXY_DIM) then
    Exit(False);
  if (Info.format <> ANDROID_BITMAP_FORMAT_RGBA_8888) and
     (Info.format <> ANDROID_BITMAP_FORMAT_RGB_565) then
    Exit(False);
  if MetaBitmapLockPixels(Env, JBitmap, Pixels) <> ANDROID_BITMAP_RESULT_SUCCESS then
    Exit(False);
  try
    Result := MetaAnalyzePixelBufferCrop(
      PByte(Pixels),
      LongInt(Info.width),
      LongInt(Info.height),
      LongInt(Info.stride),
      Info.format,
      Res
    );
  finally
    MetaBitmapUnlockPixels(Env, JBitmap);
  end;
end;

end.
