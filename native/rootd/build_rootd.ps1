$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir '..\..')).Path
$SrcFile = Join-Path $ScriptDir 'src\meta_rootd.c'
$BuildDir = Join-Path $ScriptDir 'build'
$AssetsBinRoot = Join-Path $RepoRoot 'app\src\main\assets\bin'

function Resolve-AndroidNdk {
    foreach ($candidate in @($env:ANDROID_NDK_HOME, $env:ANDROID_NDK_ROOT, $env:NDK_HOME)) {
        if ($candidate -and (Test-Path (Join-Path $candidate 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'))) {
            return $candidate
        }
    }
    $sdkNdkRoot = Join-Path $env:LOCALAPPDATA 'Android\Sdk\ndk'
    if (Test-Path $sdkNdkRoot) {
        $newest = Get-ChildItem -Directory $sdkNdkRoot | Sort-Object Name -Descending | Select-Object -First 1
        if ($newest -and (Test-Path (Join-Path $newest.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'))) {
            return $newest.FullName
        }
    }
    throw 'Android NDK r27+ not found. Set ANDROID_NDK_HOME or install NDK under %LOCALAPPDATA%\Android\Sdk\ndk.'
}

$NdkRoot = Resolve-AndroidNdk
$LlvmBin = Join-Path $NdkRoot 'toolchains\llvm\prebuilt\windows-x86_64\bin'
$StripExe = Join-Path $LlvmBin 'llvm-strip.exe'
$ReadElfExe = Join-Path $LlvmBin 'llvm-readelf.exe'

New-Item -ItemType Directory -Force -Path $BuildDir | Out-Null

$Targets = @(
    @{ Abi = 'arm64-v8a'; Compiler = 'aarch64-linux-android26-clang.cmd'; ExtraFlags = @('-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384') },
    @{ Abi = 'armeabi-v7a'; Compiler = 'armv7a-linux-androideabi26-clang.cmd'; ExtraFlags = @('-mthumb') }
)

$ManifestLines = @()
foreach ($t in $Targets) {
    $abi = $t.Abi
    $cc = Join-Path $LlvmBin $t.Compiler
    $outDir = Join-Path $AssetsBinRoot $abi
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
    $outBin = Join-Path $outDir 'meta_rootd'

    $args = @(
        '-std=c11',
        '-Os',
        '-fPIE',
        '-pie',
        '-Wall',
        '-Wextra',
        '-Werror',
        '-pthread',
        '-Wl,-z,relro,-z,now',
        '-Wl,--gc-sections',
        '-ffunction-sections',
        '-fdata-sections'
    ) + $t.ExtraFlags + @('-o', $outBin, $SrcFile)

    Write-Host "[meta_rootd] Building $abi ..."
    & $cc @args
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to compile meta_rootd for $abi (exit $LASTEXITCODE)"
    }
    & $StripExe --strip-all $outBin
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to strip meta_rootd for $abi (exit $LASTEXITCODE)"
    }

    $sha = [System.BitConverter]::ToString(
        [System.Security.Cryptography.SHA256]::Create().ComputeHash([System.IO.File]::ReadAllBytes($outBin))
    ).Replace('-', '').ToLowerInvariant()
    $size = (Get-Item $outBin).Length
    Write-Host "[meta_rootd] Built $abi : $size bytes, sha256=$sha"

    if ($abi -eq 'arm64-v8a') {
        $elfOut = & $ReadElfExe -l $outBin
        if ($LASTEXITCODE -ne 0) {
            throw "llvm-readelf failed for $outBin"
        }
        $ManifestLines += "arm64_sha256=$sha"
        $ManifestLines += "arm64_size=$size"
    } else {
        $ManifestLines += "armv7_sha256=$sha"
        $ManifestLines += "armv7_size=$size"
    }
}

$ManifestPath = Join-Path $BuildDir 'rootd_sha256.properties'
Set-Content -Path $ManifestPath -Value ($ManifestLines -join "`n") -Encoding Ascii
Copy-Item -Force $ManifestPath (Join-Path $AssetsBinRoot 'rootd_sha256.properties')
Write-Host "[meta_rootd] Wrote manifest: $ManifestPath"
