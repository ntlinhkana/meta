import hashlib
import os
import plistlib
import subprocess
import sys
import tempfile
import zipfile


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def verify_ipa(ipa_path: str) -> dict:
    assert os.path.isfile(ipa_path), f"Missing IPA: {ipa_path}"
    with open(ipa_path, "rb") as f:
        magic = f.read(4)
    assert magic == b"PK\x03\x04", f"IPA is not a valid ZIP archive: {magic!r}"

    with zipfile.ZipFile(ipa_path, "r") as z:
        names = set(z.namelist())
        assert "Payload/Meta.app/Meta" in names, "Missing Payload/Meta.app/Meta binary"
        assert "Payload/Meta.app/Info.plist" in names, "Missing Payload/Meta.app/Info.plist"
        assets_car = [n for n in names if n == "Payload/Meta.app/Assets.car"]
        assert assets_car and z.getinfo(assets_car[0]).file_size > 0, "Missing or empty Assets.car"
        compose_res = [n for n in names if "compose-resources" in n]
        assert compose_res, f"Missing Compose Multiplatform resources in IPA! Top entries: {sorted(list(names))[:40]}"
        filter_preview = [n for n in compose_res if n.endswith("img_filter_preview.webp")]
        assert filter_preview, "Missing img_filter_preview.webp in IPA compose-resources!"

        with tempfile.TemporaryDirectory() as tmp:
            z.extract("Payload/Meta.app/Meta", tmp)
            z.extract("Payload/Meta.app/Info.plist", tmp)
            bin_path = os.path.join(tmp, "Payload/Meta.app/Meta")
            plist_path = os.path.join(tmp, "Payload/Meta.app/Info.plist")

            lipo_out = subprocess.check_output(["lipo", "-info", bin_path], text=True).strip()
            print("lipo -info:", lipo_out)
            assert "arm64" in lipo_out and "x86_64" not in lipo_out, f"Unexpected arch: {lipo_out}"

            subprocess.check_call(["plutil", "-lint", plist_path])
            with open(plist_path, "rb") as pf:
                plist = plistlib.load(pf)

            assert plist.get("CADisableMinimumFrameDurationOnPhone") is True, "Missing 120Hz ProMotion key"
            assert plist.get("UIFileSharingEnabled") is True, "Missing UIFileSharingEnabled"
            assert plist.get("NSFaceIDUsageDescription"), "Missing NSFaceIDUsageDescription"
            assert plist.get("NSPhotoLibraryAddUsageDescription"), "Missing NSPhotoLibraryAddUsageDescription"
            assert plist.get("CFBundleIdentifier") == "com.kana.meta", f"Bad bundle id: {plist.get('CFBundleIdentifier')}"
            assert plist.get("MinimumOSVersion") == "16.0", f"Bad min OS: {plist.get('MinimumOSVersion')}"
            required_bg_modes = ("fetch", "processing")
            bg_modes = plist.get("UIBackgroundModes") or []
            for req_mode in required_bg_modes:
                assert req_mode in bg_modes, f"Missing {req_mode} in Info.plist UIBackgroundModes: {bg_modes}"
            print(f"VERIFIED UIBackgroundModes -> {required_bg_modes}")
            required_bg_tasks = (
                "com.kana.meta.downloads",
                "com.kana.meta.tagsync",
                "com.kana.meta.cachehygiene",
            )
            bg_tasks = plist.get("BGTaskSchedulerPermittedIdentifiers") or []
            for req_bg in required_bg_tasks:
                assert req_bg in bg_tasks, f"Missing {req_bg} in Info.plist BGTaskSchedulerPermittedIdentifiers: {bg_tasks}"
            print(f"VERIFIED BGTaskSchedulerPermittedIdentifiers -> {required_bg_tasks}")
            cf_icons = plist.get("CFBundleIcons") or {}
            alt_icons = cf_icons.get("CFBundleAlternateIcons") or {}
            required_alt_icons = ("OledIcon", "CrimsonIcon", "CobaltIcon", "PaperIcon", "CalculatorIcon")
            for req_icon in required_alt_icons:
                assert req_icon in alt_icons, f"Missing {req_icon} in Info.plist CFBundleAlternateIcons: {cf_icons}"
            print(f"VERIFIED CFBundleAlternateIcons -> {required_alt_icons} IN COMPILED Info.plist")
            cf_icons_ipad = plist.get("CFBundleIcons~ipad") or {}
            alt_icons_ipad = cf_icons_ipad.get("CFBundleAlternateIcons") or {}
            for req_icon in required_alt_icons:
                assert req_icon in alt_icons_ipad, f"Missing {req_icon} in Info.plist CFBundleIcons~ipad CFBundleAlternateIcons: {cf_icons_ipad}"
            print(f"VERIFIED CFBundleIcons~ipad CFBundleAlternateIcons -> {required_alt_icons}")

            with open(bin_path, "rb") as bf:
                bin_bytes = bf.read()
            assert b"FPC 3.2.4 (aarch64-ios, static C-ABI v2)" in bin_bytes, (
                "Missing linked Free Pascal 3.2.4 static core v2 banner in Meta binary!"
            )
            print("VERIFIED PASCAL STATIC CORE BANNER IN Payload/Meta.app/Meta")

    size_bytes = os.path.getsize(ipa_path)
    size_mb = size_bytes / (1024 * 1024)
    digest = sha256_file(ipa_path)
    return {
        "compose_resources_entries": str(len(compose_res)),
        "size_bytes": str(size_bytes),
        "size_mb": f"{size_mb:.2f}",
        "sha256": digest,
    }


def main() -> int:
    if len(sys.argv) < 2:
        raise SystemExit("Usage: ios_verify_ipa.py <path-to-ipa>")
    ipa_path = sys.argv[1]
    result = verify_ipa(ipa_path)
    print(f"VERIFIED IPA: {ipa_path}")
    print(f"COMPOSE_RESOURCES_ENTRIES={result['compose_resources_entries']}")
    print(f"SIZE_BYTES={result['size_bytes']}")
    print(f"SIZE_MB={result['size_mb']}")
    print(f"SHA256={result['sha256']}")

    gh_out = os.environ.get("GITHUB_OUTPUT", "").strip()
    if gh_out:
        with open(gh_out, "a", encoding="utf-8", newline="\n") as fh:
            for k, v in result.items():
                fh.write(f"{k}={v}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
