#!/usr/bin/env bash
set -euo pipefail

FPC_VERSION="3.2.4"
FPC_TAG="release_3_2_4"
FPC_SOURCE_URL="https://gitlab.com/freepascal.org/fpc/source/-/archive/${FPC_TAG}/source-${FPC_TAG}.tar.gz"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
SRC_DIR="${SCRIPT_DIR}/src"
TOOLS_DIR="${SCRIPT_DIR}/tools"
BUILD_DIR="${SCRIPT_DIR}/build"
TOOLCHAIN_DIR="${SCRIPT_DIR}/toolchain"
FPC_TOOLCHAIN_DIR="${TOOLCHAIN_DIR}/fpc-${FPC_VERSION}"
BINUTILS_DIR="${TOOLCHAIN_DIR}/binutils"
INSTALL_DIR="${FPC_TOOLCHAIN_DIR}/install"
JNILIBS_ROOT="${REPO_ROOT}/app/src/main/jniLibs"
RTL_PATCH_STAMP="${INSTALL_DIR}/android_fpc324_seccomp_v4b.stamp"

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
NDK_JNI_H="${NDK_PREBUILT}/sysroot/usr/include/jni.h"
READOBJ="${NDK_BIN}/llvm-readobj"
OBJDUMP="${NDK_BIN}/llvm-objdump"
NM_BIN="${NDK_BIN}/llvm-nm"
STRIP_BIN="${NDK_BIN}/llvm-strip"
CLANG="${NDK_BIN}/clang"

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
args=(-O2 --icf=safe "\${args[@]}")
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

if [[ ! -f "${RTL_PATCH_STAMP}" || ! -x "${PPCA64}" || ! -x "${PPCARM}" || ! -f "${ARM64_RTL}" || ! -f "${ARM32_RTL}" ]]; then
  SRC_ROOT="${FPC_TOOLCHAIN_DIR}/source-${FPC_TAG}"
  if [[ ! -f "${SRC_ROOT}/compiler/pp.pas" ]]; then
    mkdir -p "${FPC_TOOLCHAIN_DIR}"
    TAR_PATH="${FPC_TOOLCHAIN_DIR}/fpc-${FPC_VERSION}.tar.gz"
    echo "Downloading official FPC ${FPC_VERSION} source archive..."
    curl -fsSL -o "${TAR_PATH}" "${FPC_SOURCE_URL}"
    tar -xzf "${TAR_PATH}" -C "${FPC_TOOLCHAIN_DIR}"
  fi

  python3 "${TOOLS_DIR}/patch_fpc_android_rtl.py" "${SRC_ROOT}"

  mkdir -p "${INSTALL_DIR}/bin" "${INSTALL_DIR}/units/aarch64-android/rtl" "${INSTALL_DIR}/units/arm-android/rtl"
  export PATH="${BINUTILS_DIR}:${PATH}"

  if [[ ! -x "${PPCA64}" ]]; then
    echo "Bootstrapping FPC ${FPC_VERSION} aarch64-android cross-compiler..."
    make -C "${SRC_ROOT}/compiler" aarch64 FPC="${HOST_PPC}" OVERRIDEVERSIONCHECK=1 OPT="-O2"
    cp -f "${SRC_ROOT}/compiler/ppca64" "${PPCA64}"
    chmod +x "${PPCA64}"
  fi

  if [[ ! -f "${RTL_PATCH_STAMP}" || ! -f "${ARM64_RTL}" ]]; then
    echo "Building seccomp-safe FPC ${FPC_VERSION} aarch64-android RTL..."
    make -C "${SRC_ROOT}/rtl" clean OS_TARGET=android CPU_TARGET=aarch64 FPC="${PPCA64}" || true
    make -C "${SRC_ROOT}/rtl" all OS_TARGET=android CPU_TARGET=aarch64 FPC="${PPCA64}" \
      BINUTILSPREFIX=aarch64-linux-android- CROSSBINDIR="${BINUTILS_DIR}" \
      OPT="-n -O2 -Cg -FD${BINUTILS_DIR} -Fl${NDK_SYSROOT_LIB}/aarch64-linux-android/26"
    cp -f "${SRC_ROOT}/rtl/units/aarch64-android/"* "${INSTALL_DIR}/units/aarch64-android/rtl/"
  fi

  if [[ ! -x "${PPCARM}" ]]; then
    echo "Bootstrapping FPC ${FPC_VERSION} arm-android cross-compiler..."
    make -C "${SRC_ROOT}/compiler" arm FPC="${HOST_PPC}" OVERRIDEVERSIONCHECK=1 OPT="-O2"
    cp -f "${SRC_ROOT}/compiler/ppcarm" "${PPCARM}"
    chmod +x "${PPCARM}"
  fi

  if [[ ! -f "${RTL_PATCH_STAMP}" || ! -f "${ARM32_RTL}" ]]; then
    echo "Building seccomp-safe FPC ${FPC_VERSION} arm-android RTL..."
    make -C "${SRC_ROOT}/rtl" clean OS_TARGET=android CPU_TARGET=arm FPC="${PPCARM}" || true
    make -C "${SRC_ROOT}/rtl" all OS_TARGET=android CPU_TARGET=arm FPC="${PPCARM}" \
      BINUTILSPREFIX=arm-linux-androideabi- CROSSBINDIR="${BINUTILS_DIR}" \
      OPT="-n -O2 -Cg -CpARMv7A -CfVFPV3_D16 -FD${BINUTILS_DIR} -Fl${NDK_SYSROOT_LIB}/arm-linux-androideabi/26"
    cp -f "${SRC_ROOT}/rtl/units/arm-android/"* "${INSTALL_DIR}/units/arm-android/rtl/"
  fi

  printf 'v4b-fpc324-seccomp-slim-rtl' > "${RTL_PATCH_STAMP}"
fi

echo "Cross aarch64 FPC: $("${PPCA64}" -iV)"
echo "Cross arm FPC: $("${PPCARM}" -iV)"

echo "=== Building arm64-v8a libmeta_pascal.so (API 26, 16KB aligned) ==="
mkdir -p "${BUILD_DIR}/arm64-v8a" "${JNILIBS_ROOT}/arm64-v8a"
ARM64_SO="${JNILIBS_ROOT}/arm64-v8a/libmeta_pascal.so"
ARM64_UNSTRIPPED="${BUILD_DIR}/arm64-v8a/libmeta_pascal.unstripped.so"
"${PPCA64}" -n -Tandroid -Paarch64 -O3 -Cg -CX -XX \
  -XPaarch64-linux-android- \
  -FD"${BINUTILS_DIR}" \
  -Fu"${INSTALL_DIR}/units/aarch64-android/rtl" \
  -Fu"${SRC_DIR}" \
  -Fl"${NDK_SYSROOT_LIB}/aarch64-linux-android/26" \
  -FU"${BUILD_DIR}/arm64-v8a" \
  -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 \
  -o"${ARM64_UNSTRIPPED}" \
  "${SRC_DIR}/meta_pascal.lpr"
"${STRIP_BIN}" --strip-all -o "${ARM64_SO}" "${ARM64_UNSTRIPPED}"

echo "=== Building armeabi-v7a libmeta_pascal.so (API 26, ARMv7-A VFPv3-D16) ==="
mkdir -p "${BUILD_DIR}/armeabi-v7a" "${JNILIBS_ROOT}/armeabi-v7a"
ARM32_SO="${JNILIBS_ROOT}/armeabi-v7a/libmeta_pascal.so"
ARM32_UNSTRIPPED="${BUILD_DIR}/armeabi-v7a/libmeta_pascal.unstripped.so"
"${PPCARM}" -n -Tandroid -Parm -CpARMv7A -CfVFPV3_D16 -O3 -Cg -CX -XX \
  -XParm-linux-androideabi- \
  -FD"${BINUTILS_DIR}" \
  -Fu"${INSTALL_DIR}/units/arm-android/rtl" \
  -Fu"${SRC_DIR}" \
  -Fl"${NDK_SYSROOT_LIB}/arm-linux-androideabi/26" \
  -FU"${BUILD_DIR}/armeabi-v7a" \
  -k-z -kmax-page-size=16384 -k-z -kcommon-page-size=16384 \
  -o"${ARM32_UNSTRIPPED}" \
  "${SRC_DIR}/meta_pascal.lpr"
"${STRIP_BIN}" --strip-all -o "${ARM32_SO}" "${ARM32_UNSTRIPPED}"

echo "=== Verifying NDK jni.h vtable & Android ELF seccomp/alignment invariants ==="
python3 "${TOOLS_DIR}/verify_jni_vtable.py" \
  --jni-h "${NDK_JNI_H}" \
  --jni-pas "${SRC_DIR}/jni_minimal.pas" \
  --clang "${CLANG}" \
  --scanner-pas "${SRC_DIR}/meta_local_scanner.pas" \
  --readobj "${READOBJ}" \
  --objdump "${OBJDUMP}" \
  --nm "${NM_BIN}" \
  --expect-fpc-version "${FPC_VERSION}" \
  --unstripped-so "arm64-v8a:${ARM64_UNSTRIPPED}" \
  --unstripped-so "armeabi-v7a:${ARM32_UNSTRIPPED}" \
  --so "arm64-v8a:16384:${ARM64_SO}" \
  --so "armeabi-v7a:4096:${ARM32_SO}"
echo "=== Dual-ABI FPC ${FPC_VERSION} Pascal native build completed successfully ==="
