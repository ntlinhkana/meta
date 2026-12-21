import json
import os
import sys


def build_entry(channel_name: str) -> dict:
    entry = {
        "versionName": os.environ["VERSION_NAME"],
        "buildNumber": int(os.environ["BUILD_NUMBER"]),
        "versionCode": int(os.environ["VERSION_CODE"]),
        "displayVersion": os.environ["DISPLAY_VERSION"],
        "channel": channel_name,
        "commitSha": os.environ["SHORT_SHA"],
        "commitTitle": os.environ["COMMIT_TITLE"],
        "commitTimestamp": os.environ["COMMIT_TIMESTAMP"],
        "apkUrl": os.environ["APK_URL"],
        "sha256": os.environ["SHA256"],
        "sizeBytes": int(os.environ["SIZE_BYTES"]),
        "publishedAt": os.environ["PUBLISHED_AT"],
        "changelog": os.environ["CHANGELOG"],
    }
    celebi_url = os.environ.get("CELEBI_APK_URL", "").strip()
    celebi_sha = os.environ.get("CELEBI_SHA256", "").strip()
    celebi_size = int(os.environ.get("CELEBI_SIZE_BYTES", "0") or "0")
    celebi_min_sdk = int(os.environ.get("CELEBI_MIN_SDK", "34") or "34")
    if celebi_url and len(celebi_sha) == 64:
        entry["celebiApkUrl"] = celebi_url
        entry["celebiSha256"] = celebi_sha
        entry["celebiSizeBytes"] = celebi_size
        entry["celebiMinSdk"] = max(34, celebi_min_sdk)
    return entry


def main() -> int:
    with open("update.json", "r", encoding="utf-8") as f:
        manifest = json.load(f)

    manifest["celebiMinSdk"] = max(34, int(os.environ.get("CELEBI_MIN_SDK", "34") or "34"))
    channel = os.environ["CHANNEL"].strip()
    new_vcode = int(os.environ["VERSION_CODE"])
    targets = ("stable", "beta") if channel == "both" else (channel,)
    updated = []
    for target in targets:
        existing_vc = int((manifest.get(target) or {}).get("versionCode", 0))
        if new_vcode < existing_vc:
            print(f"Skipping monotonic downgrade on {target}: {new_vcode} < {existing_vc}")
            continue
        manifest[target] = build_entry(target)
        updated.append(target)

    if updated:
        with open("update.json", "w", encoding="utf-8") as f:
            json.dump(manifest, f, indent=2, ensure_ascii=False)
            f.write("\n")

    print(f"Updated update.json channels={updated} -> {os.environ['DISPLAY_VERSION']} ({os.environ['SHORT_SHA']})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
