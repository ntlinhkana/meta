import json
import os
import sys

MANIFEST_PATH = "update-ios.json"


def build_entry(channel_name: str, existing: dict) -> dict:
    altstore_url = os.environ.get("ALTSTORE_SOURCE_URL", "").strip()
    if not altstore_url and existing:
        altstore_url = str(existing.get("altStoreSourceUrl", "")).strip()
    return {
        "versionName": os.environ["VERSION_NAME"],
        "buildNumber": int(os.environ["BUILD_NUMBER"]),
        "versionCode": int(os.environ["VERSION_CODE"]),
        "displayVersion": os.environ["DISPLAY_VERSION"],
        "channel": channel_name,
        "commitSha": os.environ["SHORT_SHA"],
        "commitTitle": os.environ["COMMIT_TITLE"],
        "commitTimestamp": os.environ["COMMIT_TIMESTAMP"],
        "ipaUrl": os.environ["IPA_URL"],
        "altStoreSourceUrl": altstore_url,
        "minIosVersion": "16.0",
        "sha256": os.environ["SHA256"],
        "sizeBytes": int(os.environ["SIZE_BYTES"]),
        "publishedAt": os.environ["PUBLISHED_AT"],
        "changelog": os.environ["CHANGELOG"],
    }


def main() -> int:
    if os.path.isfile(MANIFEST_PATH):
        with open(MANIFEST_PATH, "r", encoding="utf-8") as f:
            manifest = json.load(f)
    else:
        manifest = {
            "schemaVersion": 1,
            "applicationId": "com.kana.meta",
            "minSdk": 0,
            "minIosVersion": "16.0",
        }

    channel = os.environ["CHANNEL"].strip().lower()
    new_vcode = int(os.environ["VERSION_CODE"])
    targets = ("stable", "beta") if channel == "both" else (channel,)
    updated = []
    for target in targets:
        existing = manifest.get(target) or {}
        existing_vc = int(existing.get("versionCode", 0))
        if new_vcode < existing_vc:
            print(f"Skipping monotonic downgrade on {target}: {new_vcode} < {existing_vc}")
            continue
        manifest[target] = build_entry(target, existing)
        updated.append(target)

    if updated:
        with open(MANIFEST_PATH, "w", encoding="utf-8", newline="\n") as f:
            json.dump(manifest, f, indent=2, ensure_ascii=False)
            f.write("\n")

    print(
        f"Updated {MANIFEST_PATH} channels={updated} -> {os.environ['DISPLAY_VERSION']} ({os.environ['SHORT_SHA']})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
