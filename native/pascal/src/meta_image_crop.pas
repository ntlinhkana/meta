unit meta_image_crop;

{$mode objfpc}{$H+}
{$IMPLICITEXCEPTIONS OFF}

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
    BlackPoint: LongInt;
    WhitePoint: LongInt;
  end;

function MetaAnalyzePixelBufferCropEx(
  Pixels: PByte;
  Width, Height, Stride: LongInt;
  BitmapFormat: LongInt;
  AlphaFlags: LongInt;
  out Res: TMetaCropResult
): Boolean;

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

{$if defined(ANDROID) or defined(UNIX)}
function c_malloc(Size: PtrUInt): Pointer; cdecl; external 'c' name 'malloc';
procedure c_free(P: Pointer); cdecl; external 'c' name 'free';
{$endif}

function CropAlloc(Bytes: PtrUInt): Pointer; inline;
begin
  if Bytes = 0 then
    Bytes := 1;
{$if defined(ANDROID) or defined(UNIX)}
  Result := c_malloc(Bytes);
{$else}
  Result := GetMem(Bytes);
{$endif}
end;

procedure CropFree(P: Pointer); inline;
begin
  if P = nil then
    Exit;
{$if defined(ANDROID) or defined(UNIX)}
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
  Res.BlackPoint := 0;
  Res.WhitePoint := 255;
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
  IsOpaque, IsUnpremul: Boolean;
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
    if (not IsOpaque) and (A < 255) then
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
        if IsUnpremul then
        begin
          R := (R * A + 255 * InvA) div 255;
          G := (G * A + 255 * InvA) div 255;
          B := (B * A + 255 * InvA) div 255;
        end
        else
        begin
          R := ClampInt(R + InvA, 0, 255);
          G := ClampInt(G + InvA, 0, 255);
          B := ClampInt(B + InvA, 0, 255);
        end;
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
  Target, Acc: Int64;
  I: LongInt;
begin
  if Total <= 0 then
    Exit(0);
  Target := (Int64(Total) * Int64(Pct)) div 100;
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

function HistogramPermille(const Hist: array of LongInt; MaxBucket, Total, Permille: LongInt): LongInt;
var
  Target, Acc: Int64;
  I: LongInt;
begin
  if Total <= 0 then
    Exit(0);
  Target := (Int64(Total) * Int64(Permille)) div 1000;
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

function RowSpanMeanLuma(LumaBuf: PByte; Width, Y, SpanL, SpanR: LongInt): LongInt; inline;
var
  X, RowOff, Count: LongInt;
  Sum: Int64;
begin
  Count := SpanR - SpanL + 1;
  if Count <= 0 then
    Exit(0);
  RowOff := Y * Width;
  Sum := 0;
  for X := SpanL to SpanR do
    Sum := Sum + LumaBuf[RowOff + X];
  Result := LongInt(Sum div Count);
end;

function ColSpanMeanLuma(LumaBuf: PByte; Width, X, SpanT, SpanB: LongInt): LongInt; inline;
var
  Y, Count: LongInt;
  Sum: Int64;
begin
  Count := SpanB - SpanT + 1;
  if Count <= 0 then
    Exit(0);
  Sum := 0;
  for Y := SpanT to SpanB do
    Sum := Sum + LumaBuf[Y * Width + X];
  Result := LongInt(Sum div Count);
end;

function CountWindowHits(
  HitsArr: PLongInt;
  StartIdx, StepDir, BoundIdx, MinHits: LongInt
): LongInt;
var
  K, Idx: LongInt;
begin
  Result := 0;
  for K := 0 to 2 do
  begin
    if StepDir >= 0 then
      Idx := StartIdx + K
    else
      Idx := StartIdx - K;
    if ((StepDir > 0) and (Idx > BoundIdx)) or ((StepDir < 0) and (Idx < BoundIdx)) then
      Break;
    if HitsArr[Idx] >= MinHits then
      Inc(Result);
  end;
end;

function MetaAnalyzePixelBufferCropEx(
  Pixels: PByte;
  Width, Height, Stride: LongInt;
  BitmapFormat: LongInt;
  AlphaFlags: LongInt;
  out Res: TMetaCropResult
): Boolean;
var
  LumaBuf, FgBuf: PByte;
  GradBuf: PWord;
  ColEnergy, SmoothEnergy, RowHits: PLongInt;
  WorkBytes: PtrUInt;
  WorkMem: PByte;
  HistR, HistG, HistB, InteriorLumaHist: array[0..255] of LongInt;
  NoiseHist: array[0..64] of LongInt;
  BorderSamples, NoiseSamples, InteriorSamples: LongInt;
  MedR, MedG, MedB, BgLuma, NoiseP90, GradThresh, ContrastThresh: LongInt;
  X, Y, R, G, B, LVal, Gx, Gy, GSum, Idx: LongInt;
  RowPtr: PByte;
  IsOpaque, IsUnpremul, FoundTop, FoundBottom, FoundLeft, FoundRight: Boolean;
  MaxRimX, MaxRimY, SpanL, SpanR, SpanT, SpanB: LongInt;
  PeelL, PeelR, PeelT, PeelB, ScanL, ScanR, ScanT, ScanB, ScanW, ScanH: LongInt;
  EdgeLuma, CandLuma, RimSum, IntSum, ProbeEnd, ProbeCount, K, P: LongInt;
  ProbeOk: Boolean;
  MinRowHits, StrongRowHits, MinColHits, StrongColHits, Hits: LongInt;
  TopY, BottomY, LeftX, RightX: LongInt;
  Nx, Ny, GradVotes, ContrastVotes: LongInt;
  PadX, PadY, MaxTrimX, MaxTrimY: LongInt;
  CropL, CropT, CropR, CropB, CropW, CropH: LongInt;
  TotalArea, RetainedArea, MinArea, GrowStep: LongInt;
  BandStart, BandEnd, BestX: LongInt;
  MeanColEnergy, BestEnergy, CandEnergy, CenterX, DistPenalty: Int64;
  LeftMargin10k, RightMargin10k, MinBytesPerRow: LongInt;
begin
  InitDefaultCropResult(Res);
  if (Pixels = nil) or (Width < 16) or (Height < 16) or
     (Width > META_CROP_MAX_PROXY_DIM) or (Height > META_CROP_MAX_PROXY_DIM) then
    Exit(False);
  if BitmapFormat = ANDROID_BITMAP_FORMAT_RGBA_8888 then
    MinBytesPerRow := Width * 4
  else if BitmapFormat = ANDROID_BITMAP_FORMAT_RGB_565 then
    MinBytesPerRow := Width * 2
  else
    Exit(False);
  if Stride < MinBytesPerRow then
    Exit(False);

  IsOpaque := (AlphaFlags and ANDROID_BITMAP_FLAGS_ALPHA_MASK) = ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE;
  IsUnpremul := (AlphaFlags and ANDROID_BITMAP_FLAGS_ALPHA_MASK) = ANDROID_BITMAP_FLAGS_ALPHA_UNPREMUL;
  TotalArea := Width * Height;

  WorkBytes := PtrUInt(Width * 2 * SizeOf(LongInt)) +
               PtrUInt(Height * SizeOf(LongInt)) +
               PtrUInt(TotalArea * SizeOf(Word)) +
               PtrUInt(TotalArea) +
               PtrUInt(TotalArea);
  WorkMem := PByte(CropAlloc(WorkBytes));
  if WorkMem = nil then
    Exit(False);

  ColEnergy := PLongInt(WorkMem);
  SmoothEnergy := PLongInt(PByte(ColEnergy) + PtrUInt(Width * SizeOf(LongInt)));
  RowHits := PLongInt(PByte(SmoothEnergy) + PtrUInt(Width * SizeOf(LongInt)));
  GradBuf := PWord(PByte(RowHits) + PtrUInt(Height * SizeOf(LongInt)));
  LumaBuf := PByte(GradBuf) + PtrUInt(TotalArea * SizeOf(Word));
  FgBuf := LumaBuf + PtrUInt(TotalArea);

  FillChar(GradBuf^, PtrUInt(TotalArea * SizeOf(Word)), 0);
  FillChar(FgBuf^, PtrUInt(TotalArea), 0);
  FillChar(HistR, SizeOf(HistR), 0);
  FillChar(HistG, SizeOf(HistG), 0);
  FillChar(HistB, SizeOf(HistB), 0);
  FillChar(NoiseHist, SizeOf(NoiseHist), 0);
  BorderSamples := 0;
  NoiseSamples := 0;

  for Y := 0 to Height - 1 do
  begin
    RowPtr := Pixels + PtrUInt(Y) * PtrUInt(Stride);
    Idx := Y * Width;
    for X := 0 to Width - 1 do
    begin
      ExtractPixelRgbLuma(RowPtr, X, BitmapFormat, IsOpaque, IsUnpremul, R, G, B, LVal);
      LumaBuf[Idx + X] := Byte(LVal);
    end;
  end;

  { Non-recursive O(W+H) 1D outer dark-frame peel strictly capped at <= 4% edge }
  MaxRimX := ClampInt((Width * 4) div 100, 4, 18);
  if MaxRimX > (Width div 8) then MaxRimX := Width div 8;
  MaxRimY := ClampInt((Height * 4) div 100, 4, 18);
  if MaxRimY > (Height div 8) then MaxRimY := Height div 8;

  SpanL := MaxRimX;
  SpanR := Width - 1 - MaxRimX;
  if SpanR <= SpanL then
  begin
    SpanL := 0;
    SpanR := Width - 1;
  end;
  SpanT := MaxRimY;
  SpanB := Height - 1 - MaxRimY;
  if SpanB <= SpanT then
  begin
    SpanT := 0;
    SpanB := Height - 1;
  end;

  PeelT := 0;
  EdgeLuma := RowSpanMeanLuma(LumaBuf, Width, 0, SpanL, SpanR);
  if EdgeLuma <= 145 then
  begin
    RimSum := EdgeLuma;
    for K := 1 to MaxRimY do
    begin
      CandLuma := RowSpanMeanLuma(LumaBuf, Width, K, SpanL, SpanR);
      if (CandLuma >= EdgeLuma + 85) and (CandLuma >= 175) then
      begin
        ProbeEnd := K + 2;
        if ProbeEnd >= Height then ProbeEnd := Height - 1;
        IntSum := 0;
        ProbeCount := 0;
        ProbeOk := True;
        for P := K to ProbeEnd do
        begin
          LVal := RowSpanMeanLuma(LumaBuf, Width, P, SpanL, SpanR);
          if LVal < 165 then ProbeOk := False;
          IntSum := IntSum + LVal;
          Inc(ProbeCount);
        end;
        if ProbeOk and (ProbeCount > 0) then
        begin
          LVal := IntSum div ProbeCount;
          if (LVal >= (RimSum div K) + 85) and (LVal >= 175) and ((RimSum div K) <= 145) then
            PeelT := K;
        end;
        Break;
      end;
      RimSum := RimSum + CandLuma;
    end;
  end;

  PeelB := 0;
  EdgeLuma := RowSpanMeanLuma(LumaBuf, Width, Height - 1, SpanL, SpanR);
  if EdgeLuma <= 145 then
  begin
    RimSum := EdgeLuma;
    for K := 1 to MaxRimY do
    begin
      CandLuma := RowSpanMeanLuma(LumaBuf, Width, Height - 1 - K, SpanL, SpanR);
      if (CandLuma >= EdgeLuma + 85) and (CandLuma >= 175) then
      begin
        ProbeEnd := Height - 1 - K - 2;
        if ProbeEnd < 0 then ProbeEnd := 0;
        IntSum := 0;
        ProbeCount := 0;
        ProbeOk := True;
        for P := Height - 1 - K downto ProbeEnd do
        begin
          LVal := RowSpanMeanLuma(LumaBuf, Width, P, SpanL, SpanR);
          if LVal < 165 then ProbeOk := False;
          IntSum := IntSum + LVal;
          Inc(ProbeCount);
        end;
        if ProbeOk and (ProbeCount > 0) then
        begin
          LVal := IntSum div ProbeCount;
          if (LVal >= (RimSum div K) + 85) and (LVal >= 175) and ((RimSum div K) <= 145) then
            PeelB := K;
        end;
        Break;
      end;
      RimSum := RimSum + CandLuma;
    end;
  end;

  PeelL := 0;
  EdgeLuma := ColSpanMeanLuma(LumaBuf, Width, 0, SpanT, SpanB);
  if EdgeLuma <= 145 then
  begin
    RimSum := EdgeLuma;
    for K := 1 to MaxRimX do
    begin
      CandLuma := ColSpanMeanLuma(LumaBuf, Width, K, SpanT, SpanB);
      if (CandLuma >= EdgeLuma + 85) and (CandLuma >= 175) then
      begin
        ProbeEnd := K + 2;
        if ProbeEnd >= Width then ProbeEnd := Width - 1;
        IntSum := 0;
        ProbeCount := 0;
        ProbeOk := True;
        for P := K to ProbeEnd do
        begin
          LVal := ColSpanMeanLuma(LumaBuf, Width, P, SpanT, SpanB);
          if LVal < 165 then ProbeOk := False;
          IntSum := IntSum + LVal;
          Inc(ProbeCount);
        end;
        if ProbeOk and (ProbeCount > 0) then
        begin
          LVal := IntSum div ProbeCount;
          if (LVal >= (RimSum div K) + 85) and (LVal >= 175) and ((RimSum div K) <= 145) then
            PeelL := K;
        end;
        Break;
      end;
      RimSum := RimSum + CandLuma;
    end;
  end;

  PeelR := 0;
  EdgeLuma := ColSpanMeanLuma(LumaBuf, Width, Width - 1, SpanT, SpanB);
  if EdgeLuma <= 145 then
  begin
    RimSum := EdgeLuma;
    for K := 1 to MaxRimX do
    begin
      CandLuma := ColSpanMeanLuma(LumaBuf, Width, Width - 1 - K, SpanT, SpanB);
      if (CandLuma >= EdgeLuma + 85) and (CandLuma >= 175) then
      begin
        ProbeEnd := Width - 1 - K - 2;
        if ProbeEnd < 0 then ProbeEnd := 0;
        IntSum := 0;
        ProbeCount := 0;
        ProbeOk := True;
        for P := Width - 1 - K downto ProbeEnd do
        begin
          LVal := ColSpanMeanLuma(LumaBuf, Width, P, SpanT, SpanB);
          if LVal < 165 then ProbeOk := False;
          IntSum := IntSum + LVal;
          Inc(ProbeCount);
        end;
        if ProbeOk and (ProbeCount > 0) then
        begin
          LVal := IntSum div ProbeCount;
          if (LVal >= (RimSum div K) + 85) and (LVal >= 175) and ((RimSum div K) <= 145) then
            PeelR := K;
        end;
        Break;
      end;
      RimSum := RimSum + CandLuma;
    end;
  end;

  ScanL := PeelL;
  ScanR := Width - 1 - PeelR;
  ScanT := PeelT;
  ScanB := Height - 1 - PeelB;
  if (ScanR - ScanL + 1 < 16) or (ScanB - ScanT + 1 < 16) then
  begin
    PeelL := 0;
    PeelR := 0;
    PeelT := 0;
    PeelB := 0;
    ScanL := 0;
    ScanR := Width - 1;
    ScanT := 0;
    ScanB := Height - 1;
  end;
  ScanW := ScanR - ScanL + 1;
  ScanH := ScanB - ScanT + 1;

  { Sample BgLuma and BgArgb inside the peeled paper moat }
  for Y := ScanT to ScanB do
  begin
    RowPtr := Pixels + PtrUInt(Y) * PtrUInt(Stride);
    if (Y < ScanT + 2) or (Y > ScanB - 2) then
    begin
      for X := ScanL to ScanR do
      begin
        ExtractPixelRgbLuma(RowPtr, X, BitmapFormat, IsOpaque, IsUnpremul, R, G, B, LVal);
        Inc(HistR[R]);
        Inc(HistG[G]);
        Inc(HistB[B]);
        Inc(BorderSamples);
      end;
    end
    else
    begin
      for X := ScanL to ScanL + 1 do
      begin
        ExtractPixelRgbLuma(RowPtr, X, BitmapFormat, IsOpaque, IsUnpremul, R, G, B, LVal);
        Inc(HistR[R]);
        Inc(HistG[G]);
        Inc(HistB[B]);
        Inc(BorderSamples);
      end;
      for X := ScanR - 1 to ScanR do
      begin
        ExtractPixelRgbLuma(RowPtr, X, BitmapFormat, IsOpaque, IsUnpremul, R, G, B, LVal);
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

  for Y := ScanT to ScanB do
  begin
    for X := ScanL to ScanR do
    begin
      Idx := Y * Width + X;
      LVal := LumaBuf[Idx];
      if X < ScanR then
        Gx := AbsInt(LVal - LumaBuf[Idx + 1])
      else
        Gx := 0;
      if Y < ScanB then
        Gy := AbsInt(LVal - LumaBuf[Idx + Width])
      else
        Gy := 0;
      GSum := Gx + Gy;
      GradBuf[Idx] := Word(GSum);
      if ((Y < ScanT + 2) or (Y > ScanB - 2) or (X < ScanL + 2) or (X > ScanR - 2)) and
         (X < ScanR) and (Y < ScanB) then
      begin
        Inc(NoiseHist[ClampInt(GSum, 0, 64)]);
        Inc(NoiseSamples);
      end;
    end;
  end;

  NoiseP90 := HistogramPercentile(NoiseHist, 64, NoiseSamples, 90);
  GradThresh := ClampInt(NoiseP90 * 2 + 5, 11, 24);
  ContrastThresh := ClampInt(NoiseP90 * 2 + 12, 16, 34);

  for Y := ScanT + 1 to ScanB - 1 do
  begin
    for X := ScanL + 1 to ScanR - 1 do
    begin
      Idx := Y * Width + X;
      if GradBuf[Idx] >= GradThresh then
      begin
        GradVotes := 0;
        for Ny := Y - 1 to Y + 1 do
        begin
          for Nx := X - 1 to X + 1 do
          begin
            if GradBuf[Ny * Width + Nx] >= GradThresh then
              Inc(GradVotes);
          end;
        end;
        if GradVotes >= 4 then
        begin
          FgBuf[Idx] := 1;
          Continue;
        end;
      end;

      if AbsInt(LongInt(LumaBuf[Idx]) - BgLuma) >= ContrastThresh then
      begin
        ContrastVotes := 0;
        for Ny := Y - 1 to Y + 1 do
        begin
          for Nx := X - 1 to X + 1 do
          begin
            if AbsInt(LongInt(LumaBuf[Ny * Width + Nx]) - BgLuma) >= ContrastThresh then
              Inc(ContrastVotes);
          end;
        end;
        if ContrastVotes >= 5 then
          FgBuf[Idx] := 1;
      end;
    end;
  end;

  MinRowHits := (ScanW * 20) div 1000;
  if MinRowHits < 5 then MinRowHits := 5;
  StrongRowHits := (ScanW * 45) div 1000;
  if StrongRowHits < 10 then StrongRowHits := 10;

  MinColHits := (ScanH * 20) div 1000;
  if MinColHits < 5 then MinColHits := 5;
  StrongColHits := (ScanH * 45) div 1000;
  if StrongColHits < 10 then StrongColHits := 10;

  for Y := 0 to Height - 1 do
    RowHits[Y] := 0;
  for Y := ScanT to ScanB do
  begin
    Hits := 0;
    Idx := Y * Width;
    for X := ScanL to ScanR do
      if FgBuf[Idx + X] <> 0 then
        Inc(Hits);
    RowHits[Y] := Hits;
  end;

  TopY := ScanT;
  FoundTop := False;
  for Y := ScanT to ScanB do
  begin
    if (RowHits[Y] >= StrongRowHits) or
       ((RowHits[Y] >= MinRowHits) and (CountWindowHits(RowHits, Y, 1, ScanB, MinRowHits) >= 2)) then
    begin
      TopY := Y;
      FoundTop := True;
      Break;
    end;
  end;

  BottomY := ScanB;
  FoundBottom := False;
  if FoundTop then
  begin
    for Y := ScanB downto TopY do
    begin
      if (RowHits[Y] >= StrongRowHits) or
         ((RowHits[Y] >= MinRowHits) and (CountWindowHits(RowHits, Y, -1, TopY, MinRowHits) >= 2)) then
      begin
        BottomY := Y;
        FoundBottom := True;
        Break;
      end;
    end;
  end;

  LeftX := ScanL;
  FoundLeft := False;
  RightX := ScanR;
  FoundRight := False;
  if FoundTop and FoundBottom and (BottomY > TopY) then
  begin
    for X := 0 to Width - 1 do
      ColEnergy[X] := 0;
    for X := ScanL to ScanR do
    begin
      Hits := 0;
      for Y := TopY to BottomY do
        if FgBuf[Y * Width + X] <> 0 then
          Inc(Hits);
      ColEnergy[X] := Hits;
    end;
    for X := ScanL to ScanR do
    begin
      if (ColEnergy[X] >= StrongColHits) or
         ((ColEnergy[X] >= MinColHits) and (CountWindowHits(ColEnergy, X, 1, ScanR, MinColHits) >= 2)) then
      begin
        LeftX := X;
        FoundLeft := True;
        Break;
      end;
    end;
    if FoundLeft then
    begin
      for X := ScanR downto LeftX do
      begin
        if (ColEnergy[X] >= StrongColHits) or
           ((ColEnergy[X] >= MinColHits) and (CountWindowHits(ColEnergy, X, -1, LeftX, MinColHits) >= 2)) then
        begin
          RightX := X;
          FoundRight := True;
          Break;
        end;
      end;
    end;
  end;

  if (not FoundLeft) or (not FoundRight) or (RightX <= LeftX) or (BottomY <= TopY) then
  begin
    CropL := ScanL;
    CropT := ScanT;
    CropR := ScanR + 1;
    CropB := ScanB + 1;
  end
  else
  begin
    PadX := (Width * 12 + 500) div 1000;
    if PadX < 1 then PadX := 1;
    PadY := (Height * 12 + 500) div 1000;
    if PadY < 1 then PadY := 1;

    CropL := ClampInt(LeftX - PadX, ScanL, ScanR);
    CropT := ClampInt(TopY - PadY, ScanT, ScanB);
    CropR := ClampInt(RightX + 1 + PadX, CropL + 1, ScanR + 1);
    CropB := ClampInt(BottomY + 1 + PadY, CropT + 1, ScanB + 1);

    MaxTrimX := (Width * 22) div 100;
    MaxTrimY := (Height * 20) div 100;
    if CropL > MaxTrimX then CropL := MaxTrimX;
    if CropR < Width - MaxTrimX then CropR := Width - MaxTrimX;
    if CropT > MaxTrimY then CropT := MaxTrimY;
    if CropB < Height - MaxTrimY then CropB := Height - MaxTrimY;

    MinArea := (TotalArea * META_CROP_MIN_RETAINED_PCT) div 100;
    while ((CropR - CropL) * (CropB - CropT) < MinArea) and
          ((CropL > ScanL) or (CropT > ScanT) or (CropR < ScanR + 1) or (CropB < ScanB + 1)) do
    begin
      GrowStep := 2;
      CropL := ClampInt(CropL - GrowStep, ScanL, ScanR);
      CropR := ClampInt(CropR + GrowStep, CropL + 1, ScanR + 1);
      CropT := ClampInt(CropT - GrowStep, ScanT, ScanB);
      CropB := ClampInt(CropB + GrowStep, CropT + 1, ScanB + 1);
    end;
  end;

  if (PeelL = 0) and (PeelR = 0) and (CropL <= 1) and (CropR >= Width - 1) then
  begin
    CropL := 0;
    CropR := Width;
  end;
  if (PeelT = 0) and (PeelB = 0) and (CropT <= 1) and (CropB >= Height - 1) then
  begin
    CropT := 0;
    CropB := Height;
  end;

  CropW := CropR - CropL;
  CropH := CropB - CropT;
  RetainedArea := (CropW * CropH * 100) div TotalArea;
  Res.RetainedAreaPct := ClampInt(RetainedArea, 1, 100);

  Res.Left10k := (CropL * META_CROP_NORM_SCALE) div Width;
  Res.Top10k := (CropT * META_CROP_NORM_SCALE) div Height;
  Res.Right10k := (CropR * META_CROP_NORM_SCALE) div Width;
  Res.Bottom10k := (CropB * META_CROP_NORM_SCALE) div Height;

  if (Res.Left10k > 0) or (Res.Top10k > 0) or
     (Res.Right10k < META_CROP_NORM_SCALE) or (Res.Bottom10k < META_CROP_NORM_SCALE) then
    Res.Flags := Res.Flags or META_CROP_FLAG_CROPPED;

  LeftMargin10k := (CropL * META_CROP_NORM_SCALE) div Width;
  RightMargin10k := ((Width - CropR) * META_CROP_NORM_SCALE) div Width;
  if AbsInt(LeftMargin10k - RightMargin10k) >= 350 then
    Res.Flags := Res.Flags or META_CROP_FLAG_ASYMMETRIC_PADDING;

  { Compute 256-bin interior luma histogram (inset past safety-pad rim) for adaptive Scan Rescue }
  FillChar(InteriorLumaHist, SizeOf(InteriorLumaHist), 0);
  InteriorSamples := 0;
  PadX := CropW div 20;
  if PadX < 4 then PadX := 4;
  PadY := CropH div 20;
  if PadY < 4 then PadY := 4;
  LeftX := CropL + PadX;
  RightX := CropR - PadX;
  TopY := CropT + PadY;
  BottomY := CropB - PadY;
  if (RightX <= LeftX) or (BottomY <= TopY) then
  begin
    LeftX := CropL;
    RightX := CropR;
    TopY := CropT;
    BottomY := CropB;
  end;
  for Y := TopY to BottomY - 1 do
  begin
    Idx := Y * Width;
    for X := LeftX to RightX - 1 do
    begin
      Inc(InteriorLumaHist[LumaBuf[Idx + X]]);
      Inc(InteriorSamples);
    end;
  end;
  if InteriorSamples > 0 then
  begin
    Res.BlackPoint := ClampInt(HistogramPermille(InteriorLumaHist, 255, InteriorSamples, 4), 0, 255);
    Res.WhitePoint := ClampInt(HistogramPercentile(InteriorLumaHist, 255, InteriorSamples, 98), 0, 255);
    if Res.WhitePoint < Res.BlackPoint then
      Res.WhitePoint := Res.BlackPoint;
  end;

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

function MetaAnalyzePixelBufferCrop(
  Pixels: PByte;
  Width, Height, Stride: LongInt;
  BitmapFormat: LongInt;
  out Res: TMetaCropResult
): Boolean;
begin
  Result := MetaAnalyzePixelBufferCropEx(
    Pixels,
    Width,
    Height,
    Stride,
    BitmapFormat,
    ANDROID_BITMAP_FLAGS_ALPHA_PREMUL,
    Res
  );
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
  Result := MetaAnalyzePixelBufferCropEx(
    PByte(Pixels),
    LongInt(Info.width),
    LongInt(Info.height),
    LongInt(Info.stride),
    Info.format,
    LongInt(Info.flags),
    Res
  );
  MetaBitmapUnlockPixels(Env, JBitmap);
end;

end.
