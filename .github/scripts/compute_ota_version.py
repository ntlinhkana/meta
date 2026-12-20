import datetime
import json
import os
import re
import subprocess
import sys

from ota_changelog_sanitizer import SKIP_CI_RE, build_concise_manifest_bullets

SEMVER_TAG_RE = re.compile(r"^[0-9]+\.[0-9]+(?:\.[0-9]+)?$")
SEMVER_BASE_RE = re.compile(r"^(\d+)\.(\d+)")


def base_code_for_version(version_name: str) -> int:
    clean = version_name.split("(", 1)[0].split("-", 1)[0].strip()
    m = SEMVER_BASE_RE.match(clean)
    if not m:
        return 100000
    major = int(m.group(1))
    minor = int(m.group(2))
    return (major * 100000) + (minor * 10000)


def load_latest_manifest() -> dict:
    try:
        raw = subprocess.check_output(["git", "show", "origin/main:update.json"], text=True, stderr=subprocess.DEVNULL)
        return json.loads(raw)
    except Exception:
        with open("update.json", "r", encoding="utf-8") as f:
            return json.load(f)


def main() -> int:
    manifest = load_latest_manifest()
    event_name = os.environ.get("EVENT_NAME", "").strip()
    ref_type = os.environ.get("GITHUB_REF_TYPE", "").strip()
    ref_name = os.environ.get("GITHUB_REF_NAME", "").strip()

    is_tag_push = event_name == "push" and ref_type == "tag"
    if is_tag_push:
        if not SEMVER_TAG_RE.fullmatch(ref_name):
            raise SystemExit(f"Tag '{ref_name}' does not match strict semver regex ^[0-9]+\\.[0-9]+(\\.[0-9]+)?$")
        channel = "stable"
    else:
        channel = os.environ.get("INPUT_CHANNEL", "beta").strip() or "beta"
        if channel not in ("beta", "stable", "both"):
            raise SystemExit(f"Unsupported OTA channel: {channel}")

    beta_sec = manifest.get("beta") or {}
    stable_sec = manifest.get("stable") or {}

    def section_vcode(sec: dict) -> int:
        if not sec:
            return 0
        vc = int(sec.get("versionCode", 0))
        if vc >= 100000:
            return vc
        bn = int(sec.get("buildNumber", 0))
        vname = str(sec.get("versionName", "1.0"))
        return base_code_for_version(vname) + bn

    beta_vcode = section_vcode(beta_sec)
    stable_vcode = section_vcode(stable_sec)
    highest_sec = stable_sec if stable_vcode >= beta_vcode else beta_sec
    highest_manifest_vcode = max(beta_vcode, stable_vcode, 100011)

    explicit_vname = os.environ.get("INPUT_VERSION_NAME", "").strip()
    if is_tag_push:
        version_name = ref_name
    else:
        raw_vname = explicit_vname or str(highest_sec.get("versionName", "1.0"))
        version_name = re.sub(r"[^A-Za-z0-9._-]", "", raw_vname) or "1.0"

    base_code = base_code_for_version(version_name)
    explicit_code = os.environ.get("INPUT_VERSION_CODE", "").strip()

    tags_raw = subprocess.check_output(["git", "tag", "-l"], text=True)
    existing_tags = {line.strip() for line in tags_raw.splitlines() if line.strip()}
    tag_vcodes = [highest_manifest_vcode]
    pat_dash = re.compile(r"^(?:beta-|v)(\d+\.\d+)-(\d+)$")
    pat_dotted_build = re.compile(r"^(\d+\.\d+)\.(\d+)$")
    pat_semver_base = re.compile(r"^(\d+\.\d+)$")
    for t in existing_tags:
        m = pat_dash.match(t) or pat_dotted_build.match(t)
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
    raw_commit_title = subprocess.check_output(["git", "log", "-1", "--pretty=%s"], text=True).strip()
    commit_title = re.sub(r"\s+", " ", SKIP_CI_RE.sub(" ", raw_commit_title)).strip()
    commit_timestamp = subprocess.check_output(["git", "log", "-1", "--pretty=%cI"], text=True).strip()

    display_version = version_name if build_number == 0 else f"{version_name}({build_number})"
    built_apk_name = f"Meta_{version_name}.apk" if build_number == 0 else f"Meta_{version_name}_{build_number}.apk"
    built_celebi_apk_name = (
        f"Meta_{version_name}_Celebi.apk" if build_number == 0 else f"Meta_{version_name}_{build_number}_Celebi.apk"
    )

    if channel == "beta":
        tag = "beta-latest"
        apk_name = f"Meta_beta_{version_name}_{build_number}_{short_sha}.apk"
        celebi_apk_name = f"Meta_beta_{version_name}_{build_number}_{short_sha}_Celebi.apk"
    elif is_tag_push:
        tag = ref_name
        apk_name = built_apk_name
        celebi_apk_name = built_celebi_apk_name
    else:
        tag = version_name if build_number == 0 else f"v{version_name}-{build_number}"
        apk_name = built_apk_name
        celebi_apk_name = built_celebi_apk_name

    if any(ch in apk_name for ch in ("(", ")", " ")) or any(ch in celebi_apk_name for ch in ("(", ")", " ")):
        raise SystemExit(f"Invalid APK filename: {apk_name} / {celebi_apk_name}")
    apk_url = f"https://github.com/{os.environ['REPO_NAME']}/releases/download/{tag}/{apk_name}"
    celebi_apk_url = f"https://github.com/{os.environ['REPO_NAME']}/releases/download/{tag}/{celebi_apk_name}"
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
                f"Meta {display_version}",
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
                low_msg = c_msg.lower()
                if not c_msg or "[skip ci]" in low_msg or "[skip-beta]" in low_msg:
                    continue
                if c_subj:
                    subjects.append(c_subj)
                entries.append(f"[{c_sha}] {c_msg}")
            if entries:
                release_notes = "\n\n".join(entries)
        if not release_notes:
            raw_full_msg = subprocess.check_output(["git", "log", "-1", "--pretty=format:%B"], text=True).strip()
            cleaned_full_msg = "\n".join(
                re.sub(r"[ \t]+", " ", SKIP_CI_RE.sub(" ", ln)).strip()
                for ln in raw_full_msg.splitlines()
            ).strip()
            release_notes = f"[{short_sha}] {cleaned_full_msg}" if cleaned_full_msg else f"{commit_title} ({short_sha})"
        if not subjects:
            subjects = [commit_title]
        manifest_changelog = build_concise_manifest_bullets(subjects, f"{commit_title} ({short_sha})")

    out_path = os.environ["GITHUB_OUTPUT"]
    with open(out_path, "a", encoding="utf-8") as out:
        out.write(f"channel={channel}\n")
        out.write(f"version_name={version_name}\n")
        out.write(f"build_number={build_number}\n")
        out.write(f"version_code={version_code}\n")
        out.write(f"display_version={display_version}\n")
        out.write(f"short_sha={short_sha}\n")
        out.write(f"full_sha={full_sha}\n")
        out.write(f"commit_timestamp={commit_timestamp}\n")
        out.write("commit_title<<EOF_META_COMMIT_TITLE\n")
        out.write(f"{commit_title}\n")
        out.write("EOF_META_COMMIT_TITLE\n")
        out.write(f"tag={tag}\n")
        out.write(f"built_apk_name={built_apk_name}\n")
        out.write(f"apk_name={apk_name}\n")
        out.write(f"apk_url={apk_url}\n")
        out.write(f"built_celebi_apk_name={built_celebi_apk_name}\n")
        out.write(f"celebi_apk_name={celebi_apk_name}\n")
        out.write(f"celebi_apk_url={celebi_apk_url}\n")
        out.write(f"published_at={published_at}\n")
        out.write("changelog<<EOF_META_CHANGELOG\n")
        out.write(f"{manifest_changelog}\n")
        out.write("EOF_META_CHANGELOG\n")
        out.write("release_notes<<EOF_META_RELEASE_NOTES\n")
        out.write(f"{release_notes}\n")
        out.write("EOF_META_RELEASE_NOTES\n")

    print(
        f"Resolved OTA build: channel={channel} display={display_version} code={version_code} "
        f"tag={tag} built={built_apk_name} apk={apk_name}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
