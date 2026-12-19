#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SRC_DIR="${SCRIPT_DIR}/src"
BUILD_DIR="${SCRIPT_DIR}/build"
IOS_ARM64_DIR="${BUILD_DIR}/ios-arm64"
IOS_SIM_DIR="${BUILD_DIR}/ios-sim-arm64"
OBJ_ARM64_DIR="${BUILD_DIR}/obj-ios-arm64"
OBJ_SIM_DIR="${BUILD_DIR}/obj-ios-sim-arm64"

FPC_324_PREFIX="${SCRIPT_DIR}/toolchain/fpc-3.2.4-darwin/install"

resolve_seed_ppca64() {
  for cand in \
    "${FPC_PPCA64:-}" \
    "$(command -v ppca64 2>/dev/null || true)" \
    "/opt/homebrew/lib/fpc/3.2.2/ppca64" \
    "/usr/local/lib/fpc/3.2.2/ppca64"
  do
    if [[ -n "${cand}" && -x "${cand}" ]]; then
      echo "${cand}"
      return 0
    fi
  done
  if command -v fpc >/dev/null 2>&1; then
    local fpc_bin
    fpc_bin="$(fpc -PB 2>/dev/null || true)"
    if [[ -n "${fpc_bin}" && -x "${fpc_bin}" ]]; then
      echo "${fpc_bin}"
      return 0
    fi
  fi
  return 1
}

resolve_rtl_dir() {
  local ppca64_bin="$1"
  local fpc_root
  fpc_root="$(cd "$(dirname "${ppca64_bin}")/.." && pwd)"
  for cand in \
    "${fpc_root}/units/aarch64-darwin/rtl" \
    "/opt/homebrew/lib/fpc/3.2.2/units/aarch64-darwin/rtl" \
    "/usr/local/lib/fpc/3.2.2/units/aarch64-darwin/rtl"
  do
    if [[ -f "${cand}/system.ppu" ]]; then
      echo "${cand}"
      return 0
    fi
  done
  return 1
}

bootstrap_fpc_324_darwin() {
  local seed_ppca64
  seed_ppca64="$(resolve_seed_ppca64 || true)"
  if [[ -z "${seed_ppca64}" ]]; then
    echo "Installing Free Pascal seed compiler via Homebrew..."
    brew install fpc
    seed_ppca64="$(resolve_seed_ppca64)"
  fi

  local work_dir="${SCRIPT_DIR}/toolchain/fpc-3.2.4-darwin/build"
  local tgz="${work_dir}/fpc-3.2.4.tar.gz"
  local src_dir="${work_dir}/source-release_3_2_4"
  local seed_rtl_dir
  local seed_units_root
  local macos_sdk

  rm -rf "${work_dir}" "${FPC_324_PREFIX}"
  mkdir -p "${work_dir}" "${FPC_324_PREFIX}/bin" "${FPC_324_PREFIX}/units/aarch64-darwin/rtl"

  seed_rtl_dir="$(resolve_rtl_dir "${seed_ppca64}")"
  seed_units_root="$(cd "${seed_rtl_dir}/.." && pwd)"
  macos_sdk="$(xcrun --sdk macosx --show-sdk-path)"

  cat > "${work_dir}/fpc.cfg" <<EOF
-Fu${seed_units_root}/*
-XR${macos_sdk}
-Fl${macos_sdk}/usr/lib
EOF

  echo "Bootstrapping FPC 3.2.4 Darwin aarch64 using seed ${seed_ppca64} (SDK ${macos_sdk})..."
  curl -fsSL "https://gitlab.com/freepascal.org/fpc/source/-/archive/release_3_2_4/source-release_3_2_4.tar.gz" -o "${tgz}"
  tar -xzf "${tgz}" -C "${work_dir}"

  PPC_CONFIG_PATH="${work_dir}" make -C "${src_dir}/compiler" aarch64 \
    FPC="${seed_ppca64}" \
    OVERRIDEVERSIONCHECK=1 \
    OPT="-Fu${seed_units_root}/* -XR${macos_sdk} -Fl${macos_sdk}/usr/lib -O2"
  unset PPC_CONFIG_PATH

  make -C "${src_dir}/rtl" clean all \
    OS_TARGET=darwin \
    CPU_TARGET=aarch64 \
    FPC="${src_dir}/compiler/ppca64" \
    OPT="-n -XR${macos_sdk} -O2 -Cg"

  cp -f "${src_dir}/compiler/ppca64" "${FPC_324_PREFIX}/bin/ppca64"
  chmod +x "${FPC_324_PREFIX}/bin/ppca64"
  cp -f "${src_dir}/rtl/units/aarch64-darwin/"* "${FPC_324_PREFIX}/units/aarch64-darwin/rtl/"
  rm -rf "${work_dir}"
}

PPCA64=""
if [[ -x "${FPC_324_PREFIX}/bin/ppca64" && -f "${FPC_324_PREFIX}/units/aarch64-darwin/rtl/system.ppu" ]]; then
  if [[ "$("${FPC_324_PREFIX}/bin/ppca64" -iV 2>/dev/null || true)" == "3.2.4" ]]; then
    PPCA64="${FPC_324_PREFIX}/bin/ppca64"
  fi
fi

if [[ -z "${PPCA64}" ]]; then
  local_sys_ppca="$(command -v ppca64 2>/dev/null || true)"
  if [[ -n "${local_sys_ppca}" && "$("${local_sys_ppca}" -iV 2>/dev/null || true)" == "3.2.4" ]]; then
    PPCA64="${local_sys_ppca}"
  fi
fi

if [[ -z "${PPCA64}" ]]; then
  bootstrap_fpc_324_darwin
  PPCA64="${FPC_324_PREFIX}/bin/ppca64"
fi

FPC_VER="$("${PPCA64}" -iV)"
if [[ "${FPC_VER}" != "3.2.4" ]]; then
  echo "ERROR: Expected FPC 3.2.4, found '${FPC_VER}' at ${PPCA64}" >&2
  exit 1
fi

RTL_DIR="$(resolve_rtl_dir "${PPCA64}")"
echo "Using FPC compiler: ${PPCA64} (${FPC_VER})"
echo "Using Darwin AArch64 RTL units: ${RTL_DIR}"

build_target_archive() {
  local label="$1"
  local sdk="$2"
  local clang_target="$3"
  local expected_platform="$4"
  local extra_define="$5"
  local obj_dir="$6"
  local out_dir="$7"

  echo "=== Building ${label} (${clang_target}) ==="
  rm -rf "${obj_dir}" "${out_dir}"
  mkdir -p "${obj_dir}" "${out_dir}"

  if [[ -n "${extra_define}" ]]; then
    "${PPCA64}" -n -Tdarwin -Paarch64 -O3 -Cg -a -s \
      "-d${extra_define}" \
      -Fu"${RTL_DIR}" \
      -Fu"${SRC_DIR}" \
      -FU"${obj_dir}" \
      "${SRC_DIR}/meta_pascal_capi.pas"
  else
    "${PPCA64}" -n -Tdarwin -Paarch64 -O3 -Cg -a -s \
      -Fu"${RTL_DIR}" \
      -Fu"${SRC_DIR}" \
      -FU"${obj_dir}" \
      "${SRC_DIR}/meta_pascal_capi.pas"
  fi

  local units=(meta_sha256 meta_pow meta_fuzzy_core meta_fuzzy_tags meta_fuzzy_galleries meta_local_scanner meta_img_probe meta_image_crop meta_lz4 meta_similarity meta_library_stats meta_pascal_capi)
  local objs=()
  for u in "${units[@]}"; do
    local asm_file="${obj_dir}/${u}.s"
    local clean_asm="${obj_dir}/${u}.ios.s"
    local obj_file="${obj_dir}/${u}.o"
    test -f "${asm_file}"

    python3 - "${asm_file}" "${clean_asm}" <<'PYEOF'
import sys, pathlib
src = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace").splitlines(True)
out = []
for line in src:
    stripped = line.strip()
    if stripped.startswith(".macosx_version_min") or stripped.startswith(".build_version "):
        continue
    if "RTTI_$SYSTEM_$$_" in stripped:
        if stripped.startswith((".quad ", ".quad\t", ".xword ", ".xword\t")):
            out.append("\t.quad\t0\n")
            continue
        raise SystemExit(f"ERROR: Unexpected non-data reference to system RTTI: {line!r}")
    out.append(line)
pathlib.Path(sys.argv[2]).write_text("".join(out), encoding="utf-8")
PYEOF

    xcrun --sdk "${sdk}" clang \
      -target "${clang_target}" \
      -c -x assembler \
      -Wno-unused-command-line-argument \
      "${clean_asm}" \
      -o "${obj_file}"

    objs+=("${obj_file}")
  done

  local sync_obj="${obj_dir}/meta_darwin_sync.o"
  xcrun --sdk "${sdk}" clang \
    -target "${clang_target}" \
    -std=c11 -O3 -fno-stack-protector \
    -c "${SRC_DIR}/meta_darwin_sync.c" \
    -o "${sync_obj}"
  objs+=("${sync_obj}")

  local archive="${out_dir}/libmeta_pascal.a"
  xcrun ar rcs "${archive}" "${objs[@]}"
  xcrun ranlib "${archive}"

  echo "--- Verifying ${archive} ---"
  lipo -info "${archive}"
  lipo -info "${archive}" | grep -q "arm64"

  for obj in "${objs[@]}"; do
    local vtool_out
    vtool_out="$(vtool -show-build "${obj}")"
    echo "${vtool_out}" | grep -q "platform ${expected_platform}" || {
      echo "ERROR: ${obj} missing expected platform ${expected_platform}" >&2
      echo "${vtool_out}" >&2
      exit 1
    }
    echo "${vtool_out}" | grep -q "minos 16.0" || {
      echo "ERROR: ${obj} missing minos 16.0" >&2
      echo "${vtool_out}" >&2
      exit 1
    }
  done

  local defined_syms
  defined_syms="$(nm -gU "${archive}")"
  for sym in \
    _meta_pascal_init \
    _meta_pascal_engine_info \
    _meta_pascal_version \
    _meta_pascal_sha256 \
    _meta_pascal_solve_pow_chunk \
    _meta_pascal_fuzzy_load \
    _meta_pascal_fuzzy_clear \
    _meta_pascal_fuzzy_count \
    _meta_pascal_fuzzy_search \
    _meta_pascal_fuzzy_search_with_scores \
    _meta_pascal_gallery_load \
    _meta_pascal_gallery_search \
    _meta_pascal_gallery_clear \
    _meta_pascal_list_download_root_dirs \
    _meta_pascal_scan_gallery_dirs_batch \
    _meta_pascal_scan_free \
    _meta_pascal_probe_image_file \
    _meta_pascal_probe_image_buffer \
    _meta_pascal_crop_analyze_rgba8888 \
    _meta_pascal_lz4_compress_bound \
    _meta_pascal_lz4_set_preset_dict \
    _meta_pascal_lz4_compress \
    _meta_pascal_lz4_decompress \
    _meta_pascal_similarity_query \
    _meta_pascal_library_stats_entity_top \
    _meta_pascal_library_stats_free
  do
    echo "${defined_syms}" | grep -q " ${sym}$" || {
      echo "ERROR: Missing required C-ABI symbol ${sym} in ${archive}" >&2
      echo "${defined_syms}" >&2
      exit 1
    }
  done

  if echo "${defined_syms}" | grep -Eq ' (_main|_PASCALMAIN)$'; then
    echo "ERROR: Forbidden _main or _PASCALMAIN symbol found in ${archive}" >&2
    exit 1
  fi

  if xcrun llvm-objdump -dr "${archive}" 2>/dev/null | grep -Eq 'fpc_pushexceptaddr|fpc_popaddrstack|fpc_reraise|FPC_DIVBYZERO|fpc_divbyzero|SYSTEM_\$\$|INIT\$_'; then
    echo "ERROR: Forbidden FPC RTL/exception/divbyzero disassembly call target in ${archive}" >&2
    exit 1
  fi

  python3 - "${obj_dir}" "${label}" <<'PYEOF'
import re, subprocess, sys
obj_dir, label = sys.argv[1], sys.argv[2]

sync_disasm = subprocess.check_output(
    ["xcrun", "llvm-objdump", "-d", f"{obj_dir}/meta_darwin_sync.o"],
    text=True,
)
for desc, pattern in [
    ("ARM64 'dmb ish' barrier", r"\bdmb\s+ish\b"),
    ("ARM64 'dmb ishld' barrier", r"\bdmb\s+ishld\b"),
    ("ARM64 atomic RMW instruction", r"\b(casal|ldaxr|swpal|stlxr)\b"),
]:
    if not re.search(pattern, sync_disasm):
        print(f"ERROR: Missing {desc} in {obj_dir}/meta_darwin_sync.o", file=sys.stderr)
        print(sync_disasm, file=sys.stderr)
        sys.exit(1)

required_calls = {
    "meta_fuzzy_galleries.o": [
        "_meta_darwin_atomic_cas_i32",
        "_meta_darwin_atomic_xchg_i32",
        "_meta_darwin_atomic_load_acq_i32",
        "_meta_darwin_atomic_store_rel_i32",
        "_meta_darwin_fence_acq",
        "_meta_darwin_fence_seq",
    ],
    "meta_lz4.o": [
        "_meta_darwin_fence_rel",
        "_meta_darwin_fence_acq",
    ],
    "meta_fuzzy_core.o": [
        "_meta_darwin_atomic_load_acq_i32",
        "_meta_darwin_atomic_cas_i32",
        "_meta_darwin_atomic_store_rel_i32",
    ],
    "meta_img_probe.o": [
        "_meta_darwin_open_ro",
    ],
    "meta_local_scanner.o": [
        "_meta_darwin_openat_ro",
    ],
}
for obj_name, syms in required_calls.items():
    disasm = subprocess.check_output(
        ["xcrun", "llvm-objdump", "-dr", f"{obj_dir}/{obj_name}"],
        text=True,
    )
    for sym in syms:
        if sym not in disasm:
            print(f"ERROR: {obj_dir}/{obj_name} does not call {sym}", file=sys.stderr)
            hits = [ln for ln in disasm.splitlines() if "_meta_darwin_" in ln]
            print("Found _meta_darwin_ refs:", hits[:20], file=sys.stderr)
            sys.exit(1)

print(f"OK: Verified ARM64 Darwin barriers, atomics & sync calls in {label}")
PYEOF

  python3 - "${archive}" <<'PYEOF'
import subprocess, sys
archive = sys.argv[1]
allowed = {
    "_malloc", "_free", "_realloc", "_memcpy", "_memset", "_memmove", "_memcmp",
    "_bzero", "___bzero", "___chkstk_darwin",
    "___stack_chk_fail", "___stack_chk_guard",
    "_opendir", "_readdir", "_closedir", "_dirfd",
    "_fstat", "_fstatat", "_open", "_openat", "_read", "_pread", "_close",
    "___error"
}
defined = set()
for line in subprocess.check_output(["nm", "-gU", archive], text=True).splitlines():
    parts = line.split()
    if len(parts) >= 3:
        defined.add(parts[-1])
undef = set()
for line in subprocess.check_output(["nm", "-u", archive], text=True).splitlines():
    s = line.strip()
    if not s or s.endswith(":"):
        continue
    sym = s.split()[-1]
    if sym not in defined and sym not in allowed:
        undef.add(sym)
if undef:
    print("ERROR: Disallowed undefined external symbols in", archive, sorted(undef), file=sys.stderr)
    sys.exit(1)
print("OK: Zero disallowed external symbols in", archive)
PYEOF

  echo "VERIFIED ARCHIVE: ${archive} ($(wc -c < "${archive}") bytes)"
}

verify_darwin_posix_abi() {
  local label="$1"
  local sdk="$2"
  local clang_target="$3"
  mkdir -p "${BUILD_DIR}"
  local probe_c="${BUILD_DIR}/darwin_abi_probe_${sdk}.c"
  local probe_o="${BUILD_DIR}/darwin_abi_probe_${sdk}.o"
  cat > "${probe_c}" <<'CEOF'
#include <stddef.h>
#include <stdint.h>
#include <dirent.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <errno.h>

_Static_assert(sizeof(struct dirent) == 1048, "struct dirent size must match TDarwinDirent");
_Static_assert(offsetof(struct dirent, d_ino) == 0, "d_ino offset mismatch");
_Static_assert(offsetof(struct dirent, d_seekoff) == 8, "d_seekoff offset mismatch");
_Static_assert(offsetof(struct dirent, d_reclen) == 16, "d_reclen offset mismatch");
_Static_assert(offsetof(struct dirent, d_namlen) == 18, "d_namlen offset mismatch");
_Static_assert(offsetof(struct dirent, d_type) == 20, "d_type offset mismatch");
_Static_assert(offsetof(struct dirent, d_name) == 21, "d_name offset mismatch");
_Static_assert(sizeof(struct stat) == 144, "struct stat size must match TDarwinStat");
_Static_assert(offsetof(struct stat, st_mode) == 4, "st_mode offset mismatch");
_Static_assert(offsetof(struct stat, st_mtimespec) == 48, "st_mtimespec offset mismatch");
_Static_assert(offsetof(struct stat, st_size) == 96, "st_size offset mismatch");
_Static_assert(sizeof(off_t) == 8, "off_t must be 64-bit on Darwin ARM64");
_Static_assert(AT_SYMLINK_NOFOLLOW == 0x0020, "AT_SYMLINK_NOFOLLOW mismatch");
_Static_assert(O_RDONLY == 0, "O_RDONLY mismatch");
_Static_assert(DT_DIR == 4 && DT_REG == 8 && DT_LNK == 10, "DT_* mismatch");
_Static_assert(S_IFMT == 0xF000 && S_IFDIR == 0x4000 && S_IFREG == 0x8000, "S_IF* mismatch");
_Static_assert(EPERM == 1 && ENOENT == 2 && EINTR == 4 && EIO == 5 && EACCES == 13 && EBUSY == 16 && ENOTDIR == 20 && EROFS == 30 && ENOTCONN == 57, "Darwin errno constant mismatch");
void *meta_abi_probe_pread(void) { return (void *)&pread; }
void *meta_abi_probe_errno(void) { return (void *)&__error; }
int meta_darwin_abi_probe(void) { return (int)(sizeof(struct dirent) + sizeof(struct stat)); }
CEOF
  xcrun --sdk "${sdk}" clang -target "${clang_target}" -std=c11 -c "${probe_c}" -o "${probe_o}"
  echo "VERIFIED ${label} POSIX ABI: sizeof(struct dirent)=1048, sizeof(struct stat)=144, st_mtimespec.tv_sec@48, st_size@96"
}

verify_darwin_posix_abi "iOS Device (arm64)" "iphoneos" "arm64-apple-ios16.0"
verify_darwin_posix_abi "iOS Simulator (arm64)" "iphonesimulator" "arm64-apple-ios16.0-simulator"

build_target_archive \
  "iOS Device (arm64)" \
  "iphoneos" \
  "arm64-apple-ios16.0" \
  "IOS" \
  "" \
  "${OBJ_ARM64_DIR}" \
  "${IOS_ARM64_DIR}"

build_target_archive \
  "iOS Simulator (arm64)" \
  "iphonesimulator" \
  "arm64-apple-ios16.0-simulator" \
  "IOSSIMULATOR" \
  "META_IOS_SIMULATOR" \
  "${OBJ_SIM_DIR}" \
  "${IOS_SIM_DIR}"

echo "=== Free Pascal iOS static libraries built and verified ==="
