# Meta Native Free Pascal Core (`libmeta_pascal.so`)

Lightweight, zero-bloat Free Pascal (`FPC 3.2.2`) native core compiled via JNI into Meta (`com.kana.meta`) for dual Android ABIs covering Android 8 (API 26) through Android 17:

- **`arm64-v8a`** (`aarch64-android`, NDK API 26, `PT_LOAD` aligned to `16384` bytes / 16 KB for Android 15+ devices and compatible with Android 8–14 4 KB kernels).
- **`armeabi-v7a`** (`arm-android`, NDK API 26, ARMv7-A + VFPv3-D16, safe across 32-bit Android 8–17 devices).

## Directory Layout

- `src/jni_minimal.pas` — Zero-dependency NDK `<jni.h>` vtable bindings (233 pointer slots, pointer-width agnostic across 64-bit & 32-bit ABIs).
- `src/meta_pascal.lpr` — Shared library entry point exporting `JNI_OnLoad` and `Java_com_kana_meta_data_nativebridge_PascalEngine_*`.
- `tools/ndk_binutils_shim.lpr` — Minimal Windows NDK r27+ Clang/LLD binutils adapter (keeps `C:\lazarus` completely untouched).
- `tests/test_meta_core.lpr` — Host-native unit test & benchmark executable.
- `build_android_native.ps1` — Reproducible Windows build script (local Lazarus/FPC 3.2.2 + Android NDK r27+).
- `build_android_native.sh` — Reproducible Linux build script (used by GitHub Actions CI).

## Local Build (Windows)

```powershell
powershell -ExecutionPolicy Bypass -File native/pascal/build_android_native.ps1
```

On first run, if `native/pascal/toolchain/install/` is absent, the script bootstraps isolated `ppcrossa64.exe` (`aarch64-android`) and `ppcrossarm.exe` (`arm-android`) cross-compilers and RTLs under the gitignored `native/pascal/toolchain/` directory without modifying `C:\lazarus`. Generated `.so` artifacts are placed under gitignored `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libmeta_pascal.so`.

## Local Build (Linux / CI)

```bash
bash native/pascal/build_android_native.sh
```
