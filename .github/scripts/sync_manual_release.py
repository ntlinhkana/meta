import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.request

from ota_changelog_sanitizer import build_concise_manifest_bullets

SEMVER_BASE_RE = re.compile(r"^(\d+)\.(\d+)")


def base_code_for_version(version_name: str) -> int:
    clean = version_name.split("(", 1)[0].split("-", 1)[0].strip()
    m = SEMVER_BASE_RE.match(clean)
    if not m:
        return 100000
    return (int(m.group(1)) * 100000) + (int(m.group(2)) * 10000)


def main() -> int:
    repo = os.environ["REPO_NAME"]
    tag = os.environ["RELEASE_TAG"]
    token = os.environ["GH_TOKEN"]

    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/releases/tags/{tag}",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "User-Agent": "meta-ota-sync",
        },
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        release = json.loads(resp.read().decode("utf-8"))

    if release.get("draft"):
        print("Release is a draft; skipping update.json sync.")
        return 0

    apk_pat_build = re.compile(r"^Meta_([0-9]+\.[0-9]+(?:\.[0-9]+)?)_(\d+)\.apk$")
    apk_pat_stable = re.compile(r"^Meta_([0-9]+\.[0-9]+(?:\.[0-9]+)?)\.apk$")
    chosen = None
    for asset in release.get("assets", []):
        name = asset.get("name", "")
        if "_debug" in name.lower() or "_pre28" in name.lower():
            continue
        m_build = apk_pat_build.match(name)
        if m_build:
            chosen = (asset, m_build.group(1), int(m_build.group(2)))
            break
        m_stable = apk_pat_stable.match(name)
        if m_stable:
            chosen = (asset, m_stable.group(1), 0)
            break

    if not chosen:
        print(f"No release Meta_<ver>[_<build>].apk asset found on tag {tag}; skipping.")
        return 0

    asset, version_name, build_number = chosen
    base_code = base_code_for_version(version_name)
    version_code = build_number if build_number >= 100000 else base_code + build_number
    display_version = version_name if build_number == 0 else f"{version_name}({build_number})"
    apk_url = asset["browser_download_url"]
    size_bytes = int(asset["size"])
    published_at = release.get("published_at") or os.environ.get("RELEASE_PUBLISHED_AT", "")

    head = subprocess.run(
        ["curl", "-fsIL", "--retry", "5", "--retry-delay", "3", apk_url],
        capture_output=True,
        text=True,
    )
    if head.returncode != 0:
        raise SystemExit(f"Release asset URL failed live HTTP 200 check: {apk_url}\n{head.stderr}")

    digest_raw = (asset.get("digest") or "").strip()
    if digest_raw.startswith("sha256:") and len(digest_raw) == 71:
        sha256_hex = digest_raw.split(":", 1)[1].lower()
    else:
        h = hashlib.sha256()
        dl_req = urllib.request.Request(apk_url, headers={"User-Agent": "meta-ota-sync"})
        with urllib.request.urlopen(dl_req, timeout=120) as dl_resp:
            while True:
                chunk = dl_resp.read(65536)
                if not chunk:
                    break
                h.update(chunk)
        sha256_hex = h.hexdigest()

    with open("update.json", "r", encoding="utf-8") as f:
        manifest = json.load(f)

    channel = (
        "beta"
        if (os.environ.get("RELEASE_PRERELEASE", "").lower() == "true" or "beta" in tag.lower())
        else "stable"
    )

    existing_vc = int((manifest.get(channel) or {}).get("versionCode", 0))
    if version_code < existing_vc:
        print(f"Skipping older release {display_version} (< existing {existing_vc}) for channel {channel}.")
        return 0

    raw_notes = (os.environ.get("RELEASE_BODY") or "").strip()
    if raw_notes:
        raw_lines = [ln.strip() for ln in raw_notes.splitlines() if ln.strip() and not ln.strip().startswith("#")]
        notes = build_concise_manifest_bullets(
            raw_lines,
            f"Meta {display_version} ({channel}).",
            max_bullets=8,
            filter_maintenance=False,
        )
    else:
        notes = (manifest.get(channel) or {}).get("changelog") or f"Meta {display_version} ({channel})."

    manifest[channel] = {
        "versionName": version_name,
        "buildNumber": build_number,
        "versionCode": version_code,
        "displayVersion": display_version,
        "channel": channel,
        "apkUrl": apk_url,
        "sha256": sha256_hex,
        "sizeBytes": size_bytes,
        "publishedAt": published_at,
        "changelog": notes,
    }

    with open("update.json", "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
        f.write("\n")

    print(f"[OK] Synced update.json[{channel}] -> {display_version} ({apk_url}, sha256={sha256_hex[:12]}...)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
