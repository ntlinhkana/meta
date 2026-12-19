#!/usr/bin/env python3
"""Deterministic renderer for Meta iOS AppIcon and CalculatorIcon assets.

Parses Android VectorDrawable XML paths directly and renders crisp, opaque RGB
PNGs using pure Python stdlib (no third-party imaging packages required).
"""

import json
import math
import os
import re
import struct
import xml.etree.ElementTree as ET
import zlib

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOKEN_RE = re.compile(r"[MmLlHhVvCcZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")


def parse_hex_color(value, default=(255, 255, 255)):
    if not value:
        return default
    v = value.strip()
    if v == "@android:color/white":
        return (255, 255, 255)
    if v == "@android:color/black":
        return (0, 0, 0)
    if v.startswith("#"):
        h = v[1:]
        if len(h) == 8:
            h = h[2:]
        if len(h) == 6:
            return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))
    return default


def flatten_cubic(p0, p1, p2, p3, steps=24):
    pts = []
    for i in range(1, steps + 1):
        t = i / steps
        mt = 1.0 - t
        x = (mt**3) * p0[0] + 3 * (mt**2) * t * p1[0] + 3 * mt * (t**2) * p2[0] + (t**3) * p3[0]
        y = (mt**3) * p0[1] + 3 * (mt**2) * t * p1[1] + 3 * mt * (t**2) * p2[1] + (t**3) * p3[1]
        pts.append((x, y))
    return pts


def parse_svg_path_to_polygons(d_str):
    tokens = TOKEN_RE.findall(d_str)
    i = 0
    cmd = None
    cx, cy = 0.0, 0.0
    sx, sy = 0.0, 0.0
    polys = []
    cur = []

    def next_f():
        nonlocal i
        val = float(tokens[i])
        i += 1
        return val

    while i < len(tokens):
        tok = tokens[i]
        if tok.isalpha():
            cmd = tok
            i += 1
            if cmd in ("Z", "z"):
                if cur:
                    cur.append((sx, sy))
                    polys.append(cur)
                    cur = []
                cx, cy = sx, sy
                continue
        if cmd in ("M", "m"):
            x = next_f()
            y = next_f()
            if cmd == "m":
                x += cx
                y += cy
            if cur:
                polys.append(cur)
            cur = [(x, y)]
            cx, cy = x, y
            sx, sy = x, y
            cmd = "L" if cmd == "M" else "l"
        elif cmd in ("L", "l"):
            x = next_f()
            y = next_f()
            if cmd == "l":
                x += cx
                y += cy
            cur.append((x, y))
            cx, cy = x, y
        elif cmd in ("H", "h"):
            x = next_f()
            if cmd == "h":
                x += cx
            cur.append((x, cy))
            cx = x
        elif cmd in ("V", "v"):
            y = next_f()
            if cmd == "v":
                y += cy
            cur.append((cx, y))
            cy = y
        elif cmd in ("C", "c"):
            x1, y1 = next_f(), next_f()
            x2, y2 = next_f(), next_f()
            x3, y3 = next_f(), next_f()
            if cmd == "c":
                x1 += cx
                y1 += cy
                x2 += cx
                y2 += cy
                x3 += cx
                y3 += cy
            cur.extend(flatten_cubic((cx, cy), (x1, y1), (x2, y2), (x3, y3)))
            cx, cy = x3, y3
        else:
            break
    if cur:
        polys.append(cur)
    return polys


def extract_vector_shapes(xml_path, override_color=None):
    tree = ET.parse(xml_path)
    root = tree.getroot()
    vw = float(root.attrib.get(f"{ANDROID_NS}viewportWidth", "108"))
    vh = float(root.attrib.get(f"{ANDROID_NS}viewportHeight", "108"))
    root_tint = root.attrib.get(f"{ANDROID_NS}tint")
    shapes = []

    def walk(node, tx, ty, sx, sy):
        ntx = float(node.attrib.get(f"{ANDROID_NS}translateX", "0"))
        nty = float(node.attrib.get(f"{ANDROID_NS}translateY", "0"))
        nsx = float(node.attrib.get(f"{ANDROID_NS}scaleX", "1"))
        nsy = float(node.attrib.get(f"{ANDROID_NS}scaleY", "1"))
        ctx = tx + ntx * sx
        cty = ty + nty * sy
        csx = sx * nsx
        csy = sy * nsy
        for child in node:
            tag = child.tag.split("}")[-1]
            if tag == "group":
                walk(child, ctx, cty, csx, csy)
            elif tag == "path":
                d = child.attrib.get(f"{ANDROID_NS}pathData", "")
                fill = root_tint or child.attrib.get(f"{ANDROID_NS}fillColor", "#FFFFFF")
                color = override_color if override_color is not None else parse_hex_color(fill)
                raw_polys = parse_svg_path_to_polygons(d)
                xformed = [
                    [(x * csx + ctx, y * csy + cty) for (x, y) in poly]
                    for poly in raw_polys
                    if len(poly) >= 3
                ]
                shapes.append((color, xformed))

    walk(root, 0.0, 0.0, 1.0, 1.0)
    return vw, vh, shapes


def rasterize_shapes(size, bg_rgb, vw, vh, shapes, ss=2):
    w = size * ss
    h = size * ss
    scale_x = w / vw
    scale_y = h / vh
    buf = bytearray(bg_rgb) * (w * h)

    for color, polys in shapes:
        r, g, b = color
        edges = []
        min_y = h
        max_y = 0
        for poly in polys:
            n = len(poly)
            for idx in range(n):
                x0, y0 = poly[idx]
                x1, y1 = poly[(idx + 1) % n]
                x0 *= scale_x
                y0 *= scale_y
                x1 *= scale_x
                y1 *= scale_y
                if abs(y1 - y0) < 1e-9:
                    continue
                if y0 > y1:
                    x0, y0, x1, y1 = x1, y1, x0, y0
                if y0 < min_y:
                    min_y = y0
                if y1 > max_y:
                    max_y = y1
                inv_slope = (x1 - x0) / (y1 - y0)
                edges.append((y0, y1, x0, inv_slope))
        if not edges:
            continue
        y_start = max(0, int(math.floor(min_y)))
        y_end = min(h - 1, int(math.ceil(max_y)))
        for py in range(y_start, y_end + 1):
            sy = py + 0.5
            xs = []
            for y0, y1, x0, inv_slope in edges:
                if y0 <= sy < y1:
                    xs.append(x0 + (sy - y0) * inv_slope)
            if len(xs) < 2:
                continue
            xs.sort()
            row_off = py * w * 3
            for k in range(0, len(xs) - 1, 2):
                x_left = max(0, int(math.ceil(xs[k] - 0.5)))
                x_right = min(w - 1, int(math.floor(xs[k + 1] - 0.5)))
                for px in range(x_left, x_right + 1):
                    o = row_off + px * 3
                    buf[o] = r
                    buf[o + 1] = g
                    buf[o + 2] = b

    if ss == 1:
        return buf

    out = bytearray(size * size * 3)
    div = ss * ss
    for y in range(size):
        for x in range(size):
            sr = sg = sb = 0
            for dy in range(ss):
                row = (y * ss + dy) * w * 3
                for dx in range(ss):
                    o = row + (x * ss + dx) * 3
                    sr += buf[o]
                    sg += buf[o + 1]
                    sb += buf[o + 2]
            dst = (y * size + x) * 3
            out[dst] = sr // div
            out[dst + 1] = sg // div
            out[dst + 2] = sb // div
    return out


def write_rgb_png(path, width, height, rgb_bytes):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    stride = width * 3
    for y in range(height):
        raw.append(0)
        start = y * stride
        raw.extend(rgb_bytes[start:start + stride])

    def chunk(tag, data):
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(bytes(raw), level=9))
        + chunk(b"IEND", b"")
    )
    with open(path, "wb") as f:
        f.write(png)


REAL_BG_RGB = (134, 96, 194)
CALC_BG_RGB = (35, 39, 46)
CALC_FG_RGB = (86, 211, 100)
ALTERNATE_MONO_PRESETS = [
    ("OledIcon", (8, 9, 12), (245, 247, 255)),
    ("CrimsonIcon", (158, 31, 59), (255, 246, 247)),
    ("CobaltIcon", (24, 70, 139), (234, 244, 255)),
    ("PaperIcon", (244, 239, 230), (26, 23, 21)),
]


def _paeth_predictor(a, b, c):
    p = a + b - c
    pa = abs(p - a)
    pb = abs(p - b)
    pc = abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def decode_rgba_png(path):
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"Not a PNG file: {path}")
    pos = 8
    width = 0
    height = 0
    bit_depth = 0
    color_type = 0
    idat = bytearray()
    while pos < len(data):
        length, ctype = struct.unpack(">I4s", data[pos : pos + 8])
        chunk_data = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, comp, flt, interlace = struct.unpack(
                ">IIBBBBB", chunk_data
            )
            if bit_depth != 8 or color_type not in (2, 6) or comp != 0 or flt != 0 or interlace != 0:
                raise ValueError(
                    f"Unsupported PNG format in {path}: {width}x{height} b={bit_depth} ct={color_type}"
                )
        elif ctype == b"IDAT":
            idat.extend(chunk_data)
        elif ctype == b"IEND":
            break
    bpp = 4 if color_type == 6 else 3
    raw = zlib.decompress(bytes(idat))
    stride = width * bpp
    rows = []
    prev = bytearray(stride)
    idx = 0
    for _ in range(height):
        ftype = raw[idx]
        idx += 1
        cur = bytearray(raw[idx : idx + stride])
        idx += stride
        if ftype == 1:
            for x in range(bpp, stride):
                cur[x] = (cur[x] + cur[x - bpp]) & 0xFF
        elif ftype == 2:
            for x in range(stride):
                cur[x] = (cur[x] + prev[x]) & 0xFF
        elif ftype == 3:
            for x in range(stride):
                a = cur[x - bpp] if x >= bpp else 0
                cur[x] = (cur[x] + ((a + prev[x]) >> 1)) & 0xFF
        elif ftype == 4:
            for x in range(stride):
                a = cur[x - bpp] if x >= bpp else 0
                b = prev[x]
                c = prev[x - bpp] if x >= bpp else 0
                cur[x] = (cur[x] + _paeth_predictor(a, b, c)) & 0xFF
        elif ftype != 0:
            raise ValueError(f"Unsupported PNG filter {ftype}")
        prev = cur
        if bpp == 4:
            rows.append(bytes(cur))
        else:
            rgba_row = bytearray(width * 4)
            for px in range(width):
                rgba_row[px * 4] = cur[px * 3]
                rgba_row[px * 4 + 1] = cur[px * 3 + 1]
                rgba_row[px * 4 + 2] = cur[px * 3 + 2]
                rgba_row[px * 4 + 3] = 255
            rows.append(bytes(rgba_row))
    return width, height, rows


def composite_branding_icon(icon_path, out_size, bg_rgb):
    src_w, src_h, rows = decode_rgba_png(icon_path)
    out = bytearray(out_size * out_size * 3)
    bg_r, bg_g, bg_b = bg_rgb
    for y in range(out_size):
        sy = ((y + 0.5) * src_h / out_size) - 0.5
        y0 = max(0, min(src_h - 1, int(math.floor(sy))))
        y1 = max(0, min(src_h - 1, y0 + 1))
        wy1 = max(0.0, min(1.0, sy - y0))
        wy0 = 1.0 - wy1
        row0 = rows[y0]
        row1 = rows[y1]
        out_row = y * out_size * 3
        for x in range(out_size):
            sx = ((x + 0.5) * src_w / out_size) - 0.5
            x0 = max(0, min(src_w - 1, int(math.floor(sx))))
            x1 = max(0, min(src_w - 1, x0 + 1))
            wx1 = max(0.0, min(1.0, sx - x0))
            wx0 = 1.0 - wx1
            w00 = wx0 * wy0
            w10 = wx1 * wy0
            w01 = wx0 * wy1
            w11 = wx1 * wy1
            p00 = x0 * 4
            p10 = x1 * 4
            a00 = row0[p00 + 3] / 255.0
            a10 = row0[p10 + 3] / 255.0
            a01 = row1[p00 + 3] / 255.0
            a11 = row1[p10 + 3] / 255.0
            a = max(0.0, min(1.0, a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11))
            pr = (
                row0[p00] * a00 * w00
                + row0[p10] * a10 * w10
                + row1[p00] * a01 * w01
                + row1[p10] * a11 * w11
            )
            pg = (
                row0[p00 + 1] * a00 * w00
                + row0[p10 + 1] * a10 * w10
                + row1[p00 + 1] * a01 * w01
                + row1[p10 + 1] * a11 * w11
            )
            pb = (
                row0[p00 + 2] * a00 * w00
                + row0[p10 + 2] * a10 * w10
                + row1[p00 + 2] * a01 * w01
                + row1[p10 + 2] * a11 * w11
            )
            inv = 1.0 - a
            di = out_row + x * 3
            out[di] = max(0, min(255, int(pr + bg_r * inv + 0.5)))
            out[di + 1] = max(0, min(255, int(pg + bg_g * inv + 0.5)))
            out[di + 2] = max(0, min(255, int(pb + bg_b * inv + 0.5)))
    return out


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=2)
        f.write("\n")


DARK_BG_RGB = (18, 18, 22)
TINTED_BG_RGB = (0, 0, 0)
TINTED_FG_RGB = (232, 232, 232)


def build_appiconset_contents(base_png, dark_png, tinted_png):
    return {
        "images": [
            {
                "filename": base_png,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [
                    {
                        "appearance": "luminosity",
                        "value": "dark",
                    }
                ],
                "filename": dark_png,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [
                    {
                        "appearance": "luminosity",
                        "value": "tinted",
                    }
                ],
                "filename": tinted_png,
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
        ],
        "info": {"author": "xcode", "version": 1},
    }


def write_icon_family(assets_dir, icon_name, base_rgb, dark_rgb, tinted_rgb):
    icon_dir = os.path.join(assets_dir, f"{icon_name}.appiconset")
    base_png = f"{icon_name}.png"
    dark_png = f"{icon_name}-Dark.png"
    tinted_png = f"{icon_name}-Tinted.png"
    write_rgb_png(os.path.join(icon_dir, base_png), 1024, 1024, base_rgb)
    write_rgb_png(os.path.join(icon_dir, dark_png), 1024, 1024, dark_rgb)
    write_rgb_png(os.path.join(icon_dir, tinted_png), 1024, 1024, tinted_rgb)
    write_json(
        os.path.join(icon_dir, "Contents.json"),
        build_appiconset_contents(base_png, dark_png, tinted_png),
    )


def main():
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    drawable_dir = os.path.join(
        repo_root, "shared", "src", "commonMain", "composeResources", "drawable"
    )
    brand_icon_path = os.path.join(repo_root, "assets", "branding", "icon.png")
    assets_dir = os.path.join(repo_root, "iosApp", "Meta", "Assets.xcassets")

    write_json(
        os.path.join(assets_dir, "Contents.json"),
        {"info": {"author": "xcode", "version": 1}},
    )

    mono_xml = os.path.join(drawable_dir, "ic_launcher_monochrome.xml")
    if not os.path.isfile(mono_xml):
        mono_xml = os.path.join(drawable_dir, "ic_launcher_foreground.xml")

    if os.path.isfile(brand_icon_path):
        app_icon_rgb = composite_branding_icon(brand_icon_path, 1024, REAL_BG_RGB)
    else:
        real_vw, real_vh, real_shapes = extract_vector_shapes(
            os.path.join(drawable_dir, "ic_launcher_foreground.xml")
        )
        app_icon_rgb = rasterize_shapes(1024, REAL_BG_RGB, real_vw, real_vh, real_shapes, ss=2)
    app_vw, app_vh, app_dark_shapes = extract_vector_shapes(
        mono_xml, override_color=(196, 174, 240)
    )
    app_dark_rgb = rasterize_shapes(1024, (18, 16, 26), app_vw, app_vh, app_dark_shapes, ss=2)
    _, _, app_tinted_shapes = extract_vector_shapes(mono_xml, override_color=TINTED_FG_RGB)
    app_tinted_rgb = rasterize_shapes(1024, TINTED_BG_RGB, app_vw, app_vh, app_tinted_shapes, ss=2)
    write_icon_family(assets_dir, "AppIcon", app_icon_rgb, app_dark_rgb, app_tinted_rgb)

    calc_vw, calc_vh, calc_shapes = extract_vector_shapes(
        os.path.join(drawable_dir, "ic_launcher_calculator_foreground.xml"),
        override_color=CALC_FG_RGB,
    )
    calc_1024 = rasterize_shapes(1024, CALC_BG_RGB, calc_vw, calc_vh, calc_shapes, ss=2)
    calc_dark_rgb = rasterize_shapes(1024, (14, 17, 20), calc_vw, calc_vh, calc_shapes, ss=2)
    _, _, calc_tinted_shapes = extract_vector_shapes(
        os.path.join(drawable_dir, "ic_launcher_calculator_foreground.xml"),
        override_color=TINTED_FG_RGB,
    )
    calc_tinted_rgb = rasterize_shapes(1024, TINTED_BG_RGB, calc_vw, calc_vh, calc_tinted_shapes, ss=2)
    write_icon_family(assets_dir, "CalculatorIcon", calc_1024, calc_dark_rgb, calc_tinted_rgb)

    for icon_name, bg_rgb, fg_rgb in ALTERNATE_MONO_PRESETS:
        vw, vh, shapes = extract_vector_shapes(mono_xml, override_color=fg_rgb)
        rgb = rasterize_shapes(1024, bg_rgb, vw, vh, shapes, ss=2)
        dark_fg = bg_rgb if sum(bg_rgb) > 380 else fg_rgb
        if icon_name == "OledIcon":
            dark_fg = (245, 247, 255)
        elif icon_name == "CrimsonIcon":
            dark_fg = (232, 92, 120)
        elif icon_name == "CobaltIcon":
            dark_fg = (110, 170, 245)
        elif icon_name == "PaperIcon":
            dark_fg = (232, 224, 210)
        _, _, dark_shapes = extract_vector_shapes(mono_xml, override_color=dark_fg)
        dark_rgb = rasterize_shapes(1024, DARK_BG_RGB, vw, vh, dark_shapes, ss=2)
        write_icon_family(assets_dir, icon_name, rgb, dark_rgb, app_tinted_rgb)

    print("Generated all 6 iOS 1024x1024 app icons with iOS 18 dark/tinted variants (AppIcon, OledIcon, CrimsonIcon, CobaltIcon, PaperIcon, CalculatorIcon) in Assets.xcassets.")


if __name__ == "__main__":
    main()
