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


def verify_asset_url(apk_url: str, expected_bytes: int) -> None:
    head = subprocess.run(
        ["curl", "-fsIL", "--retry", "5", "--retry-delay", "3", apk_url],
        capture_output=True,
        text=True,
    )
    if head.returncode != 0:
        raise SystemExit(f"Release asset URL failed live HTTP 200 check: {apk_url}\n{head.stderr}")
    blocks = [b for b in head.stdout.replace("\r", "").split("\n\n") if b.strip()]
    final_block = blocks[-1] if blocks else ""
    if not re.search(r"^HTTP/[0-9.]+ 200\b", final_block, re.IGNORECASE | re.MULTILINE):
        raise SystemExit(f"Release asset URL did not return final HTTP 200: {apk_url}")
    if re.search(r"^content-type:\s*text/html", final_block, re.IGNORECASE | re.MULTILINE):
        raise SystemExit(f"Release asset URL returned text/html instead of APK: {apk_url}")
    len_matches = re.findall(r"^content-length:\s*(\d+)", final_block, re.IGNORECASE | re.MULTILINE)
    if len_matches and expected_bytes > 0 and int(len_matches[-1]) != expected_bytes:
        raise SystemExit(
            f"Release asset Content-Length ({len_matches[-1]}) != expected ({expected_bytes}): {apk_url}"
        )


def resolve_asset_sha256(asset: dict, apk_url: str) -> str:
    digest_raw = (asset.get("digest") or "").strip()
    if digest_raw.startswith("sha256:") and len(digest_raw) == 71:
        return digest_raw.split(":", 1)[1].lower()
    h = hashlib.sha256()
    dl_req = urllib.request.Request(apk_url, headers={"User-Agent": "meta-ota-sync"})
    with urllib.request.urlopen(dl_req, timeout=120) as dl_resp:
        while True:
            chunk = dl_resp.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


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
    celebi_pat_build = re.compile(r"^Meta_([0-9]+\.[0-9]+(?:\.[0-9]+)?)_(\d+)_Celebi\.apk$")
    celebi_pat_stable = re.compile(r"^Meta_([0-9]+\.[0-9]+(?:\.[0-9]+)?)_Celebi\.apk$")
    chosen = None
    chosen_celebi = None
    for asset in release.get("assets", []):
        name = asset.get("name", "")
        if "_debug" in name.lower() or "_pre28" in name.lower():
            continue
        if chosen is None:
            m_build = apk_pat_build.match(name)
            if m_build:
                chosen = (asset, m_build.group(1), int(m_build.group(2)))
                continue
            m_stable = apk_pat_stable.match(name)
            if m_stable:
                chosen = (asset, m_stable.group(1), 0)
                continue
        if chosen_celebi is None:
            mc_build = celebi_pat_build.match(name)
            if mc_build:
                chosen_celebi = (asset, mc_build.group(1), int(mc_build.group(2)))
                continue
            mc_stable = celebi_pat_stable.match(name)
            if mc_stable:
                chosen_celebi = (asset, mc_stable.group(1), 0)
                continue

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

    verify_asset_url(apk_url, size_bytes)
    sha256_hex = resolve_asset_sha256(asset, apk_url)

    celebi_meta = None
    if chosen_celebi is not None:
        c_asset, c_ver, c_build = chosen_celebi
        if c_ver == version_name and c_build == build_number:
            c_url = c_asset["browser_download_url"]
            c_size = int(c_asset["size"])
            verify_asset_url(c_url, c_size)
            c_sha = resolve_asset_sha256(c_asset, c_url)
            celebi_meta = (c_url, c_sha, c_size)

    with open("update.json", "r", encoding="utf-8") as f:
        manifest = json.load(f)

    channel = (
        "beta"
        if (os.environ.get("RELEASE_PRERELEASE", "").lower() == "true" or "beta" in tag.lower())
        else "stable"
    )

    existing_entry = manifest.get(channel) or {}
    existing_vc = int(existing_entry.get("versionCode", 0))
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
        notes = existing_entry.get("changelog") or f"Meta {display_version} ({channel})."

    new_entry = {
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
    if version_code == existing_vc:
        for meta_key in ("commitSha", "commitTitle", "commitTimestamp"):
            if existing_entry.get(meta_key):
                new_entry[meta_key] = existing_entry[meta_key]
    if celebi_meta is not None:
        new_entry["celebiApkUrl"] = celebi_meta[0]
        new_entry["celebiSha256"] = celebi_meta[1]
        new_entry["celebiSizeBytes"] = celebi_meta[2]
        new_entry["celebiMinSdk"] = 34
        manifest["celebiMinSdk"] = max(34, int(manifest.get("celebiMinSdk", 34) or 34))

    manifest[channel] = new_entry

    with open("update.json", "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
        f.write("\n")

    print(
        f"[OK] Synced update.json[{channel}] -> {display_version} "
        f"({apk_url}, sha256={sha256_hex[:12]}..., celebi={celebi_meta is not None})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
