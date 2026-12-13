#!/usr/bin/env python3
"""Automated repository invariant audit for Meta iOS KMP port.

Enforces:
1. Zero '//' line comments in .kt, .kts, .swift, .pas, .lpr source files.
2. Zero JVM/Android/org.json imports in shared/src/commonMain.
3. Zero org.junit/java/android imports in shared/src/commonTest.
4. Zero Brush.*Gradient calls on interactive UI in shared/src/commonMain.
5. Zero TODO() or NotImplementedError stubs in commonMain and iosMain.
6. 100% .registerFocusedTextFieldBounds() coverage on OutlinedTextField calls in commonMain.
"""

import os
import re
import sys

CODE_EXTS = (".kt", ".kts", ".swift", ".pas", ".lpr", ".h")
FORBIDDEN_COMMON_IMPORT = re.compile(
    r"^\s*import\s+(?:java|javax|android|org\.json|okhttp3|org\.jsoup|com\.airbnb|com\.franmontiel)\."
)
FORBIDDEN_COMMON_TEST_IMPORT = re.compile(
    r"^\s*import\s+(?:org\.junit|java|javax|android)\."
)
FORBIDDEN_GRADIENT = re.compile(r"\bBrush\.(?:linearGradient|radialGradient|sweepGradient)\b")
FORBIDDEN_STUB = re.compile(r"\b(?:TODO\s*\(|NotImplementedError\b)")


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


def audit_outlined_text_fields(filepath, text):
    missing = []
    total = 0
    for match in re.finditer(r"\bOutlinedTextField\s*\(", text):
        total += 1
        start = match.end() - 1
        depth = 0
        end = start
        n = len(text)
        while end < n:
            ch = text[end]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    break
            end += 1
        call_block = text[start:end + 1]
        if "registerFocusedTextFieldBounds()" not in call_block:
            line_no = text.count("\n", 0, match.start()) + 1
            missing.append(line_no)
    return total, missing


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
    test_import_hits = []
    gradient_hits = []
    stub_hits = []
    text_field_total = 0
    text_field_missing = []

    for fp in files:
        rel = os.path.relpath(fp, root).replace("\\", "/")
        for line_no, text in scan_line_comments(fp):
            comment_hits.append((rel, line_no, text))

        if rel.startswith("shared/src/commonMain/") and fp.endswith(".kt"):
            with open(fp, "r", encoding="utf-8", errors="replace") as fh:
                content = fh.read()
            for line_no, line in enumerate(content.splitlines(), 1):
                if FORBIDDEN_COMMON_IMPORT.match(line):
                    import_hits.append((rel, line_no, line.strip()))
                if FORBIDDEN_GRADIENT.search(line):
                    gradient_hits.append((rel, line_no, line.strip()))
                if FORBIDDEN_STUB.search(line):
                    stub_hits.append((rel, line_no, line.strip()))
            tf_count, tf_missing = audit_outlined_text_fields(fp, content)
            text_field_total += tf_count
            for ln in tf_missing:
                text_field_missing.append((rel, ln))

        elif rel.startswith("shared/src/iosMain/") and fp.endswith(".kt"):
            with open(fp, "r", encoding="utf-8", errors="replace") as fh:
                for line_no, line in enumerate(fh, 1):
                    if FORBIDDEN_STUB.search(line):
                        stub_hits.append((rel, line_no, line.strip()))

        elif rel.startswith("shared/src/commonTest/") and fp.endswith(".kt"):
            with open(fp, "r", encoding="utf-8", errors="replace") as fh:
                for line_no, line in enumerate(fh, 1):
                    if FORBIDDEN_COMMON_TEST_IMPORT.match(line):
                        test_import_hits.append((rel, line_no, line.strip()))

    print(f"AUDITED_FILES={len(files)}")
    print(f"VERIFY_TOTAL_REMAINING={len(comment_hits)}")
    for rel, ln, txt in comment_hits[:20]:
        print(f"  COMMENT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"COMMON_MAIN_FORBIDDEN_IMPORTS={len(import_hits)}")
    for rel, ln, txt in import_hits[:20]:
        print(f"  IMPORT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"COMMON_TEST_FORBIDDEN_IMPORTS={len(test_import_hits)}")
    for rel, ln, txt in test_import_hits[:20]:
        print(f"  TEST_IMPORT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"COMMON_MAIN_GRADIENT_HITS={len(gradient_hits)}")
    for rel, ln, txt in gradient_hits[:20]:
        print(f"  GRADIENT_VIOLATION: {rel}:{ln}: {txt}")

    print(f"UNIMPLEMENTED_STUBS={len(stub_hits)}")
    for rel, ln, txt in stub_hits[:20]:
        print(f"  STUB_VIOLATION: {rel}:{ln}: {txt}")

    print(f"OUTLINED_TEXT_FIELDS_AUDITED={text_field_total}")
    print(f"OUTLINED_TEXT_FIELDS_MISSING_IME_BOUNDS={len(text_field_missing)}")
    for rel, ln in text_field_missing[:20]:
        print(f"  IME_BOUNDS_VIOLATION: {rel}:{ln}")

    if comment_hits or import_hits or test_import_hits or gradient_hits or stub_hits or text_field_missing:
        sys.exit(1)


if __name__ == "__main__":
    main()
