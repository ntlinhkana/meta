#!/usr/bin/env python3
"""Mechanically verify jni_minimal.pas against Android NDK <jni.h> and audit compiled Android ELF binaries."""

import argparse
import os
import re
import subprocess
import sys


SLOT_CONST_TO_JNI_NAME = {
    "JNI_SLOT_GET_VERSION": ("GetVersion", 1),
    "JNI_SLOT_NEW_STRING_UTF": ("NewStringUTF", 2),
    "JNI_SLOT_GET_ARRAY_LENGTH": ("GetArrayLength", 2),
    "JNI_SLOT_NEW_BYTE_ARRAY": ("NewByteArray", 2),
    "JNI_SLOT_NEW_INT_ARRAY": ("NewIntArray", 2),
    "JNI_SLOT_GET_BYTE_ARRAY_REGION": ("GetByteArrayRegion", 5),
    "JNI_SLOT_GET_INT_ARRAY_REGION": ("GetIntArrayRegion", 5),
    "JNI_SLOT_SET_BYTE_ARRAY_REGION": ("SetByteArrayRegion", 5),
    "JNI_SLOT_SET_INT_ARRAY_REGION": ("SetIntArrayRegion", 5),
}

REQUIRED_EXPORTS = (
    "JNI_OnLoad",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadTagIndex",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearTagIndex",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetTagIndexCount",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTags",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTagsWithScores",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadGalleryCorpus",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchGalleryCorpus",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearGalleryCorpus",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeListDownloadRootDirs",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeScanGalleryDirsBatch",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeProbeImageFile",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeAnalyzeBitmapCrop",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4SetPresetDict",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Compress",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLz4Decompress",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeRecommendSimilarInCorpus",
    "Java_com_kana_meta_data_nativebridge_PascalEngine_nativeComputeEntityHistogram",
)

ALLOWED_NEEDED_LIBS = {"libc.so", "libdl.so", "liblog.so", "libjnigraphics.so"}

FORBIDDEN_DYNAMIC_SYMBOLS = (
    "AndroidBitmap_getDataSpace",
    "AndroidBitmap_compress",
    "pthread_key_create",
)

FORBIDDEN_UNSTRIPPED_RTL_TOKENS = (
    "fpc_getmem",
    "fpc_freemem",
    "fpc_reallocmem",
    "sysgetmem",
    "sysfreemem",
    "sysreallocmem",
    "finalizeheap",
    "initheap",
    "fpc_ansistr_",
    "fpc_unicodestr_",
    "fpc_widestr_",
    "fpc_write_",
    "fpc_writeln_",
    "fpc_read_",
    "sysinitstdio",
    "sysflushstdio",
    "redirectoutputtosyslog",
    "__android_log_write",
    "fpc_pushexceptaddr",
    "fpc_popaddrstack",
    "fpc_raiseexception",
    "fpc_ln_real",
)

MAX_STRIPPED_SO_BYTES = 163_840

FORBIDDEN_ARM64_SYSCALLS = {
    163: "__NR_getrlimit (banned by Android API 26+ seccomp; triggers SIGSYS)",
    164: "__NR_setrlimit (banned by Android API 26+ seccomp; triggers SIGSYS)",
}


def parse_ndk_jni_h(jni_h_path: str):
    with open(jni_h_path, "r", encoding="utf-8") as f:
        text = f.read()
    m = re.search(r"struct\s+JNINativeInterface\s*\{(.*?)\};", text, re.S)
    if not m:
        raise RuntimeError(f"struct JNINativeInterface not found in {jni_h_path}")
    body = re.sub(r"/\*.*?\*/", "", m.group(1), flags=re.S)
    body = re.sub(r"//.*", "", body)
    entries = [e.strip() for e in body.split(";") if e.strip()]
    slots = {}
    for idx, entry in enumerate(entries):
        fm = re.search(r"\(\s*\*\s*(\w+)\s*\)\s*\((.*)\)", entry, re.S)
        if fm:
            name = fm.group(1)
            params_raw = " ".join(fm.group(2).split())
            param_count = 0 if (not params_raw or params_raw == "void") else len(params_raw.split(","))
            slots[name] = (idx, param_count, " ".join(entry.split()))
        else:
            tokens = re.findall(r"\w+", entry)
            slots[tokens[-1]] = (idx, 0, " ".join(entry.split()))
    return len(entries), slots


def verify_pascal_jni_header(jni_h_path: str, jni_pas_path: str):
    total_slots, ndk_slots = parse_ndk_jni_h(jni_h_path)
    with open(jni_pas_path, "r", encoding="utf-8") as f:
        pas_text = f.read()

    arr_m = re.search(r"TJNINativeInterface\s*=\s*array\s*\[\s*0\s*\.\.\s*(\d+)\s*\]\s*of\s+Pointer", pas_text)
    if not arr_m:
        raise RuntimeError(f"TJNINativeInterface array declaration missing in {jni_pas_path}")
    pas_total = int(arr_m.group(1)) + 1
    if pas_total != total_slots:
        raise RuntimeError(
            f"JNINativeInterface size mismatch: jni_minimal.pas has {pas_total} slots, NDK jni.h has {total_slots}"
        )

    for const_name, (jni_name, expected_params) in SLOT_CONST_TO_JNI_NAME.items():
        cm = re.search(rf"\b{const_name}\s*=\s*(\d+)\s*;", pas_text)
        if not cm:
            raise RuntimeError(f"Constant {const_name} not found in {jni_pas_path}")
        pas_idx = int(cm.group(1))
        if jni_name not in ndk_slots:
            raise RuntimeError(f"JNI function {jni_name} not found in NDK {jni_h_path}")
        ndk_idx, ndk_params, sig = ndk_slots[jni_name]
        if pas_idx != ndk_idx:
            raise RuntimeError(
                f"VTABLE SLOT MISMATCH for {jni_name} ({const_name}): "
                f"jni_minimal.pas={pas_idx} vs NDK jni.h={ndk_idx} ({sig})"
            )
        if expected_params != ndk_params:
            raise RuntimeError(
                f"PARAMETER COUNT MISMATCH for {jni_name}: expected={expected_params}, NDK={ndk_params} ({sig})"
            )

    print(
        f"[OK] JNI vtable verified against NDK jni.h: {len(SLOT_CONST_TO_JNI_NAME)}/{len(SLOT_CONST_TO_JNI_NAME)} "
        f"slots exact across {total_slots}-slot JNINativeInterface"
    )


def _extract_pascal_const_block(pas_text: str, marker: str) -> dict:
    pattern = re.escape(marker) + r"(.*?)(?:\{\$else\}|\{\$endif\})"
    m = re.search(pattern, pas_text, re.S)
    if not m:
        raise RuntimeError(f"Could not find Pascal ABI constant block for {marker}")
    return {k: int(v) for k, v in re.findall(r"\b(META_ANDROID_[A-Z0-9_]+)\s*=\s*(\d+)\s*;", m.group(1))}


def verify_posix_abi_layouts(clang_path: str, scanner_pas_path: str):
    with open(scanner_pas_path, "r", encoding="utf-8") as f:
        pas_text = f.read()

    a64 = _extract_pascal_const_block(pas_text, "{$ifdef CPUAARCH64}")
    arm = _extract_pascal_const_block(pas_text, "{$ifdef CPUARM}")
    required_keys = (
        "META_ANDROID_DIRENT_SIZE",
        "META_ANDROID_DIRENT_DTYPE_OFFSET",
        "META_ANDROID_DIRENT_DNAME_OFFSET",
        "META_ANDROID_STAT_SIZE",
        "META_ANDROID_STAT_MODE_OFFSET",
        "META_ANDROID_STAT_SIZE_OFFSET",
        "META_ANDROID_STAT_MTIME_SEC_OFFSET",
        "META_ANDROID_STAT_MTIME_SEC_SIZE",
    )
    for label, tbl in (("aarch64", a64), ("arm", arm)):
        for k in required_keys:
            if k not in tbl:
                raise RuntimeError(f"Missing {k} in {scanner_pas_path} ({label} block)")

    for target, label, tbl in (
        ("aarch64-linux-android26", "aarch64", a64),
        ("armv7a-linux-androideabi26", "arm", arm),
    ):
        probe_c = f"""
#define _GNU_SOURCE
#include <dirent.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <errno.h>
#include <unistd.h>
#include <stddef.h>
#include <android/bitmap.h>
_Static_assert(sizeof(struct dirent) == {tbl['META_ANDROID_DIRENT_SIZE']}, "dirent size");
_Static_assert(offsetof(struct dirent, d_ino) == 0, "d_ino");
_Static_assert(offsetof(struct dirent, d_off) == 8, "d_off");
_Static_assert(offsetof(struct dirent, d_reclen) == 16, "d_reclen");
_Static_assert(offsetof(struct dirent, d_type) == {tbl['META_ANDROID_DIRENT_DTYPE_OFFSET']}, "d_type");
_Static_assert(offsetof(struct dirent, d_name) == {tbl['META_ANDROID_DIRENT_DNAME_OFFSET']}, "d_name");
_Static_assert(sizeof(struct stat) == {tbl['META_ANDROID_STAT_SIZE']}, "stat size");
_Static_assert(offsetof(struct stat, st_mode) == {tbl['META_ANDROID_STAT_MODE_OFFSET']}, "st_mode");
_Static_assert(offsetof(struct stat, st_size) == {tbl['META_ANDROID_STAT_SIZE_OFFSET']}, "st_size");
_Static_assert(sizeof(((struct stat*)0)->st_size) == 8, "st_size width");
_Static_assert(offsetof(struct stat, st_mtim.tv_sec) == {tbl['META_ANDROID_STAT_MTIME_SEC_OFFSET']}, "st_mtim.tv_sec");
_Static_assert(sizeof(((struct stat*)0)->st_mtim.tv_sec) == {tbl['META_ANDROID_STAT_MTIME_SEC_SIZE']}, "tv_sec width");
_Static_assert(O_RDONLY == 0 && DT_UNKNOWN == 0 && DT_DIR == 4 && DT_REG == 8 && DT_LNK == 10, "constants");
_Static_assert(S_IFMT == 0170000 && S_IFDIR == 0040000 && S_IFREG == 0100000, "S_IF*");
_Static_assert(EPERM == 1 && ENOENT == 2 && EIO == 5 && EACCES == 13 && EBUSY == 16 && ENOTDIR == 20 && EROFS == 30 && ENOTCONN == 107, "errno constants");
_Static_assert(sizeof(*__errno()) == 4, "__errno int32");
_Static_assert(sizeof(off64_t) == 8, "off64_t width");
_Static_assert(sizeof(AndroidBitmapInfo) == 20, "AndroidBitmapInfo size");
_Static_assert(offsetof(AndroidBitmapInfo, width) == 0, "bm width");
_Static_assert(offsetof(AndroidBitmapInfo, height) == 4, "bm height");
_Static_assert(offsetof(AndroidBitmapInfo, stride) == 8, "bm stride");
_Static_assert(offsetof(AndroidBitmapInfo, format) == 12, "bm format");
_Static_assert(offsetof(AndroidBitmapInfo, flags) == 16, "bm flags");
_Static_assert(ANDROID_BITMAP_RESULT_SUCCESS == 0 && ANDROID_BITMAP_FORMAT_RGBA_8888 == 1 && ANDROID_BITMAP_FORMAT_RGB_565 == 4, "bm enums");
_Static_assert((uint32_t)ANDROID_BITMAP_FLAGS_IS_HARDWARE == 0x80000000u, "bm hardware flag");
int meta_posix_abi_ok(int fd, void* buf) {{ int* p = __errno(); ssize_t r = pread64(fd, buf, 16, (off64_t)0); return (p != 0 && r >= -1) ? 0 : 1; }}
"""
        proc = subprocess.run(
            [clang_path, f"--target={target}", "-fsyntax-only", "-x", "c", "-"],
            input=probe_c,
            text=True,
            capture_output=True,
        )
        if proc.returncode != 0:
            raise RuntimeError(
                f"NDK POSIX ABI verification failed for {target} ({label}):\n{proc.stderr.strip()}"
            )
    print(
        f"[OK] Android Bionic dirent/stat ABI verified against NDK clang: "
        f"aarch64(stat={a64['META_ANDROID_STAT_SIZE']}B, mtime@{a64['META_ANDROID_STAT_MTIME_SEC_OFFSET']}/{a64['META_ANDROID_STAT_MTIME_SEC_SIZE']}B) & "
        f"armv7a(stat={arm['META_ANDROID_STAT_SIZE']}B, mtime@{arm['META_ANDROID_STAT_MTIME_SEC_OFFSET']}/{arm['META_ANDROID_STAT_MTIME_SEC_SIZE']}B)"
    )


def audit_android_elf(readobj: str, objdump: str, so_path: str, abi: str, min_align: int, expect_fpc_version: str = ""):
    if not os.path.isfile(so_path):
        raise RuntimeError(f"Missing shared library: {so_path}")

    ph = subprocess.check_output([readobj, "--program-headers", so_path], text=True)
    aligns = [int(m.group(1)) for m in re.finditer(r"Type:\s+PT_LOAD[\s\S]*?Alignment:\s+(\d+)", ph)]
    if not aligns:
        raise RuntimeError(f"{abi}: no PT_LOAD segments in {so_path}")
    for a in aligns:
        if a < min_align:
            raise RuntimeError(f"{abi}: PT_LOAD alignment {a} < required {min_align}")

    syms = subprocess.check_output([readobj, "--dyn-syms", so_path], text=True)
    for req in REQUIRED_EXPORTS:
        if req not in syms:
            raise RuntimeError(f"{abi}: missing required exported symbol {req}")

    needed = subprocess.check_output([readobj, "--needed-libs", so_path], text=True)
    needed_block_m = re.search(r"NeededLibraries\s*\[(.*?)\]", needed, re.S)
    if not needed_block_m:
        raise RuntimeError(f"{abi}: missing NeededLibraries block in llvm-readobj output for {so_path}")
    needed_libs = [line.strip() for line in needed_block_m.group(1).splitlines() if line.strip()]
    if "libpthread.so" in needed_libs:
        raise RuntimeError(f"{abi}: forbidden DT_NEEDED libpthread.so in {so_path}")
    for lib_match in needed_libs:
        if lib_match not in ALLOWED_NEEDED_LIBS:
            raise RuntimeError(f"{abi}: unapproved DT_NEEDED library {lib_match} in {so_path}")

    for banned_sym in FORBIDDEN_DYNAMIC_SYMBOLS:
        if banned_sym in syms:
            raise RuntimeError(f"{abi}: forbidden API30+/TLS symbol {banned_sym} linked into {so_path}")

    dyn = subprocess.check_output([readobj, "--dynamic-table", so_path], text=True)
    if "TEXTREL" in dyn:
        raise RuntimeError(f"{abi}: forbidden TEXTREL relocation in {so_path}")

    disasm = subprocess.check_output([objdump, "-d", so_path], text=True)
    current_fn = ""
    for raw_line in disasm.splitlines():
        hdr_m = re.match(r"^[0-9a-f]+\s+<([^>]+)>:\s*$", raw_line, re.I)
        if hdr_m:
            current_fn = hdr_m.group(1)
            continue
        if current_fn and re.match(
            r"^(?:META_|JNI_OnLoad$|Java_com_kana_meta_|JNI_MINIMAL_|ANDROID_BITMAP_)",
            current_fn,
            re.I,
        ):
            if "fpc_pushexceptaddr" in raw_line or "fpc_popaddrstack" in raw_line or "fpc_safecallhandler" in raw_line:
                raise RuntimeError(
                    f"{abi}: forbidden non-threadsafe FPC exception frame call in {current_fn}: {raw_line.strip()}"
                )

    if abi == "arm64-v8a":
        for nr, reason in FORBIDDEN_ARM64_SYSCALLS.items():
            pat = re.compile(rf"mov\s+x0,\s*#0x{nr:x}\b.*\n\s*[0-9a-f]+:\s+[0-9a-f]+\s+bl\b", re.I)
            if pat.search(disasm):
                raise RuntimeError(f"{abi}: forbidden Android seccomp syscall #{nr} detected: {reason}")
        if re.search(r"mov\s+x0,\s*#0x86\b", disasm, re.I):
            raise RuntimeError(f"{abi}: raw SYS_rt_sigaction (134) detected; must not bypass Android libsigchain")
    elif abi == "armeabi-v7a":
        if re.search(r"mov\s+r0,\s*#191\b", disasm, re.I):
            raise RuntimeError(f"{abi}: raw SYS_ugetrlimit (191) detected; must not call legacy getrlimit on Android")
        if re.search(r"mov\s+r0,\s*#174\b", disasm, re.I):
            raise RuntimeError(f"{abi}: raw SYS_rt_sigaction (174) detected; must not bypass Android libsigchain")

    if "pthread_key_create" in syms:
        raise RuntimeError(f"{abi}: cthreads/pthread_key_create linked into JNI library; keep JNI exports foreign-thread-safe without FPC TLS")

    if expect_fpc_version:
        with open(so_path, "rb") as raw_f:
            raw_bytes = raw_f.read()
        needle = f"FPC {expect_fpc_version}".encode("ascii")
        if needle not in raw_bytes:
            raise RuntimeError(f"{abi}: expected embedded '{needle.decode('ascii')}' banner in {so_path}")

    size_bytes = os.path.getsize(so_path)
    if size_bytes >= MAX_STRIPPED_SO_BYTES:
        raise RuntimeError(
            f"{abi}: stripped {so_path} is {size_bytes} bytes (>= {MAX_STRIPPED_SO_BYTES} byte 160 KB cap)"
        )
    size_kb = size_bytes / 1024.0
    ver_note = f", FPC {expect_fpc_version}" if expect_fpc_version else ""
    print(
        f"[OK] {abi}: {so_path} ({size_kb:.1f} KB{ver_note}, PT_LOADs={len(aligns)}, minAlign>={min_align}, "
        f"symbols={len(REQUIRED_EXPORTS)}, zero TEXTREL, zero banned seccomp syscalls, zero FPC TLS)"
    )


def audit_unstripped_symbols(nm_path: str, unstripped_path: str, abi: str):
    if not os.path.isfile(unstripped_path):
        raise RuntimeError(f"{abi}: missing unstripped shared library: {unstripped_path}")
    out = subprocess.check_output([nm_path, unstripped_path], text=True)
    symbols = []
    for raw_line in out.splitlines():
        parts = raw_line.strip().split()
        if not parts:
            continue
        sym_name = parts[-1]
        if sym_name:
            symbols.append(sym_name)
    if len(symbols) < 25:
        raise RuntimeError(
            f"{abi}: llvm-nm returned only {len(symbols)} symbols for {unstripped_path} (< 25; binary may be stripped)"
        )
    offenders = []
    for sym in symbols:
        low = sym.lower()
        for bad in FORBIDDEN_UNSTRIPPED_RTL_TOKENS:
            if bad in low:
                offenders.append(f"{sym} (matched {bad})")
                break
    if offenders:
        preview = ", ".join(offenders[:12])
        raise RuntimeError(
            f"{abi}: forbidden FPC heap/IO/AnsiString/exception symbols present in {unstripped_path} "
            f"({len(offenders)} total): {preview}"
        )
    print(
        f"[OK] {abi}: unstripped symbol gate passed ({len(symbols)} symbols audited via llvm-nm, "
        f"0 FPC heap/IO/AnsiString/syslog/exception references)"
    )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jni-h", required=True, help="Path to Android NDK <jni.h>")
    parser.add_argument("--jni-pas", required=True, help="Path to native/pascal/src/jni_minimal.pas")
    parser.add_argument("--clang", help="Path to Android NDK clang for Bionic dirent/stat ABI checks")
    parser.add_argument("--scanner-pas", help="Path to native/pascal/src/meta_local_scanner.pas")
    parser.add_argument("--readobj", help="Path to llvm-readobj")
    parser.add_argument("--objdump", help="Path to llvm-objdump")
    parser.add_argument("--nm", help="Path to llvm-nm for unstripped symbol table safety gate")
    parser.add_argument("--unstripped-so", action="append", default=[], help="Audit spec: abi:unstripped_path")
    parser.add_argument("--so", action="append", default=[], help="Audit spec: abi:min_align:path")
    parser.add_argument("--expect-fpc-version", default="", help="Assert embedded FPC version string in ELF")
    args = parser.parse_args()

    verify_pascal_jni_header(args.jni_h, args.jni_pas)
    if args.clang and args.scanner_pas:
        verify_posix_abi_layouts(args.clang, args.scanner_pas)
    for spec in args.unstripped_so:
        abi, unstripped_path = spec.split(":", 1)
        if not args.nm:
            raise RuntimeError("--nm is required when using --unstripped-so")
        audit_unstripped_symbols(args.nm, unstripped_path, abi)
    for spec in args.so:
        abi, min_align_s, so_path = spec.split(":", 2)
        if not args.readobj or not args.objdump:
            raise RuntimeError("--readobj and --objdump are required when using --so")
        audit_android_elf(args.readobj, args.objdump, so_path, abi, int(min_align_s), args.expect_fpc_version)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
