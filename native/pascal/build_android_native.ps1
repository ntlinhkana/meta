param(
    [switch]$SkipHostTests,
    [switch]$BootstrapIfMissing = $true
)

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir '..\..')).Path
$SrcDir = Join-Path $ScriptDir 'src'
$TestsDir = Join-Path $ScriptDir 'tests'
$ToolsDir = Join-Path $ScriptDir 'tools'
$BuildDir = Join-Path $ScriptDir 'build'
$ToolchainDir = Join-Path $ScriptDir 'toolchain'
$BinutilsDir = Join-Path $ToolchainDir 'binutils'
$InstallDir = Join-Path $ToolchainDir 'install'
$JniLibsRoot = Join-Path $RepoRoot 'app\src\main\jniLibs'

function Resolve-HostFpcBin {
    if ($env:META_FPC_BIN -and (Test-Path (Join-Path $env:META_FPC_BIN 'fpc.exe'))) {
        return $env:META_FPC_BIN
    }
    $lazarusDefault = 'C:\lazarus\fpc\3.2.2\bin\x86_64-win64'
    if (Test-Path (Join-Path $lazarusDefault 'fpc.exe')) {
        return $lazarusDefault
    }
    $cmd = Get-Command fpc.exe -ErrorAction SilentlyContinue
    if ($cmd) {
        return (Split-Path -Parent $cmd.Source)
    }
    throw 'Host Free Pascal compiler (fpc.exe) not found. Install Lazarus/FPC 3.2.2 or set META_FPC_BIN.'
}

function Resolve-AndroidNdk {
    foreach ($candidate in @($env:ANDROID_NDK_HOME, $env:ANDROID_NDK_ROOT, $env:NDK_HOME)) {
        if ($candidate -and (Test-Path (Join-Path $candidate 'toolchains\llvm\prebuilt\windows-x86_64\bin\ld.lld.exe'))) {
            return $candidate
        }
    }
    $sdkNdkRoot = Join-Path $env:LOCALAPPDATA 'Android\Sdk\ndk'
    if (Test-Path $sdkNdkRoot) {
        $newest = Get-ChildItem -Directory $sdkNdkRoot | Sort-Object Name -Descending | Select-Object -First 1
        if ($newest -and (Test-Path (Join-Path $newest.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin\ld.lld.exe'))) {
            return $newest.FullName
        }
    }
    throw 'Android NDK r27+ not found. Set ANDROID_NDK_HOME or install NDK under %LOCALAPPDATA%\Android\Sdk\ndk.'
}

function Build-NdkBinutilsShims {
    param(
        [string]$HostFpcBin,
        [string]$NdkBinDir
    )
    New-Item -ItemType Directory -Force -Path $BinutilsDir | Out-Null
    $shimSrc = Join-Path $ToolsDir 'ndk_binutils_shim.lpr'
    $shimOut = Join-Path $BinutilsDir 'ndk_shim.exe'
    $fpcExe = Join-Path $HostFpcBin 'fpc.exe'

    & $fpcExe -O2 -FU"$BinutilsDir" -o"$shimOut" "$shimSrc"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to compile ndk_binutils_shim.lpr (exit $LASTEXITCODE)"
    }
    Set-Content -Path (Join-Path $BinutilsDir 'ndk_bin_path.txt') -Value $NdkBinDir -NoNewline
    $names = @(
        'aarch64-linux-android-as.exe',
        'aarch64-linux-android-ld.exe',
        'aarch64-linux-android-ar.exe',
        'aarch64-linux-android-strip.exe',
        'arm-linux-androideabi-as.exe',
        'arm-linux-androideabi-ld.exe',
        'arm-linux-androideabi-ar.exe',
        'arm-linux-androideabi-strip.exe'
    )
    foreach ($name in $names) {
        Copy-Item -Force $shimOut (Join-Path $BinutilsDir $name)
    }
}

function Ensure-CrossToolchains {
    param(
        [string]$HostFpcBin,
        [string]$NdkSysrootLib
    )
    $ppca64 = Join-Path $InstallDir 'bin\ppcrossa64.exe'
    $ppcarm = Join-Path $InstallDir 'bin\ppcrossarm.exe'
    $arm64Rtl = Join-Path $InstallDir 'units\aarch64-android\rtl\system.ppu'
    $arm32Rtl = Join-Path $InstallDir 'units\arm-android\rtl\system.ppu'

    if ((Test-Path $ppca64) -and (Test-Path $ppcarm) -and (Test-Path $arm64Rtl) -and (Test-Path $arm32Rtl)) {
        return
    }
    if (-not $BootstrapIfMissing) {
        throw "Cross-compilers missing under $InstallDir. Re-run without -BootstrapIfMissing:`$false."
    }

    $srcRoot = Join-Path $ToolchainDir 'source-release_3_2_2'
    if (-not (Test-Path (Join-Path $srcRoot 'compiler\pp.pas'))) {
        New-Item -ItemType Directory -Force -Path $ToolchainDir | Out-Null
        $tarPath = Join-Path $ToolchainDir 'fpc-3.2.2.tar.gz'
        Write-Host 'Downloading official FPC 3.2.2 source archive...'
        curl.exe -fsSL -o $tarPath 'https://gitlab.com/freepascal.org/fpc/source/-/archive/release_3_2_2/source-release_3_2_2.tar.gz'
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to download FPC 3.2.2 source archive (exit $LASTEXITCODE)"
        }
        tar.exe -xzf $tarPath -C $ToolchainDir
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to extract FPC 3.2.2 source archive (exit $LASTEXITCODE)"
        }
    }

    $agarmPath = Join-Path $srcRoot 'compiler\arm\agarmgas.pas'
    $agarmText = Get-Content -Raw $agarmPath
    $oldLine = 'if GenerateThumb2Code then'
    $newLine = 'if GenerateThumb2Code or (target_info.system = system_arm_android) then'
    if ($agarmText.Contains($oldLine) -and (-not $agarmText.Contains($newLine))) {
        $agarmText = $agarmText.Replace($oldLine, $newLine)
        Set-Content -Path $agarmPath -Value $agarmText -NoNewline
    }

    $makeExe = Join-Path $HostFpcBin 'make.exe'
    $hostPpc = Join-Path $HostFpcBin 'ppcx64.exe'
    New-Item -ItemType Directory -Force -Path (Join-Path $InstallDir 'bin'), (Join-Path $InstallDir 'units\aarch64-android\rtl'), (Join-Path $InstallDir 'units\arm-android\rtl') | Out-Null

    $origPath = $env:PATH
    $env:PATH = "$BinutilsDir;$HostFpcBin;$origPath"
    try {
        if (-not ((Test-Path $ppca64) -and (Test-Path $arm64Rtl))) {
            Write-Host 'Bootstrapping FPC 3.2.2 aarch64-android cross-compiler & RTL...'
            & $makeExe -C (Join-Path $srcRoot 'compiler') aarch64 "FPC=$hostPpc" 'OPT=-O2'
            if ($LASTEXITCODE -ne 0) { throw "make compiler aarch64 failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'compiler\ppca64.exe') $ppca64
            & $makeExe -C (Join-Path $srcRoot 'rtl') clean 'OS_TARGET=android' 'CPU_TARGET=aarch64' "FPC=$ppca64"
            & $makeExe -C (Join-Path $srcRoot 'rtl') all 'OS_TARGET=android' 'CPU_TARGET=aarch64' "FPC=$ppca64" 'BINUTILSPREFIX=aarch64-linux-android-' "CROSSBINDIR=$BinutilsDir" "OPT=-n -O2 -Cg -FD$BinutilsDir -Fl$NdkSysrootLib\aarch64-linux-android\26"
            if ($LASTEXITCODE -ne 0) { throw "make rtl aarch64-android failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'rtl\units\aarch64-android\*') (Join-Path $InstallDir 'units\aarch64-android\rtl\')
        }
        if (-not ((Test-Path $ppcarm) -and (Test-Path $arm32Rtl))) {
            Write-Host 'Bootstrapping FPC 3.2.2 arm-android cross-compiler & RTL...'
            & $makeExe -C (Join-Path $srcRoot 'compiler') arm "FPC=$hostPpc" 'OPT=-O2'
            if ($LASTEXITCODE -ne 0) { throw "make compiler arm failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'compiler\ppcarm.exe') $ppcarm
            & $makeExe -C (Join-Path $srcRoot 'rtl') clean 'OS_TARGET=android' 'CPU_TARGET=arm' "FPC=$ppcarm"
            & $makeExe -C (Join-Path $srcRoot 'rtl') all 'OS_TARGET=android' 'CPU_TARGET=arm' "FPC=$ppcarm" 'BINUTILSPREFIX=arm-linux-androideabi-' "CROSSBINDIR=$BinutilsDir" "OPT=-n -O2 -Cg -CpARMv7A -CfVFPV3_D16 -FD$BinutilsDir -Fl$NdkSysrootLib\arm-linux-androideabi\26"
            if ($LASTEXITCODE -ne 0) { throw "make rtl arm-android failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'rtl\units\arm-android\*') (Join-Path $InstallDir 'units\arm-android\rtl\')
        }
    } finally {
        $env:PATH = $origPath
    }
}

function Verify-AndroidSharedObject {
    param(
        [string]$ReadObjExe,
        [string]$SoPath,
        [string]$AbiName,
        [int]$MinAlignBytes
    )
    if (-not (Test-Path $SoPath)) {
        throw "Expected shared object missing: $SoPath"
    }
    $phOutput = & $ReadObjExe --program-headers $SoPath
    if ($LASTEXITCODE -ne 0) { throw "llvm-readobj --program-headers failed on $SoPath" }
    $phText = ($phOutput -join "`n")
    $loadBlocks = [regex]::Matches($phText, 'Type:\s+PT_LOAD[\s\S]*?Alignment:\s+(\d+)')
    if ($loadBlocks.Count -eq 0) {
        throw "No PT_LOAD segments found in $SoPath"
    }
    foreach ($m in $loadBlocks) {
        $align = [int]$m.Groups[1].Value
        if ($align -lt $MinAlignBytes) {
            throw "${AbiName}: PT_LOAD alignment $align < required $MinAlignBytes in $SoPath"
        }
    }

    $symOutput = (& $ReadObjExe --dyn-syms $SoPath) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readobj --dyn-syms failed on $SoPath" }
    foreach ($reqSym in @(
        'JNI_OnLoad',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadTagIndex',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearTagIndex',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetTagIndexCount',
        'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTags'
    )) {
        if (-not $symOutput.Contains($reqSym)) {
            throw "${AbiName}: required exported symbol missing: $reqSym"
        }
    }

    $neededOutput = (& $ReadObjExe --needed-libs $SoPath) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readobj --needed-libs failed on $SoPath" }
    if ($neededOutput.Contains('libpthread.so')) {
        throw "${AbiName}: invalid Android DT_NEEDED dependency libpthread.so in $SoPath"
    }
    $dynOutput = (& $ReadObjExe --dynamic-table $SoPath) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readobj --dynamic-table failed on $SoPath" }
    if ($dynOutput -match 'TEXTREL') {
        throw "${AbiName}: forbidden TEXTREL found in $SoPath"
    }
    $sizeKb = [Math]::Round(((Get-Item $SoPath).Length / 1KB), 1)
    Write-Host "[OK] ${AbiName}: $SoPath (${sizeKb} KB, PT_LOADs=$($loadBlocks.Count), minAlign>=$MinAlignBytes, symbols verified)"
}

$hostFpcBin = Resolve-HostFpcBin
$ndkRoot = Resolve-AndroidNdk
$ndkPrebuilt = Join-Path $ndkRoot 'toolchains\llvm\prebuilt\windows-x86_64'
$ndkBinDir = Join-Path $ndkPrebuilt 'bin'
$ndkSysrootLib = Join-Path $ndkPrebuilt 'sysroot\usr\lib'
$readObjExe = Join-Path $ndkBinDir 'llvm-readobj.exe'

Write-Host "Host FPC: $hostFpcBin"
Write-Host "Android NDK: $ndkRoot"

$env:META_NDK_BIN = $ndkBinDir
Build-NdkBinutilsShims -HostFpcBin $hostFpcBin -NdkBinDir $ndkBinDir
Ensure-CrossToolchains -HostFpcBin $hostFpcBin -NdkSysrootLib $ndkSysrootLib

if (-not $SkipHostTests) {
    $hostBuildDir = Join-Path $BuildDir 'host'
    New-Item -ItemType Directory -Force -Path $hostBuildDir | Out-Null
    $testExe = Join-Path $hostBuildDir 'test_meta_core.exe'
    Write-Host '=== Compiling & running host Pascal tests ==='
    & (Join-Path $hostFpcBin 'fpc.exe') -O2 -Fu"$SrcDir" -FU"$hostBuildDir" -o"$testExe" (Join-Path $TestsDir 'test_meta_core.lpr')
    if ($LASTEXITCODE -ne 0) { throw "Host test compilation failed ($LASTEXITCODE)" }
    & $testExe
    if ($LASTEXITCODE -ne 0) { throw "Host Pascal tests failed ($LASTEXITCODE)" }
}

$arm64BuildDir = Join-Path $BuildDir 'arm64-v8a'
$arm64OutDir = Join-Path $JniLibsRoot 'arm64-v8a'
New-Item -ItemType Directory -Force -Path $arm64BuildDir, $arm64OutDir | Out-Null
$arm64So = Join-Path $arm64OutDir 'libmeta_pascal.so'
Write-Host '=== Building arm64-v8a libmeta_pascal.so (API 26, 16KB aligned) ==='
& (Join-Path $InstallDir 'bin\ppcrossa64.exe') `
    -n -Tandroid -Paarch64 -O3 -Cg -CX -XX -Xs `
    -XPaarch64-linux-android- `
    -FD"$BinutilsDir" `
    -Fu"$InstallDir\units\aarch64-android\rtl" `
    -Fu"$SrcDir" `
    -Fl"$ndkSysrootLib\aarch64-linux-android\26" `
    -FU"$arm64BuildDir" `
    -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 `
    -o"$arm64So" `
    (Join-Path $SrcDir 'meta_pascal.lpr')
if ($LASTEXITCODE -ne 0) { throw "arm64-v8a build failed ($LASTEXITCODE)" }

$arm32BuildDir = Join-Path $BuildDir 'armeabi-v7a'
$arm32OutDir = Join-Path $JniLibsRoot 'armeabi-v7a'
New-Item -ItemType Directory -Force -Path $arm32BuildDir, $arm32OutDir | Out-Null
$arm32So = Join-Path $arm32OutDir 'libmeta_pascal.so'
Write-Host '=== Building armeabi-v7a libmeta_pascal.so (API 26, ARMv7-A VFPv3-D16) ==='
& (Join-Path $InstallDir 'bin\ppcrossarm.exe') `
    -n -Tandroid -Parm -CpARMv7A -CfVFPV3_D16 -O3 -Cg -CX -XX -Xs `
    -XParm-linux-androideabi- `
    -FD"$BinutilsDir" `
    -Fu"$InstallDir\units\arm-android\rtl" `
    -Fu"$SrcDir" `
    -Fl"$ndkSysrootLib\arm-linux-androideabi\26" `
    -FU"$arm32BuildDir" `
    -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 `
    -o"$arm32So" `
    (Join-Path $SrcDir 'meta_pascal.lpr')
if ($LASTEXITCODE -ne 0) { throw "armeabi-v7a build failed ($LASTEXITCODE)" }

Verify-AndroidSharedObject -ReadObjExe $readObjExe -SoPath $arm64So -AbiName 'arm64-v8a' -MinAlignBytes 16384
Verify-AndroidSharedObject -ReadObjExe $readObjExe -SoPath $arm32So -AbiName 'armeabi-v7a' -MinAlignBytes 4096
Write-Host '=== Dual-ABI Pascal native build completed successfully ==='
