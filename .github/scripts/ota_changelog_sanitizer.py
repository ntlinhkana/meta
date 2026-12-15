import re

COMMIT_SHA_PREFIX_RE = re.compile(r"^\[[0-9a-fA-F]{6,12}\]\s*")
HEADING_PREFIX_RE = re.compile(r"^#{1,6}\s*")
BULLET_PREFIX_RE = re.compile(r"^(?:[•\-*+]\s+)+")
CONVENTIONAL_PREFIX_RE = re.compile(
    r"^(feat|fix|perf|refactor|docs|chore|ci|build|style|test)(?:\([^)]*\))?!?:\s*",
    re.IGNORECASE,
)
SKIP_CI_RE = re.compile(r"\s*\[skip ci\]\s*", re.IGNORECASE)
MARKDOWN_LINK_RE = re.compile(r"\[([^\]]+)\]\((?:https?://[^)]+)\)")
CODE_PATH_PAREN_RE = re.compile(
    r"\s*\((?:[^()]*?(?:app/src/|shared/src/|iosApp/|\.github/|native/pascal/|src/(?:main|commonMain|iosMain)/|[A-Za-z0-9_-]+\.(?:kt|kts|swift|pas|lpr|h|py|yml|yaml|xml|md|json))[^()]*)\)",
    re.IGNORECASE,
)
BARE_REPO_PATH_RE = re.compile(
    r"(?:app/src/main/(?:kotlin|java|res)/|shared/src/(?:commonMain|iosMain|jvmMain)/|iosApp/(?:Meta|scripts)/|\.?github/(?:workflows|scripts)/|native/pascal/(?:src|include|tools)/)[^\s,);]+",
    re.IGNORECASE,
)
INTERNAL_PHRASE_RE = re.compile(
    r"\b(?:publication-grade|zero-emoji|anti-ai-slop|atomic commits?|root-cause|"
    r"VERIFY_TOTAL_REMAINING|jvmTest|iosSimulatorArm64Test)\b",
    re.IGNORECASE,
)
MAINTENANCE_TYPE_SET = {"docs", "chore", "ci", "refactor", "style", "test", "build"}
MAINTENANCE_SIGNAL_RE = re.compile(
    r"(?:\breadme(?:\.md)?\b|\bchangelog(?:\.md)?\b|\bworkflow\b|\bgithub actions\b|"
    r"\bota-release\.yml\b|\bandroid\.yml\b|\bios-ipa\.yml\b|\bios_compute_version\b|\bios_verify_ipa\b|\bios_update_manifest\b|"
    r"\bupdate-ios\.json\b|\bupdate\.json\b|\bversionName\b|\bversionCode\b|\btag-derived\b|"
    r"\bsrc/(?:main|commonMain)/kotlin\b|\bproject restructuring\b|\btracked test\b|\bscratch\b|\bchore\((?:ota|ios-ota)\))",
    re.IGNORECASE,
)
MULTI_SPACE_RE = re.compile(r"\s+")
TRAILING_PUNCT_SPACE_RE = re.compile(r"\s+([,.;:])")


def is_internal_or_maintenance_subject(raw: str) -> bool:
    text = raw.strip()
    if not text:
        return True
    low = text.lower()
    if "[skip ci]" in low or low.startswith("chore(ota):") or low.startswith("chore(ios-ota):"):
        return True
    m = CONVENTIONAL_PREFIX_RE.match(text)
    if m and m.group(1).lower() in MAINTENANCE_TYPE_SET:
        return True
    if MAINTENANCE_SIGNAL_RE.search(text):
        return True
    return False


def clean_user_facing_line(raw: str) -> str:
    text = raw.strip()
    if not text or text == "---":
        return ""
    text = SKIP_CI_RE.sub(" ", text)
    text = COMMIT_SHA_PREFIX_RE.sub("", text)
    text = HEADING_PREFIX_RE.sub("", text)
    text = BULLET_PREFIX_RE.sub("", text)
    text = CONVENTIONAL_PREFIX_RE.sub("", text)
    text = MARKDOWN_LINK_RE.sub(r"\1", text)
    text = text.replace("`", "").replace("**", "").replace("__", "")
    text = re.sub(r"(?<!\w)\*|\*(?!\w)", "", text)
    text = CODE_PATH_PAREN_RE.sub("", text)
    text = BARE_REPO_PATH_RE.sub("", text)
    text = INTERNAL_PHRASE_RE.sub("", text)
    text = TRAILING_PUNCT_SPACE_RE.sub(r"\1", text)
    text = MULTI_SPACE_RE.sub(" ", text).strip(" -;,")
    if text and text[0].islower():
        text = text[0].upper() + text[1:]
    return text


def build_concise_manifest_bullets(
    lines: list[str],
    fallback: str,
    max_bullets: int = 6,
    filter_maintenance: bool = True,
) -> str:
    primary: list[str] = []
    secondary: list[str] = []
    seen: set[str] = set()

    for raw_line in lines:
        stripped = raw_line.strip()
        if not stripped or stripped == "---":
            continue
        low_raw = stripped.lower()
        if low_raw.startswith("chore(ota):") or low_raw.startswith("chore(ios-ota):") or "[skip ci]" in low_raw:
            continue
        is_maint = filter_maintenance and is_internal_or_maintenance_subject(stripped)
        cleaned = clean_user_facing_line(stripped)
        if not cleaned:
            continue
        low_clean = cleaned.lower()
        if low_clean in seen:
            continue
        seen.add(low_clean)
        if is_maint:
            secondary.append(f"• {cleaned}")
        else:
            primary.append(f"• {cleaned}")

    chosen = primary[:max_bullets]
    if not chosen:
        if filter_maintenance and secondary:
            chosen = ["• Maintenance, stability, and documentation improvements"]
        else:
            cleaned_fb = clean_user_facing_line(fallback)
            if cleaned_fb:
                chosen = [f"• {cleaned_fb}"]
    return "\n".join(chosen)
