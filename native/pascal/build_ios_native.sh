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
  local jobs
  jobs="$(sysctl -n hw.ncpu 2>/dev/null || echo 4)"

  rm -rf "${work_dir}" "${FPC_324_PREFIX}"
  mkdir -p "${work_dir}" "${FPC_324_PREFIX}/bin" "${FPC_324_PREFIX}/units/aarch64-darwin/rtl"

  echo "Bootstrapping FPC 3.2.4 Darwin aarch64 using seed ${seed_ppca64}..."
  curl -fsSL "https://gitlab.com/freepascal.org/fpc/source/-/archive/release_3_2_4/source-release_3_2_4.tar.gz" -o "${tgz}"
  tar -xzf "${tgz}" -C "${work_dir}" "source-release_3_2_4/compiler" "source-release_3_2_4/rtl"

  make -j"${jobs}" -C "${src_dir}/compiler" aarch64 FPC="${seed_ppca64}" OVERRIDEVERSIONCHECK=1 OPT="-O2"
  make -j"${jobs}" -C "${src_dir}/rtl" all OS_TARGET=darwin CPU_TARGET=aarch64 FPC="${src_dir}/compiler/ppca64" OPT="-n -O2 -Cg"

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

  local units=(meta_sha256 meta_pow meta_fuzzy_core meta_fuzzy_tags meta_fuzzy_galleries meta_pascal_capi)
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
    _meta_pascal_engine_info \
    _meta_pascal_sha256 \
    _meta_pascal_solve_pow_chunk \
    _meta_pascal_fuzzy_load \
    _meta_pascal_fuzzy_clear \
    _meta_pascal_fuzzy_count \
    _meta_pascal_fuzzy_search \
    _meta_pascal_gallery_load \
    _meta_pascal_gallery_search \
    _meta_pascal_gallery_clear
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

  python3 - "${archive}" <<'PYEOF'
import subprocess, sys
archive = sys.argv[1]
allowed = {"_malloc", "_free", "_memcpy", "_memset", "_memmove", "_bzero", "___bzero", "___chkstk_darwin"}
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
