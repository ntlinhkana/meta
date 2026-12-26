import hashlib
import struct
import sys
import zipfile


REQUIRED_LIBS = (
    "lib/arm64-v8a/libmeta_pascal.so",
    "lib/armeabi-v7a/libmeta_pascal.so",
)

REQUIRED_ROOTD = (
    ("assets/bin/arm64-v8a/meta_rootd", "arm64", 2, 183, True),
    ("assets/bin/armeabi-v7a/meta_rootd", "armv7", 1, 40, False),
)
ROOTD_PROPS_ENTRY = "assets/bin/rootd_sha256.properties"


def parse_properties(text: str) -> dict[str, str]:
    props: dict[str, str] = {}
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        props[k.strip()] = v.strip()
    return props


def verify_rootd_elf(
    apk_path: str,
    entry_name: str,
    data: bytes,
    expected_class: int,
    expected_machine: int,
    require_16k_pt_load: bool,
) -> None:
    if len(data) < 64 or data[:4] != b"\x7fELF":
        raise SystemExit(f"{entry_name} is not a valid ELF binary in {apk_path}")
    ei_class = data[4]
    ei_data = data[5]
    if ei_class != expected_class or ei_data != 1:
        raise SystemExit(
            f"{entry_name} ELF class/endian mismatch (class={ei_class}, data={ei_data}) in {apk_path}"
        )
    if ei_class == 2:
        e_type, e_machine = struct.unpack_from("<HH", data, 16)
        e_phoff = struct.unpack_from("<Q", data, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    else:
        e_type, e_machine = struct.unpack_from("<HH", data, 16)
        e_phoff = struct.unpack_from("<I", data, 28)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 42)
    if e_type != 3:
        raise SystemExit(f"{entry_name} must be ET_DYN PIE (e_type={e_type}) in {apk_path}")
    if e_machine != expected_machine:
        raise SystemExit(
            f"{entry_name} machine mismatch (e_machine={e_machine}, expected {expected_machine}) in {apk_path}"
        )
    pt_load_count = 0
    for idx in range(e_phnum):
        off = e_phoff + idx * e_phentsize
        if off + e_phentsize > len(data):
            raise SystemExit(f"{entry_name} truncated program header {idx} in {apk_path}")
        if ei_class == 2:
            p_type = struct.unpack_from("<I", data, off)[0]
            p_align = struct.unpack_from("<Q", data, off + 48)[0]
        else:
            p_type = struct.unpack_from("<I", data, off)[0]
            p_align = struct.unpack_from("<I", data, off + 28)[0]
        if p_type == 1:
            pt_load_count += 1
            if require_16k_pt_load and p_align < 16384:
                raise SystemExit(
                    f"{entry_name} PT_LOAD #{idx} p_align={p_align} < 16384 in {apk_path}"
                )
    if pt_load_count == 0:
        raise SystemExit(f"{entry_name} has zero PT_LOAD segments in {apk_path}")


def verify_apk(apk_path: str) -> None:
    if not apk_path.endswith(".apk"):
        raise SystemExit(f"Not an APK: {apk_path}")
    with open(apk_path, "rb") as raw, zipfile.ZipFile(raw) as zf:
        by_name = {info.filename: info for info in zf.infolist()}
        libs = {name: info for name, info in by_name.items() if "libmeta_pascal.so" in name}
        for req in REQUIRED_LIBS:
            if req not in libs:
                raise SystemExit(f"Missing {req} in {apk_path}")
            info = libs[req]
            if info.compress_type != 0:
                raise SystemExit(f"{req} must be stored uncompressed in {apk_path}")
            raw.seek(info.header_offset)
            header = raw.read(30)
            sig, _, _, _, _, _, _, _, _, flen, elen = struct.unpack("<IHHHHHIIIHH", header)
            if sig != 0x04034B50:
                raise SystemExit(f"Invalid ZIP local file header for {req} in {apk_path}")
            data_off = info.header_offset + 30 + flen + elen
            if "arm64-v8a" in req and data_off % 16384 != 0:
                raise SystemExit(f"arm64-v8a offset not 16KB aligned ({data_off}) in {apk_path}")

        if ROOTD_PROPS_ENTRY not in by_name:
            raise SystemExit(f"Missing {ROOTD_PROPS_ENTRY} in {apk_path}")
        rootd_props = parse_properties(zf.read(ROOTD_PROPS_ENTRY).decode("utf-8"))
        for entry_name, key_prefix, exp_class, exp_machine, req_16k in REQUIRED_ROOTD:
            if entry_name not in by_name:
                raise SystemExit(f"Missing {entry_name} in {apk_path}")
            data = zf.read(entry_name)
            actual_sha = hashlib.sha256(data).hexdigest().lower()
            expected_sha = rootd_props.get(f"{key_prefix}_sha256", "").lower()
            expected_size = rootd_props.get(f"{key_prefix}_size", "")
            if not expected_sha or actual_sha != expected_sha:
                raise SystemExit(
                    f"{entry_name} SHA-256 mismatch in {apk_path}: actual={actual_sha}, props={expected_sha}"
                )
            if str(len(data)) != expected_size:
                raise SystemExit(
                    f"{entry_name} byte size mismatch in {apk_path}: actual={len(data)}, props={expected_size}"
                )
            verify_rootd_elf(apk_path, entry_name, data, exp_class, exp_machine, req_16k)

    print(
        f"Verified dual-ABI 16KB libmeta_pascal.so + dual-ABI PIE meta_rootd (SHA-256 matched) in APK: {apk_path}"
    )


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        raise SystemExit("Usage: verify_apk_elfs.py <apk_path> [apk_path ...]")
    for path in argv[1:]:
        verify_apk(path)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
