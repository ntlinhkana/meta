import datetime
import json
import os
import re
import subprocess
import sys


def main() -> int:
    with open("update.json", "r", encoding="utf-8") as f:
        manifest = json.load(f)

    channel = os.environ.get("INPUT_CHANNEL", "beta").strip() or "beta"
    if channel not in ("beta", "stable", "both"):
        raise SystemExit(f"Unsupported OTA channel: {channel}")

    lookup_channel = "stable" if channel == "both" else channel
    section = manifest.get(lookup_channel) or manifest.get("beta") or {}

    raw_vname = os.environ.get("INPUT_VERSION_NAME", "").strip() or section.get("versionName", "1.0")
    version_name = re.sub(r"[^A-Za-z0-9._-]", "", raw_vname) or "1.0"
    explicit_code = os.environ.get("INPUT_VERSION_CODE", "").strip()

    tags_raw = subprocess.check_output(["git", "tag", "-l"], text=True)
    existing_tags = {line.strip() for line in tags_raw.splitlines() if line.strip()}
    all_tag_builds = []
    pat_dash = re.compile(r"^(?:beta-|v)[^-]+-(\d+)$")
    pat_dotted = re.compile(r"^\d+\.\d+\.(\d+)$")
    for t in existing_tags:
        m = pat_dash.match(t) or pat_dotted.match(t)
        if m:
            all_tag_builds.append(int(m.group(1)))

    version_code_base = 100000

    def to_build(sec, default_build):
        if not sec:
            return default_build
        if "buildNumber" in sec and int(sec["buildNumber"]) > 0:
            return int(sec["buildNumber"])
        vc = int(sec.get("versionCode", default_build))
        return vc - version_code_base if vc >= version_code_base else vc

    def to_vcode(sec, default_build):
        if not sec:
            return version_code_base + default_build
        vc = int(sec.get("versionCode", default_build))
        return vc if vc >= version_code_base else version_code_base + vc

    beta_sec = manifest.get("beta") or {}
    stable_sec = manifest.get("stable") or {}
    current_beta_build = to_build(beta_sec, 13)
    current_stable_build = to_build(stable_sec, 11)
    highest_existing_build = max([current_beta_build, current_stable_build] + all_tag_builds)
    highest_existing_vcode = max(
        to_vcode(beta_sec, 13),
        to_vcode(stable_sec, 11),
        version_code_base + highest_existing_build,
    )

    if explicit_code:
        raw_num = int(explicit_code)
        if raw_num >= version_code_base:
            version_code = raw_num
            build_number = raw_num - version_code_base
        else:
            build_number = raw_num
            version_code = version_code_base + raw_num
    else:
        build_number = highest_existing_build + 1
        version_code = max(version_code_base + build_number, highest_existing_vcode + 1)

    short_sha = subprocess.check_output(["git", "rev-parse", "--short=7", "HEAD"], text=True).strip()
    full_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    commit_title = subprocess.check_output(["git", "log", "-1", "--pretty=%s"], text=True).strip()
    commit_timestamp = subprocess.check_output(["git", "log", "-1", "--pretty=%cI"], text=True).strip()

    display_version = f"{version_name}({build_number})"
    if channel == "beta":
        tag = "beta-latest"
        apk_name = f"Meta_beta_{build_number}_{short_sha}.apk"
    else:
        tag = f"v{version_name}-{build_number}"
        apk_name = f"Meta_{version_name}_{build_number}.apk"

    if any(ch in apk_name for ch in ("(", ")", " ")):
        raise SystemExit(f"Invalid APK filename: {apk_name}")
    apk_url = f"https://github.com/{os.environ['REPO_NAME']}/releases/download/{tag}/{apk_name}"
    published_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    changelog = os.environ.get("INPUT_CHANGELOG", "").strip()
    if not changelog:
        event_name = os.environ.get("EVENT_NAME", "")
        before_sha = os.environ.get("EVENT_BEFORE", "").strip()
        use_range = (
            event_name == "push"
            and before_sha
            and not re.fullmatch(r"0+", before_sha)
            and subprocess.run(["git", "cat-file", "-e", f"{before_sha}^{{commit}}"]).returncode == 0
        )
        if use_range:
            raw_log = subprocess.check_output(
                ["git", "log", f"{before_sha}..HEAD", "--no-merges", "--pretty=format:%h%x1f%B%x1e"],
                text=True,
            )
            entries = []
            for rec in raw_log.split("\x1e"):
                rec = rec.strip()
                if not rec or "\x1f" not in rec:
                    continue
                c_sha, c_msg = rec.split("\x1f", 1)
                c_msg = c_msg.strip()
                if not c_msg or "[skip ci]" in c_msg:
                    continue
                entries.append(f"[{c_sha}] {c_msg}")
            if entries:
                changelog = "\n\n".join(entries)
        if not changelog:
            full_msg = subprocess.check_output(["git", "log", "-1", "--pretty=format:%B"], text=True).strip()
            changelog = f"[{short_sha}] {full_msg}" if full_msg else f"{commit_title} ({short_sha})"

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
        out.write(f"apk_name={apk_name}\n")
        out.write(f"apk_url={apk_url}\n")
        out.write(f"published_at={published_at}\n")
        out.write("changelog<<EOF_META_CHANGELOG\n")
        out.write(f"{changelog}\n")
        out.write("EOF_META_CHANGELOG\n")

    print(f"Resolved OTA build: channel={channel} display={display_version} code={version_code} tag={tag} apk={apk_name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
