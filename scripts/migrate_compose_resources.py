import pathlib
import re
import shutil
import xml.etree.ElementTree as ET


ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC_RES = ROOT / "app" / "src" / "main" / "res"
DST_RES = ROOT / "shared" / "src" / "commonMain" / "composeResources"

LOCALE_DIRS = [
    "values",
    "values-ar-rSA",
    "values-de-rDE",
    "values-es-rES",
    "values-fr-rFR",
    "values-it-rIT",
    "values-ja-rJP",
    "values-pt-rBR",
    "values-ru-rRU",
    "values-tr-rTR",
    "values-uk-rUA",
    "values-zh-rCN",
    "values-zh-rTW",
]

STRING_FILES = [
    "strings.xml",
    "favorite_sync.xml",
    "favorites_toolbar.xml",
    "meta_ui.xml",
]


def clean_vector_xml(content: str) -> str:
    content = content.replace("@android:color/black", "#FF000000")
    content = content.replace("@android:color/white", "#FFFFFFFF")
    content = content.replace("@android:color/transparent", "#00000000")
    content = re.sub(r'\s+android:tint="\?attr/colorControlNormal"', "", content)
    content = content.replace("?attr/colorControlNormal", "#FFFFFFFF")
    return content


def migrate_drawables() -> int:
    dst_drawable = DST_RES / "drawable"
    dst_drawable.mkdir(parents=True, exist_ok=True)
    copied = {}
    for sub in ("drawable", "drawable-anydpi"):
        src_dir = SRC_RES / sub
        if not src_dir.is_dir():
            continue
        for f in sorted(src_dir.glob("*.xml")):
            raw = f.read_text(encoding="utf-8")
            if "<vector" not in raw:
                continue
            cleaned = clean_vector_xml(raw)
            (dst_drawable / f.name).write_text(cleaned, encoding="utf-8", newline="\n")
            copied[f.name] = sub
    return len(copied)


def migrate_raw_lottie() -> int:
    dst_files = DST_RES / "files"
    dst_files.mkdir(parents=True, exist_ok=True)
    count = 0
    raw_dir = SRC_RES / "raw"
    if raw_dir.is_dir():
        for f in sorted(raw_dir.glob("*.json")):
            shutil.copy2(f, dst_files / f.name)
            count += 1
    return count


def xml_escape(text: str) -> str:
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    )


def load_locale_entries(src_dir: pathlib.Path):
    strings = {}
    arrays = {}
    for fname in STRING_FILES:
        fpath = src_dir / fname
        if not fpath.is_file():
            continue
        tree = ET.parse(fpath)
        root = tree.getroot()
        for child in root:
            name = child.attrib.get("name")
            if not name:
                continue
            if child.tag == "string":
                if child.attrib.get("translatable") == "false" and src_dir.name != "values":
                    continue
                val = "".join(child.itertext())
                strings[name] = val
            elif child.tag == "string-array":
                items = ["".join(item.itertext()).strip() for item in child if item.tag == "item"]
                arrays[name] = items
    return strings, arrays


def resolve_ref(val: str, local_strings: dict, base_strings: dict) -> str:
    m = re.fullmatch(r"@string/([A-Za-z0-9_]+)", val.strip())
    if m:
        key = m.group(1)
        return local_strings.get(key, base_strings.get(key, val))
    return val


def migrate_strings() -> dict:
    base_strings, base_arrays = load_locale_entries(SRC_RES / "values")
    base_strings.setdefault("app_name", "Meta")
    base_strings.setdefault("meta_ios_boot_subtitle", "Kotlin Multiplatform Core Ready")

    summary = {}
    for loc in LOCALE_DIRS:
        src_dir = SRC_RES / loc
        if not src_dir.is_dir():
            continue
        if loc == "values":
            strings, arrays = dict(base_strings), dict(base_arrays)
        else:
            strings, arrays = load_locale_entries(src_dir)
            strings = {k: v for k, v in strings.items() if k in base_strings}
            arrays = {k: v for k, v in arrays.items() if k in base_arrays}

        lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
        for key in sorted(strings.keys()):
            val = resolve_ref(strings[key], strings, base_strings)
            lines.append(f'    <string name="{key}">{xml_escape(val)}</string>')
        for key in sorted(arrays.keys()):
            lines.append(f'    <string-array name="{key}">')
            for item in arrays[key]:
                resolved = resolve_ref(item, strings, base_strings)
                lines.append(f"        <item>{xml_escape(resolved)}</item>")
            lines.append("    </string-array>")
        lines.append("</resources>")
        lines.append("")

        dst_dir = DST_RES / loc
        dst_dir.mkdir(parents=True, exist_ok=True)
        (dst_dir / "strings.xml").write_text("\n".join(lines), encoding="utf-8", newline="\n")
        summary[loc] = (len(strings), len(arrays))
    return summary


def main() -> None:
    d_count = migrate_drawables()
    l_count = migrate_raw_lottie()
    s_summary = migrate_strings()
    print(f"MIGRATED_DRAWABLES={d_count}")
    print(f"MIGRATED_LOTTIE={l_count}")
    for loc, (sc, ac) in s_summary.items():
        print(f"LOCALE {loc}: strings={sc}, arrays={ac}")


if __name__ == "__main__":
    main()
