import struct
import sys
import zipfile


REQUIRED_LIBS = (
    "lib/arm64-v8a/libmeta_pascal.so",
    "lib/armeabi-v7a/libmeta_pascal.so",
)


def verify_apk(apk_path: str) -> None:
    if not apk_path.endswith(".apk"):
        raise SystemExit(f"Not an APK: {apk_path}")
    with open(apk_path, "rb") as raw, zipfile.ZipFile(raw) as zf:
        libs = {info.filename: info for info in zf.infolist() if "libmeta_pascal.so" in info.filename}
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
    print(f"Verified dual-ABI uncompressed 16KB-aligned libmeta_pascal.so in APK: {apk_path} ({sorted(libs.keys())})")


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        raise SystemExit("Usage: verify_apk_elfs.py <apk_path> [apk_path ...]")
    for path in argv[1:]:
        verify_apk(path)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
