import datetime
import json
import os
import re
import subprocess
import sys

from ota_changelog_sanitizer import build_concise_manifest_bullets

IOS_SEMVER_TAG_RE = re.compile(r"^ios-v([0-9]+\.[0-9]+(?:\.[0-9]+)?)$")
SEMVER_BASE_RE = re.compile(r"^(\d+)\.(\d+)")
DEFAULT_BASE_VERSION = "1.3"


def base_code_for_version(version_name: str) -> int:
    clean = version_name.split("(", 1)[0].split("-", 1)[0].strip()
    m = SEMVER_BASE_RE.match(clean)
    if not m:
        return 130000
    major = int(m.group(1))
    minor = int(m.group(2))
    return (major * 100000) + (minor * 10000)


def load_latest_manifest() -> dict:
    try:
        raw = subprocess.check_output(
            ["git", "show", "origin/ios:update-ios.json"],
            text=True,
            stderr=subprocess.DEVNULL,
        )
        return json.loads(raw)
    except Exception:
        with open("update-ios.json", "r", encoding="utf-8") as f:
            return json.load(f)


def write_output(fh, key: str, value: str) -> None:
    if "\n" in value:
        delimiter = f"__META_EOF_{key}__"
        fh.write(f"{key}<<{delimiter}\n{value}\n{delimiter}\n")
    else:
        fh.write(f"{key}={value}\n")


def main() -> int:
    manifest = load_latest_manifest()
    event_name = os.environ.get("EVENT_NAME", "").strip()
    ref_type = os.environ.get("GITHUB_REF_TYPE", "").strip()
    ref_name = os.environ.get("GITHUB_REF_NAME", "").strip()

    tag_match = IOS_SEMVER_TAG_RE.fullmatch(ref_name) if (event_name == "push" and ref_type == "tag") else None
    is_tag_push = tag_match is not None

    if is_tag_push:
        channel = "stable"
    else:
        channel = (os.environ.get("INPUT_CHANNEL", "beta").strip() or "beta").lower()
        if channel not in ("beta", "stable", "both"):
            raise SystemExit(f"Unsupported iOS OTA channel: {channel}")

    build_config = (os.environ.get("INPUT_CONFIG", "Release").strip() or "Release")

    beta_sec = manifest.get("beta") or {}
    stable_sec = manifest.get("stable") or {}

    def section_vcode(sec: dict) -> int:
        if not sec:
            return 0
        vc = int(sec.get("versionCode", 0))
        if vc >= 100000:
            return vc
        bn = int(sec.get("buildNumber", 0))
        vname = str(sec.get("versionName", DEFAULT_BASE_VERSION))
        return base_code_for_version(vname) + bn

    beta_vcode = section_vcode(beta_sec)
    stable_vcode = section_vcode(stable_sec)
    highest_manifest_vcode = max(beta_vcode, stable_vcode, 100012)

    explicit_vname = os.environ.get("INPUT_VERSION_NAME", "").strip()
    if is_tag_push:
        version_name = tag_match.group(1)
    else:
        raw_vname = explicit_vname or DEFAULT_BASE_VERSION
        version_name = re.sub(r"[^A-Za-z0-9._-]", "", raw_vname) or DEFAULT_BASE_VERSION

    base_code = base_code_for_version(version_name)
    explicit_code = os.environ.get("INPUT_BUILD_NUMBER", "").strip()

    tags_raw = subprocess.check_output(["git", "tag", "-l", "ios-*"], text=True)
    existing_tags = {line.strip() for line in tags_raw.splitlines() if line.strip()}
    tag_vcodes = [highest_manifest_vcode]
    pat_dash = re.compile(r"^ios-(?:beta-|v)(\d+\.\d+)-(\d+)$")
    pat_semver_base = re.compile(r"^ios-v(\d+\.\d+)$")
    for t in existing_tags:
        m = pat_dash.match(t)
        if m:
            tag_vcodes.append(base_code_for_version(m.group(1)) + int(m.group(2)))
        else:
            m2 = pat_semver_base.match(t)
            if m2:
                tag_vcodes.append(base_code_for_version(m2.group(1)))

    highest_existing_vcode = max(tag_vcodes)

    if is_tag_push:
        version_code = base_code
        build_number = 0
    elif explicit_code:
        raw_num = int(explicit_code)
        if raw_num >= 100000:
            version_code = raw_num
            build_number = raw_num % 10000
        else:
            build_number = raw_num
            version_code = base_code + raw_num
    elif channel in ("stable", "both") and base_code > highest_manifest_vcode:
        version_code = base_code
        build_number = 0
    else:
        next_vcode = max(base_code + 1, highest_existing_vcode + 1)
        version_code = next_vcode
        if not explicit_vname and next_vcode >= 100000:
            v_major = next_vcode // 100000
            v_minor = (next_vcode % 100000) // 10000
            version_name = f"{v_major}.{v_minor}"
            base_code = base_code_for_version(version_name)
        build_number = version_code - base_code

    short_sha = subprocess.check_output(["git", "rev-parse", "--short=7", "HEAD"], text=True).strip()
    full_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    commit_title = subprocess.check_output(["git", "log", "-1", "--pretty=%s"], text=True).strip()
    commit_timestamp = subprocess.check_output(["git", "log", "-1", "--pretty=%cI"], text=True).strip()

    display_version = version_name if build_number == 0 else f"{version_name}({build_number})"
    built_ipa_name = f"Meta_iOS_{version_name}.ipa" if build_number == 0 else f"Meta_iOS_{version_name}_{build_number}.ipa"

    if channel == "beta":
        tag = "ios-beta-latest"
        ipa_name = f"Meta_iOS_beta_{version_name}_{build_number}_{short_sha}.ipa"
    elif is_tag_push:
        tag = ref_name
        ipa_name = built_ipa_name
    else:
        tag = f"ios-v{version_name}" if build_number == 0 else f"ios-v{version_name}-{build_number}"
        ipa_name = built_ipa_name

    if any(ch in ipa_name for ch in ("(", ")", " ")):
        raise SystemExit(f"Invalid IPA filename: {ipa_name}")

    repo_name = os.environ["REPO_NAME"].strip()
    ipa_url = f"https://github.com/{repo_name}/releases/download/{tag}/{ipa_name}"
    published_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    explicit_changelog = os.environ.get("INPUT_CHANGELOG", "").strip()
    release_notes = explicit_changelog
    manifest_changelog = ""

    if is_tag_push and not explicit_changelog:
        tag_notes = subprocess.check_output(["git", "tag", "-l", "--format=%(contents)", ref_name], text=True).strip()
        if tag_notes:
            release_notes = tag_notes
            raw_lines = [ln.strip() for ln in tag_notes.splitlines() if ln.strip() and not ln.strip().startswith("#")]
            manifest_changelog = build_concise_manifest_bullets(
                raw_lines,
                f"Meta iOS {display_version}",
                max_bullets=8,
                filter_maintenance=False,
            )

    if explicit_changelog:
        raw_lines = [ln.strip() for ln in explicit_changelog.splitlines() if ln.strip()]
        manifest_changelog = build_concise_manifest_bullets(
            raw_lines,
            commit_title,
            max_bullets=8,
            filter_maintenance=False,
        )
    elif not release_notes:
        before_sha = os.environ.get("EVENT_BEFORE", "").strip()
        use_range = (
            event_name == "push"
            and not is_tag_push
            and before_sha
            and not re.fullmatch(r"0+", before_sha)
            and subprocess.run(["git", "cat-file", "-e", f"{before_sha}^{{commit}}"]).returncode == 0
        )
        subjects = []
        if use_range:
            raw_log = subprocess.check_output(
                ["git", "log", f"{before_sha}..HEAD", "--no-merges", "--pretty=format:%h%x1f%s%x1f%B%x1e"],
                text=True,
            )
            entries = []
            for rec in raw_log.split("\x1e"):
                rec = rec.strip()
                if not rec or "\x1f" not in rec:
                    continue
                parts = rec.split("\x1f", 2)
                if len(parts) != 3:
                    continue
                c_sha, c_subj, c_msg = parts[0].strip(), parts[1].strip(), parts[2].strip()
                if not c_msg or "[skip ci]" in c_msg:
                    continue
                if c_subj:
                    subjects.append(c_subj)
                entries.append(f"[{c_sha}] {c_msg}")
            if entries:
                release_notes = "\n\n".join(entries)
        if not release_notes:
            full_msg = subprocess.check_output(["git", "log", "-1", "--pretty=format:%B"], text=True).strip()
            release_notes = f"[{short_sha}] {full_msg}" if full_msg else f"{commit_title} ({short_sha})"
        if not subjects:
            subjects = [commit_title]
        manifest_changelog = build_concise_manifest_bullets(subjects, commit_title, max_bullets=6, filter_maintenance=True)

    if not manifest_changelog:
        manifest_changelog = f"• Meta for iOS {display_version}"

    outputs = {
        "config": build_config,
        "channel": channel,
        "version_name": version_name,
        "build_number": str(build_number),
        "version_code": str(version_code),
        "display_version": display_version,
        "short_sha": short_sha,
        "full_sha": full_sha,
        "commit_title": commit_title,
        "commit_timestamp": commit_timestamp,
        "tag": tag,
        "built_ipa_name": built_ipa_name,
        "ipa_name": ipa_name,
        "ipa_url": ipa_url,
        "published_at": published_at,
        "changelog": manifest_changelog,
        "release_notes": release_notes,
    }

    gh_out = os.environ.get("GITHUB_OUTPUT", "").strip()
    if gh_out:
        with open(gh_out, "a", encoding="utf-8", newline="\n") as fh:
            for k, v in outputs.items():
                write_output(fh, k, v)
    else:
        for k, v in outputs.items():
            print(f"{k}={v}")

    print(f"Resolved iOS OTA build: {display_version} (versionCode={version_code}, channel={channel}, tag={tag}, sha={short_sha})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
