param(
    [switch]$SkipHostTests,
    [switch]$BootstrapIfMissing = $true
)

$ErrorActionPreference = 'Stop'

$FpcVersion = '3.2.4'
$FpcTag = 'release_3_2_4'
$FpcSourceUrl = "https://gitlab.com/freepascal.org/fpc/source/-/archive/$FpcTag/source-$FpcTag.tar.gz"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir '..\..')).Path
$SrcDir = Join-Path $ScriptDir 'src'
$TestsDir = Join-Path $ScriptDir 'tests'
$ToolsDir = Join-Path $ScriptDir 'tools'
$BuildDir = Join-Path $ScriptDir 'build'
$ToolchainDir = Join-Path $ScriptDir 'toolchain'
$FpcToolchainDir = Join-Path $ToolchainDir "fpc-$FpcVersion"
$BinutilsDir = Join-Path $ToolchainDir 'binutils'
$InstallDir = Join-Path $FpcToolchainDir 'install'
$JniLibsRoot = Join-Path $RepoRoot 'app\src\main\jniLibs'
$RtlPatchStamp = Join-Path $InstallDir 'android_fpc324_seccomp_v3.stamp'

function Resolve-HostFpcBin {
    if ($env:META_FPC_BIN -and (Test-Path (Join-Path $env:META_FPC_BIN 'fpc.exe'))) {
        return $env:META_FPC_BIN
    }
    if ($env:FPC_DIR) {
        foreach ($sub in @('bin\x86_64-win64', 'bin\i386-win32', '')) {
            $cand = if ($sub) { Join-Path $env:FPC_DIR $sub } else { $env:FPC_DIR }
            if (Test-Path (Join-Path $cand 'fpc.exe')) {
                return $cand
            }
        }
    }
    foreach ($preferred in @(
        'C:\FPC\3.2.4\bin\x86_64-win64',
        'C:\FPC\3.2.4\bin\i386-win32',
        'C:\lazarus\fpc\3.2.4\bin\x86_64-win64',
        'C:\lazarus\fpc\3.2.2\bin\x86_64-win64'
    )) {
        if (Test-Path (Join-Path $preferred 'fpc.exe')) {
            return $preferred
        }
    }
    $cmd = Get-Command fpc.exe -ErrorAction SilentlyContinue
    if ($cmd) {
        return (Split-Path -Parent $cmd.Source)
    }
    throw 'Host Free Pascal compiler (fpc.exe) not found. Install FPC 3.2.4 at C:\FPC\3.2.4 or set FPC_DIR / META_FPC_BIN.'
}

function Resolve-HostPpc {
    param([string]$HostFpcBin)
    foreach ($name in @('ppcx64.exe', 'ppc386.exe')) {
        $cand = Join-Path $HostFpcBin $name
        if (Test-Path $cand) {
            return $cand
        }
    }
    throw "No host compiler binary (ppcx64.exe or ppc386.exe) found in $HostFpcBin"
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
    $hasStamp = Test-Path $RtlPatchStamp

    if ($hasStamp -and (Test-Path $ppca64) -and (Test-Path $ppcarm) -and (Test-Path $arm64Rtl) -and (Test-Path $arm32Rtl)) {
        return
    }
    if (-not $BootstrapIfMissing) {
        throw "FPC $FpcVersion cross-compilers missing or outdated under $InstallDir. Re-run without -BootstrapIfMissing:`$false."
    }

    $srcRoot = Join-Path $FpcToolchainDir "source-$FpcTag"
    if (-not (Test-Path (Join-Path $srcRoot 'compiler\pp.pas'))) {
        New-Item -ItemType Directory -Force -Path $FpcToolchainDir | Out-Null
        $tarPath = Join-Path $FpcToolchainDir "fpc-$FpcVersion.tar.gz"
        Write-Host "Downloading official FPC $FpcVersion source archive..."
        curl.exe -fsSL -o $tarPath $FpcSourceUrl
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to download FPC $FpcVersion source archive (exit $LASTEXITCODE)"
        }
        tar.exe -xzf $tarPath -C $FpcToolchainDir
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to extract FPC $FpcVersion source archive (exit $LASTEXITCODE)"
        }
    }

    python (Join-Path $ToolsDir 'patch_fpc_android_rtl.py') "$srcRoot"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to patch FPC $FpcVersion Android RTL sources (exit $LASTEXITCODE)"
    }

    $makeExe = Join-Path $HostFpcBin 'make.exe'
    $hostPpc = Resolve-HostPpc -HostFpcBin $HostFpcBin
    New-Item -ItemType Directory -Force -Path (Join-Path $InstallDir 'bin'), (Join-Path $InstallDir 'units\aarch64-android\rtl'), (Join-Path $InstallDir 'units\arm-android\rtl') | Out-Null

    $origPath = $env:PATH
    $env:PATH = "$BinutilsDir;$HostFpcBin;$origPath"
    try {
        if (-not (Test-Path $ppca64)) {
            Write-Host "Bootstrapping FPC $FpcVersion aarch64-android cross-compiler..."
            & $makeExe -C (Join-Path $srcRoot 'compiler') aarch64 "FPC=$hostPpc" 'OVERRIDEVERSIONCHECK=1' 'OPT=-O2'
            if ($LASTEXITCODE -ne 0) { throw "make compiler aarch64 failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'compiler\ppca64.exe') $ppca64
        }
        if (-not ($hasStamp -and (Test-Path $arm64Rtl))) {
            Write-Host "Building seccomp-safe FPC $FpcVersion aarch64-android RTL..."
            & $makeExe -C (Join-Path $srcRoot 'rtl') clean 'OS_TARGET=android' 'CPU_TARGET=aarch64' "FPC=$ppca64"
            & $makeExe -C (Join-Path $srcRoot 'rtl') all 'OS_TARGET=android' 'CPU_TARGET=aarch64' "FPC=$ppca64" 'BINUTILSPREFIX=aarch64-linux-android-' "CROSSBINDIR=$BinutilsDir" "OPT=-n -O2 -Cg -FD$BinutilsDir -Fl$NdkSysrootLib\aarch64-linux-android\26"
            if ($LASTEXITCODE -ne 0) { throw "make rtl aarch64-android failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'rtl\units\aarch64-android\*') (Join-Path $InstallDir 'units\aarch64-android\rtl\')
        }
        if (-not (Test-Path $ppcarm)) {
            Write-Host "Bootstrapping FPC $FpcVersion arm-android cross-compiler..."
            & $makeExe -C (Join-Path $srcRoot 'compiler') arm "FPC=$hostPpc" 'OVERRIDEVERSIONCHECK=1' 'OPT=-O2'
            if ($LASTEXITCODE -ne 0) { throw "make compiler arm failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'compiler\ppcarm.exe') $ppcarm
        }
        if (-not ($hasStamp -and (Test-Path $arm32Rtl))) {
            Write-Host "Building seccomp-safe FPC $FpcVersion arm-android RTL..."
            & $makeExe -C (Join-Path $srcRoot 'rtl') clean 'OS_TARGET=android' 'CPU_TARGET=arm' "FPC=$ppcarm"
            & $makeExe -C (Join-Path $srcRoot 'rtl') all 'OS_TARGET=android' 'CPU_TARGET=arm' "FPC=$ppcarm" 'BINUTILSPREFIX=arm-linux-androideabi-' "CROSSBINDIR=$BinutilsDir" "OPT=-n -O2 -Cg -CpARMv7A -CfVFPV3_D16 -FD$BinutilsDir -Fl$NdkSysrootLib\arm-linux-androideabi\26"
            if ($LASTEXITCODE -ne 0) { throw "make rtl arm-android failed ($LASTEXITCODE)" }
            Copy-Item -Force (Join-Path $srcRoot 'rtl\units\arm-android\*') (Join-Path $InstallDir 'units\arm-android\rtl\')
        }
        Set-Content -Path $RtlPatchStamp -Value 'v3-fpc324-seccomp-libsigchain-mte-safe' -NoNewline
    } finally {
        $env:PATH = $origPath
    }
}

$hostFpcBin = Resolve-HostFpcBin
$fpcExe = Join-Path $hostFpcBin 'fpc.exe'
$hostVersion = (& $fpcExe -iV).Trim()
$ndkRoot = Resolve-AndroidNdk
$ndkPrebuilt = Join-Path $ndkRoot 'toolchains\llvm\prebuilt\windows-x86_64'
$ndkBinDir = Join-Path $ndkPrebuilt 'bin'
$ndkSysrootLib = Join-Path $ndkPrebuilt 'sysroot\usr\lib'
$ndkJniH = Join-Path $ndkPrebuilt 'sysroot\usr\include\jni.h'
$readObjExe = Join-Path $ndkBinDir 'llvm-readobj.exe'
$objDumpExe = Join-Path $ndkBinDir 'llvm-objdump.exe'

Write-Host "Host FPC: $hostFpcBin (v$hostVersion)"
Write-Host "Android NDK: $ndkRoot"

$env:META_NDK_BIN = $ndkBinDir
Build-NdkBinutilsShims -HostFpcBin $hostFpcBin -NdkBinDir $ndkBinDir
Ensure-CrossToolchains -HostFpcBin $hostFpcBin -NdkSysrootLib $ndkSysrootLib

$ppca64Exe = Join-Path $InstallDir 'bin\ppcrossa64.exe'
$ppcarmExe = Join-Path $InstallDir 'bin\ppcrossarm.exe'
Write-Host "Cross aarch64 FPC: $(& $ppca64Exe -iV)"
Write-Host "Cross arm FPC: $(& $ppcarmExe -iV)"

if (-not $SkipHostTests) {
    $hostBuildDir = Join-Path $BuildDir 'host'
    New-Item -ItemType Directory -Force -Path $hostBuildDir | Out-Null
    $testExe = Join-Path $hostBuildDir 'test_meta_core.exe'
    $has64 = (Test-Path (Join-Path $hostFpcBin 'ppcx64.exe')) -or (Test-Path (Join-Path $hostFpcBin 'ppcrossx64.exe'))
    $has32 = Test-Path (Join-Path $hostFpcBin 'ppc386.exe')

    if ($has64) {
        Write-Host '=== Compiling & running host Pascal tests (x86_64-win64) ==='
        $host64Dir = Join-Path $BuildDir 'host-x64'
        New-Item -ItemType Directory -Force -Path $host64Dir | Out-Null
        & $fpcExe -Px86_64 -O3 -Fu"$SrcDir" -FU"$host64Dir" -o"$testExe" (Join-Path $TestsDir 'test_meta_core.lpr')
        if ($LASTEXITCODE -ne 0) { throw "Host x64 test compilation failed ($LASTEXITCODE)" }
        & $testExe
        if ($LASTEXITCODE -ne 0) { throw "Host x64 Pascal tests failed ($LASTEXITCODE)" }
    }
    if ($has32) {
        Write-Host '=== Compiling & running host Pascal tests (i386-win32 32-bit UInt64 safety) ==='
        $host32Dir = Join-Path $BuildDir 'host-x86'
        New-Item -ItemType Directory -Force -Path $host32Dir | Out-Null
        $test32Exe = Join-Path $host32Dir 'test_meta_core_32.exe'
        & $fpcExe -Pi386 -O3 -Fu"$SrcDir" -FU"$host32Dir" -o"$test32Exe" (Join-Path $TestsDir 'test_meta_core.lpr')
        if ($LASTEXITCODE -ne 0) { throw "Host x86 test compilation failed ($LASTEXITCODE)" }
        & $test32Exe
        if ($LASTEXITCODE -ne 0) { throw "Host x86 Pascal tests failed ($LASTEXITCODE)" }
    }
    if (-not $has64 -and -not $has32) {
        Write-Host '=== Compiling & running host Pascal tests ==='
        & $fpcExe -O3 -Fu"$SrcDir" -FU"$hostBuildDir" -o"$testExe" (Join-Path $TestsDir 'test_meta_core.lpr')
        if ($LASTEXITCODE -ne 0) { throw "Host test compilation failed ($LASTEXITCODE)" }
        & $testExe
        if ($LASTEXITCODE -ne 0) { throw "Host Pascal tests failed ($LASTEXITCODE)" }
    }
}

$arm64BuildDir = Join-Path $BuildDir 'arm64-v8a'
$arm64OutDir = Join-Path $JniLibsRoot 'arm64-v8a'
New-Item -ItemType Directory -Force -Path $arm64BuildDir, $arm64OutDir | Out-Null
$arm64So = Join-Path $arm64OutDir 'libmeta_pascal.so'
Write-Host "=== Building arm64-v8a libmeta_pascal.so (FPC $FpcVersion, API 26, 16KB aligned) ==="
& $ppca64Exe `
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
Write-Host "=== Building armeabi-v7a libmeta_pascal.so (FPC $FpcVersion, API 26, ARMv7-A VFPv3-D16) ==="
& $ppcarmExe `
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

Write-Host '=== Verifying NDK jni.h vtable & Android ELF seccomp/alignment invariants ==='
python (Join-Path $TestsDir 'verify_jni_vtable.py') `
    --jni-h "$ndkJniH" `
    --jni-pas (Join-Path $SrcDir 'jni_minimal.pas') `
    --readobj "$readObjExe" `
    --objdump "$objDumpExe" `
    --expect-fpc-version "$FpcVersion" `
    --so "arm64-v8a:16384:$arm64So" `
    --so "armeabi-v7a:4096:$arm32So"
if ($LASTEXITCODE -ne 0) { throw "JNI vtable / ELF security verification failed ($LASTEXITCODE)" }
Write-Host "=== Dual-ABI FPC $FpcVersion Pascal native build completed successfully ==="
