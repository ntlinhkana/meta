#!/usr/bin/env python3
"""Automated repository invariant audit for Meta iOS KMP port.

Enforces:
1. Zero '//' line comments in .kt, .kts, .swift, .pas, .lpr source files.
2. Zero JVM/Android/org.json imports in shared/src/commonMain.
3. Zero Brush.*Gradient calls on interactive UI in shared/src/commonMain.
"""

import os
import re
import sys

CODE_EXTS = (".kt", ".kts", ".swift", ".pas", ".lpr")
FORBIDDEN_COMMON_IMPORT = re.compile(
    r"^\s*import\s+(?:java|javax|android|org\.json|okhttp3|org\.jsoup|com\.airbnb|com\.franmontiel)\."
)
FORBIDDEN_GRADIENT = re.compile(r"\bBrush\.(?:linearGradient|radialGradient|sweepGradient)\b")


def scan_line_comments(filepath):
    hits = []
    with open(filepath, "r", encoding="utf-8", errors="replace") as fh:
        in_triple = False
        for idx, line in enumerate(fh, 1):
            in_str = False
            in_char = False
            esc = False
            i = 0
            n = len(line)
            while i < n:
                if not in_str and not in_char and line[i:i + 3] == '"""':
                    in_triple = not in_triple
                    i += 3
                    continue
                if in_triple:
                    i += 1
                    continue
                c = line[i]
                if in_str:
                    if esc:
                        esc = False
                    elif c == "\\":
                        esc = True
                    elif c == '"':
                        in_str = False
                elif in_char:
                    if esc:
                        esc = False
                    elif c == "\\":
                        esc = True
                    elif c == "'":
                        in_char = False
                else:
                    if c == '"':
                        in_str = True
                    elif c == "'" and filepath.endswith((".kt", ".kts", ".pas", ".lpr")):
                        in_char = True
                    elif c == "/" and i + 1 < n and line[i + 1] == "/":
                        hits.append((idx, line.strip()[:100]))
                        break
                i += 1
    return hits


def collect_files(root, targets):
    out = []
    for rel in targets:
        p = os.path.join(root, rel)
        if os.path.isfile(p):
            out.append(p)
        elif os.path.isdir(p):
            for dp, _, fns in os.walk(p):
                norm = dp.replace("\\", "/")
                if "/build/" in norm or norm.endswith("/build") or "/toolchain/" in norm:
                    continue
                for f in sorted(fns):
                    if f.endswith(CODE_EXTS):
                        out.append(os.path.join(dp, f))
    return out


def main():
    root = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
    targets = [
        "build.gradle.kts",
        "settings.gradle.kts",
        "shared/build.gradle.kts",
        "shared/src",
        "iosApp/Meta",
        "native/pascal",
    ]
    files = collect_files(root, targets)
    comment_hits = []
    import_hits = []
    gradient_hits = []

    for fp in files:
        rel = os.path.relpath(fp, root).replace("\\", "/")
        for line_no, text in scan_line_comments(fp):
            comment_hits.append((rel, line_no, text))

        if rel.startswith("shared/src/commonMain/") and fp.endswith(".kt"):
            with open(fp, "r", encoding="utf-8", errors="replace") as fh:
                for line_no, line in enumerate(fh, 1):
                    if FORBIDDEN_COMMON_IMPORT.match(line):
                        import_hits.append((rel, line_no, line.strip()))
                    if FORBIDDEN_GRADIENT.search(line):
                        gradient_hits.append((rel, line_no, line.strip()))

    print(f"AUDITED_FILES={len(files)}")
    print(f"VERIFY_TOTAL_REMAINING={len(comment_hits)}")
    for rel, ln, txt in comment_hits[:20]:
        print(f"  COMMENT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"COMMON_MAIN_FORBIDDEN_IMPORTS={len(import_hits)}")
    for rel, ln, txt in import_hits[:20]:
        print(f"  IMPORT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"COMMON_MAIN_GRADIENT_HITS={len(gradient_hits)}")
    for rel, ln, txt in gradient_hits[:20]:
        print(f"  GRADIENT_VIOLATION: {rel}:{ln}: {txt}")

    if comment_hits or import_hits or gradient_hits:
        sys.exit(1)


if __name__ == "__main__":
    main()
