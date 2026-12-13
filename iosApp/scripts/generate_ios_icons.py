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


def extract_vector_shapes(xml_path):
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
                color = parse_hex_color(fill)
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


def extract_bg_color(values_xml_path, default_rgb):
    tree = ET.parse(values_xml_path)
    for elem in tree.getroot():
        if elem.text and elem.text.strip().startswith("#"):
            return parse_hex_color(elem.text.strip(), default_rgb)
    return default_rgb


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=2)
        f.write("\n")


def main():
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    res_dir = os.path.join(repo_root, "app", "src", "main", "res")
    assets_dir = os.path.join(repo_root, "iosApp", "Meta", "Assets.xcassets")
    alt_dir = os.path.join(repo_root, "iosApp", "Meta", "AlternateIcons")

    write_json(
        os.path.join(assets_dir, "Contents.json"),
        {"info": {"author": "xcode", "version": 1}},
    )

    real_bg = extract_bg_color(
        os.path.join(res_dir, "values", "ic_launcher_background.xml"), (31, 31, 31)
    )
    real_vw, real_vh, real_shapes = extract_vector_shapes(
        os.path.join(res_dir, "drawable", "ic_launcher_foreground.xml")
    )
    app_icon_rgb = rasterize_shapes(1024, real_bg, real_vw, real_vh, real_shapes, ss=2)
    write_rgb_png(
        os.path.join(assets_dir, "AppIcon.appiconset", "AppIcon.png"),
        1024,
        1024,
        app_icon_rgb,
    )
    write_json(
        os.path.join(assets_dir, "AppIcon.appiconset", "Contents.json"),
        {
            "images": [
                {
                    "filename": "AppIcon.png",
                    "idiom": "universal",
                    "platform": "ios",
                    "size": "1024x1024",
                }
            ],
            "info": {"author": "xcode", "version": 1},
        },
    )

    calc_bg = extract_bg_color(
        os.path.join(res_dir, "values", "ic_launcher_calculator_background.xml"),
        (255, 126, 0),
    )
    calc_vw, calc_vh, calc_shapes = extract_vector_shapes(
        os.path.join(res_dir, "drawable", "ic_launcher_calculator_foreground.xml")
    )
    calc_1024 = rasterize_shapes(1024, calc_bg, calc_vw, calc_vh, calc_shapes, ss=2)
    write_rgb_png(
        os.path.join(assets_dir, "CalculatorIcon.appiconset", "CalculatorIcon.png"),
        1024,
        1024,
        calc_1024,
    )
    write_json(
        os.path.join(assets_dir, "CalculatorIcon.appiconset", "Contents.json"),
        {
            "images": [
                {
                    "filename": "CalculatorIcon.png",
                    "idiom": "universal",
                    "platform": "ios",
                    "size": "1024x1024",
                }
            ],
            "info": {"author": "xcode", "version": 1},
        },
    )

    calc_120 = rasterize_shapes(120, calc_bg, calc_vw, calc_vh, calc_shapes, ss=2)
    calc_180 = rasterize_shapes(180, calc_bg, calc_vw, calc_vh, calc_shapes, ss=2)
    write_rgb_png(os.path.join(alt_dir, "CalculatorIcon@2x.png"), 120, 120, calc_120)
    write_rgb_png(os.path.join(alt_dir, "CalculatorIcon@3x.png"), 180, 180, calc_180)
    print("Generated iOS AppIcon (1024x1024) and CalculatorIcon (1024x1024, @2x, @3x) successfully.")


if __name__ == "__main__":
    main()
