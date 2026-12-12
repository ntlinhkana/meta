#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
SRC_DIR="${SCRIPT_DIR}/src"
TESTS_DIR="${SCRIPT_DIR}/tests"
BUILD_DIR="${SCRIPT_DIR}/build"
TOOLCHAIN_DIR="${SCRIPT_DIR}/toolchain"
BINUTILS_DIR="${TOOLCHAIN_DIR}/binutils"
INSTALL_DIR="${TOOLCHAIN_DIR}/install"
JNILIBS_ROOT="${REPO_ROOT}/app/src/main/jniLibs"

resolve_ndk() {
  for cand in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${NDK_HOME:-}"; do
    if [[ -n "${cand}" && -x "${cand}/toolchains/llvm/prebuilt/linux-x86_64/bin/ld.lld" ]]; then
      echo "${cand}"
      return 0
    fi
  done
  local sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "${sdk_root}" && -d "${sdk_root}/ndk" ]]; then
    local newest
    newest="$(ls -1 "${sdk_root}/ndk" | sort -V | tail -n 1 || true)"
    if [[ -n "${newest}" && -x "${sdk_root}/ndk/${newest}/toolchains/llvm/prebuilt/linux-x86_64/bin/ld.lld" ]]; then
      echo "${sdk_root}/ndk/${newest}"
      return 0
    fi
  fi
  echo "Android NDK r27+ not found. Set ANDROID_NDK_HOME." >&2
  exit 1
}

NDK_ROOT="$(resolve_ndk)"
NDK_PREBUILT="${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64"
NDK_BIN="${NDK_PREBUILT}/bin"
NDK_SYSROOT_LIB="${NDK_PREBUILT}/sysroot/usr/lib"
READOBJ="${NDK_BIN}/llvm-readobj"

if ! command -v fpc >/dev/null 2>&1; then
  echo "Host Free Pascal compiler (fpc) not found on PATH." >&2
  exit 1
fi

HOST_PPC="$(command -v ppcx64 || fpc -PB)"
echo "Host FPC: ${HOST_PPC}"
echo "Android NDK: ${NDK_ROOT}"

mkdir -p "${BINUTILS_DIR}"

write_as_wrapper() {
  local out_path="$1"
  local target_triple="$2"
  local extra_flags="$3"
  cat > "${out_path}" <<EOF
#!/usr/bin/env bash
set -euo pipefail
NDK_CLANG="${NDK_BIN}/clang"
args=(--target=${target_triple} ${extra_flags} -c -x assembler -Wno-unused-command-line-argument)
defsyms=()
input_file=""
while [[ \$# -gt 0 ]]; do
  case "\$1" in
    -EL|-EB|--no-warn|-k|-mthumb-interwork|-meabi=*|-march=*|-mfpu=*|-mfloat-abi=*|-mcpu=*|--gdwarf*)
      shift
      ;;
    --defsym)
      defsyms+=("\$2")
      shift 2
      ;;
    --defsym=*)
      defsyms+=("\${1#--defsym=}")
      shift
      ;;
    -o)
      args+=(-o "\$2")
      shift 2
      ;;
    *)
      if [[ "\$1" != -* && -f "\$1" ]]; then
        input_file="\$1"
      else
        args+=("\$1")
      fi
      shift
      ;;
  esac
done
tmp_asm=""
cleanup() { [[ -n "\${tmp_asm}" && -f "\${tmp_asm}" ]] && rm -f "\${tmp_asm}"; }
trap cleanup EXIT
if [[ -n "\${input_file}" ]]; then
  if [[ \${#defsyms[@]} -gt 0 ]]; then
    tmp_asm="\$(mktemp /tmp/meta_as_XXXXXX.s)"
    for ds in "\${defsyms[@]}"; do
      if [[ "\${ds}" == *=* ]]; then
        echo ".set \${ds%%=*}, \${ds#*=}" >> "\${tmp_asm}"
      else
        echo ".set \${ds}, 1" >> "\${tmp_asm}"
      fi
    done
    abs_in="\$(realpath "\${input_file}")"
    echo ".include \"\${abs_in}\"" >> "\${tmp_asm}"
    args+=("\${tmp_asm}")
  else
    args+=("\${input_file}")
  fi
fi
exec "\${NDK_CLANG}" "\${args[@]}"
EOF
  chmod +x "${out_path}"
}

write_ld_wrapper() {
  local out_path="$1"
  cat > "${out_path}" <<EOF
#!/usr/bin/env bash
set -euo pipefail
NDK_LLD="${NDK_BIN}/ld.lld"
args=()
has_max_page=0
while [[ \$# -gt 0 ]]; do
  case "\$1" in
    -z)
      next="\$2"
      case "\${next}" in
        max-page-size=0x1000|max-page-size=4096|max-page-size=16384|max-page-size=0x4000)
          args+=(-z max-page-size=16384)
          has_max_page=1
          ;;
        common-page-size=0x1000|common-page-size=4096|common-page-size=16384|common-page-size=0x4000)
          args+=(-z common-page-size=16384)
          ;;
        *)
          args+=(-z "\${next}")
          ;;
      esac
      shift 2
      ;;
    -T)
      linkres="\$2"
      if [[ -f "\${linkres}" ]]; then
        python3 - "\${linkres}" <<'PYEOF'
import sys, pathlib
p = pathlib.Path(sys.argv[1])
lines = p.read_text(encoding='utf-8', errors='replace').splitlines(True)
out = []
skip = False
for i, line in enumerate(lines):
    s = line.strip()
    if not skip and s == 'SECTIONS':
        window = ''.join(lines[i:i+13])
        if 'INSERT AFTER .data1' in window:
            skip = True
            continue
    if skip:
        if 'INSERT AFTER .data1' in s:
            skip = False
        continue
    out.append(line)
p.write_text(''.join(out), encoding='utf-8')
PYEOF
      fi
      args+=(-T "\${linkres}")
      shift 2
      ;;
    *)
      args+=("\$1")
      shift
      ;;
  esac
done
if [[ \${has_max_page} -eq 0 ]]; then
  args=(-z max-page-size=16384 -z common-page-size=16384 "\${args[@]}")
fi
exec "\${NDK_LLD}" "\${args[@]}"
EOF
  chmod +x "${out_path}"
}

write_passthrough() {
  local out_path="$1"
  local target_bin="$2"
  cat > "${out_path}" <<EOF
#!/usr/bin/env bash
exec "${target_bin}" "\$@"
EOF
  chmod +x "${out_path}"
}

write_as_wrapper "${BINUTILS_DIR}/aarch64-linux-android-as" "aarch64-linux-android26" ""
write_as_wrapper "${BINUTILS_DIR}/arm-linux-androideabi-as" "armv7a-linux-androideabi26" "-marm -mfpu=vfpv3-d16 -mfloat-abi=softfp"
write_ld_wrapper "${BINUTILS_DIR}/aarch64-linux-android-ld"
write_ld_wrapper "${BINUTILS_DIR}/arm-linux-androideabi-ld"
write_passthrough "${BINUTILS_DIR}/aarch64-linux-android-ar" "${NDK_BIN}/llvm-ar"
write_passthrough "${BINUTILS_DIR}/arm-linux-androideabi-ar" "${NDK_BIN}/llvm-ar"
write_passthrough "${BINUTILS_DIR}/aarch64-linux-android-strip" "${NDK_BIN}/llvm-strip"
write_passthrough "${BINUTILS_DIR}/arm-linux-androideabi-strip" "${NDK_BIN}/llvm-strip"

PPCA64="${INSTALL_DIR}/bin/ppcrossa64"
PPCARM="${INSTALL_DIR}/bin/ppcrossarm"
ARM64_RTL="${INSTALL_DIR}/units/aarch64-android/rtl/system.ppu"
ARM32_RTL="${INSTALL_DIR}/units/arm-android/rtl/system.ppu"

if [[ ! -x "${PPCA64}" || ! -x "${PPCARM}" || ! -f "${ARM64_RTL}" || ! -f "${ARM32_RTL}" ]]; then
  SRC_ROOT="${TOOLCHAIN_DIR}/source-release_3_2_2"
  if [[ ! -f "${SRC_ROOT}/compiler/pp.pas" ]]; then
    mkdir -p "${TOOLCHAIN_DIR}"
    TAR_PATH="${TOOLCHAIN_DIR}/fpc-3.2.2.tar.gz"
    echo "Downloading official FPC 3.2.2 source archive..."
    curl -fsSL -o "${TAR_PATH}" "https://gitlab.com/freepascal.org/fpc/source/-/archive/release_3_2_2/source-release_3_2_2.tar.gz"
    tar -xzf "${TAR_PATH}" -C "${TOOLCHAIN_DIR}"
  fi

  python3 - "${SRC_ROOT}/compiler/arm/agarmgas.pas" <<'PYEOF'
import sys, pathlib
p = pathlib.Path(sys.argv[1])
txt = p.read_text(encoding='utf-8')
old = 'if GenerateThumb2Code then'
new = 'if GenerateThumb2Code or (target_info.system = system_arm_android) then'
if old in txt and new not in txt:
    p.write_text(txt.replace(old, new, 1), encoding='utf-8')
PYEOF

  mkdir -p "${INSTALL_DIR}/bin" "${INSTALL_DIR}/units/aarch64-android/rtl" "${INSTALL_DIR}/units/arm-android/rtl"
  export PATH="${BINUTILS_DIR}:${PATH}"

  if [[ ! -x "${PPCA64}" || ! -f "${ARM64_RTL}" ]]; then
    echo "Bootstrapping FPC 3.2.2 aarch64-android cross-compiler & RTL..."
    make -C "${SRC_ROOT}/compiler" aarch64 FPC="${HOST_PPC}" OPT="-O2"
    cp -f "${SRC_ROOT}/compiler/ppca64" "${PPCA64}"
    chmod +x "${PPCA64}"
    make -C "${SRC_ROOT}/rtl" clean OS_TARGET=android CPU_TARGET=aarch64 FPC="${PPCA64}" || true
    make -C "${SRC_ROOT}/rtl" all OS_TARGET=android CPU_TARGET=aarch64 FPC="${PPCA64}" \
      BINUTILSPREFIX=aarch64-linux-android- CROSSBINDIR="${BINUTILS_DIR}" \
      OPT="-n -O2 -Cg -FD${BINUTILS_DIR} -Fl${NDK_SYSROOT_LIB}/aarch64-linux-android/26"
    cp -f "${SRC_ROOT}/rtl/units/aarch64-android/"* "${INSTALL_DIR}/units/aarch64-android/rtl/"
  fi

  if [[ ! -x "${PPCARM}" || ! -f "${ARM32_RTL}" ]]; then
    echo "Bootstrapping FPC 3.2.2 arm-android cross-compiler & RTL..."
    make -C "${SRC_ROOT}/compiler" arm FPC="${HOST_PPC}" OPT="-O2"
    cp -f "${SRC_ROOT}/compiler/ppcarm" "${PPCARM}"
    chmod +x "${PPCARM}"
    make -C "${SRC_ROOT}/rtl" clean OS_TARGET=android CPU_TARGET=arm FPC="${PPCARM}" || true
    make -C "${SRC_ROOT}/rtl" all OS_TARGET=android CPU_TARGET=arm FPC="${PPCARM}" \
      BINUTILSPREFIX=arm-linux-androideabi- CROSSBINDIR="${BINUTILS_DIR}" \
      OPT="-n -O2 -Cg -CpARMv7A -CfVFPV3_D16 -FD${BINUTILS_DIR} -Fl${NDK_SYSROOT_LIB}/arm-linux-androideabi/26"
    cp -f "${SRC_ROOT}/rtl/units/arm-android/"* "${INSTALL_DIR}/units/arm-android/rtl/"
  fi
fi

echo "=== Compiling & running host Pascal tests ==="
mkdir -p "${BUILD_DIR}/host"
fpc -O2 -Fu"${SRC_DIR}" -FU"${BUILD_DIR}/host" -o"${BUILD_DIR}/host/test_meta_core" "${TESTS_DIR}/test_meta_core.lpr"
"${BUILD_DIR}/host/test_meta_core"

echo "=== Building arm64-v8a libmeta_pascal.so (API 26, 16KB aligned) ==="
mkdir -p "${BUILD_DIR}/arm64-v8a" "${JNILIBS_ROOT}/arm64-v8a"
ARM64_SO="${JNILIBS_ROOT}/arm64-v8a/libmeta_pascal.so"
"${PPCA64}" -n -Tandroid -Paarch64 -O3 -Cg -CX -XX -Xs \
  -XPaarch64-linux-android- \
  -FD"${BINUTILS_DIR}" \
  -Fu"${INSTALL_DIR}/units/aarch64-android/rtl" \
  -Fu"${SRC_DIR}" \
  -Fl"${NDK_SYSROOT_LIB}/aarch64-linux-android/26" \
  -FU"${BUILD_DIR}/arm64-v8a" \
  -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 \
  -o"${ARM64_SO}" \
  "${SRC_DIR}/meta_pascal.lpr"

echo "=== Building armeabi-v7a libmeta_pascal.so (API 26, ARMv7-A VFPv3-D16) ==="
mkdir -p "${BUILD_DIR}/armeabi-v7a" "${JNILIBS_ROOT}/armeabi-v7a"
ARM32_SO="${JNILIBS_ROOT}/armeabi-v7a/libmeta_pascal.so"
"${PPCARM}" -n -Tandroid -Parm -CpARMv7A -CfVFPV3_D16 -O3 -Cg -CX -XX -Xs \
  -XParm-linux-androideabi- \
  -FD"${BINUTILS_DIR}" \
  -Fu"${INSTALL_DIR}/units/arm-android/rtl" \
  -Fu"${SRC_DIR}" \
  -Fl"${NDK_SYSROOT_LIB}/arm-linux-androideabi/26" \
  -FU"${BUILD_DIR}/armeabi-v7a" \
  -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 \
  -o"${ARM32_SO}" \
  "${SRC_DIR}/meta_pascal.lpr"

verify_so() {
  local so_path="$1"
  local abi="$2"
  local min_align="$3"
  python3 - "${READOBJ}" "${so_path}" "${abi}" "${min_align}" <<'PYEOF'
import re, subprocess, sys
readobj, so_path, abi, min_align = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
ph = subprocess.check_output([readobj, '--program-headers', so_path], text=True)
aligns = [int(m.group(1)) for m in re.finditer(r'Type:\s+PT_LOAD[\s\S]*?Alignment:\s+(\d+)', ph)]
assert aligns, f'{abi}: no PT_LOAD segments'
for a in aligns:
    assert a >= min_align, f'{abi}: PT_LOAD alignment {a} < {min_align}'
syms = subprocess.check_output([readobj, '--dyn-syms', so_path], text=True)
for req in (
    'JNI_OnLoad',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetEngineInfo',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSha256',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSolvePowChunk',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeLoadTagIndex',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeClearTagIndex',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeGetTagIndexCount',
    'Java_com_kana_meta_data_nativebridge_PascalEngine_nativeSearchTags',
):
    assert req in syms, f'{abi}: missing symbol {req}'
needed = subprocess.check_output([readobj, '--needed-libs', so_path], text=True)
assert 'libpthread.so' not in needed, f'{abi}: invalid DT_NEEDED libpthread.so'
dyn = subprocess.check_output([readobj, '--dynamic-table', so_path], text=True)
assert 'TEXTREL' not in dyn, f'{abi}: forbidden TEXTREL found'
print(f'[OK] {abi}: {so_path} (PT_LOADs={len(aligns)}, minAlign>={min_align}, symbols verified)')
PYEOF
}

verify_so "${ARM64_SO}" "arm64-v8a" 16384
verify_so "${ARM32_SO}" "armeabi-v7a" 4096
echo "=== Dual-ABI Pascal native build completed successfully ==="
