#!/usr/bin/env python3
"""Generate SVG, PNG and Android icons from one set of vector paths.

Python standard library only; PNG export uses an installed Cairo library.
On this Mac: python3 design/generate_icons.py
"""

import ctypes as C
import ctypes.util
import math
import os
import re
from pathlib import Path

DESIGN = Path(__file__).resolve().parent
RES = DESIGN.parent / "res"
TOP, BOTTOM = "#008CFF", "#0041FF"
FRAME = "M64,62 L64,72 C64,75.314 61.314,78 58,78 L42,78 C38.686,78 36,75.314 36,72 L36,36 C36,32.686 38.686,30 42,30 L58,30 C61.314,30 64,32.686 64,36 L64,41"
HOME = "M46,71 L54,71"
WING = "M45,49 L77,37 L60,54 Z"
FOLD = "M60,54 L77,37 L66,64 Z"
ROUNDED = "M24,0 L84,0 C97.255,0 108,10.745 108,24 L108,84 C108,97.255 97.255,108 84,108 L24,108 C10.745,108 0,97.255 0,84 L0,24 C0,10.745 10.745,0 24,0 Z"
ART = [(FRAME, None, "#FFFFFF", 4.5), (HOME, None, "#FFFFFF", 3),
       (WING, "#FFFFFF", None, 0), (FOLD, "#D2EEFF", None, 0)]


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def svg_art(mono=False):
    result = []
    for path, fill, stroke, width in ART:
        color = "#FFFFFF" if mono and fill else fill
        attrs = f'fill="{color or "none"}"'
        if stroke:
            attrs += f' stroke="{stroke}" stroke-width="{width}" stroke-linecap="round" stroke-linejoin="round"'
        result.append(f'<path d="{path}" {attrs}/>')
    return "\n".join(result)


def vector_art(mono=False, notification=False):
    result = []
    for path, fill, stroke, width in ART:
        color = "#FFFFFF" if mono and fill else fill
        attrs = f'android:fillColor="{color or "@android:color/transparent"}"'
        if stroke:
            attrs += f' android:strokeColor="{stroke}" android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round"'
        result.append(f'    <path android:pathData="{path}" {attrs} />')
    if notification:
        # Fill more of a 24dp notification without the adaptive-icon padding.
        return '    <group android:scaleX="1.75" android:scaleY="1.75" android:translateX="-40.5" android:translateY="-40.5">\n' + "\n".join(result) + '\n    </group>'
    return "\n".join(result)


def vector(body, size=108):
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="{size}dp" android:height="{size}dp"
    android:viewportWidth="108" android:viewportHeight="108">
{body}
</vector>
'''


def resources():
    write(DESIGN / "icon.svg", f'''<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 108 108">
<defs><linearGradient id="blue" x1="0" y1="0" x2="0" y2="1"><stop stop-color="{TOP}"/><stop offset="1" stop-color="{BOTTOM}"/></linearGradient></defs>
<path d="{ROUNDED}" fill="url(#blue)"/>
<g transform="translate(-27 -27) scale(1.5)">{svg_art()}</g>
</svg>
''')
    write(DESIGN / "icon-monochrome.svg", f'''<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108">
<g transform="translate(-27 -27) scale(1.5)">{svg_art(mono=True)}</g>
</svg>
''')
    write(RES / "drawable/ic_proxy_foreground.xml", vector(vector_art()))
    write(RES / "drawable/ic_proxy_monochrome.xml", vector(vector_art(mono=True)))
    write(RES / "drawable/ic_proxy_notification.xml", vector(vector_art(mono=True, notification=True), 24))
    write(RES / "drawable/ic_proxy_background.xml", f'''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="270" android:startColor="{TOP}" android:endColor="{BOTTOM}" />
</shape>
''')
    background = f'''    <path android:pathData="{ROUNDED}">
        <aapt:attr name="android:fillColor">
            <gradient android:startX="0" android:startY="0" android:endX="0" android:endY="108" android:type="linear">
                <item android:offset="0" android:color="{TOP}" />
                <item android:offset="1" android:color="{BOTTOM}" />
            </gradient>
        </aapt:attr>
    </path>'''
    logo_art = '    <group android:scaleX="1.5" android:scaleY="1.5" android:translateX="-27" android:translateY="-27">\n' + vector_art() + '\n    </group>'
    write(RES / "drawable/ic_proxy_logo.xml", vector(background + "\n" + logo_art))
    for api in [26, 33]:
        mono = '\n    <monochrome android:drawable="@drawable/ic_proxy_monochrome" />' if api >= 33 else ''
        adaptive = f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_proxy_background" />
    <foreground android:drawable="@drawable/ic_proxy_foreground" />{mono}
</adaptive-icon>
'''
        for name in ["ic_launcher", "ic_launcher_round"]:
            write(RES / f"mipmap-anydpi-v{api}/{name}.xml", adaptive)


def load_cairo():
    library = os.environ.get("CAIRO_LIBRARY") or ctypes.util.find_library("cairo")
    if not library:
        raise RuntimeError("未找到 Cairo，请安装 Cairo 或通过 CAIRO_LIBRARY 指定动态库。")
    cairo = C.CDLL(library)
    pointer, double, integer = C.c_void_p, C.c_double, C.c_int
    signatures = {
        "image_surface_create": (pointer, [integer, integer, integer]),
        "create": (pointer, [pointer]), "destroy": (None, [pointer]),
        "surface_destroy": (None, [pointer]),
        "surface_write_to_png": (integer, [pointer, C.c_char_p]),
        "pattern_create_linear": (pointer, [double] * 4),
        "pattern_add_color_stop_rgb": (None, [pointer] + [double] * 4),
        "pattern_destroy": (None, [pointer]), "set_source": (None, [pointer, pointer]),
        "set_source_rgb": (None, [pointer] + [double] * 3),
        "scale": (None, [pointer, double, double]), "translate": (None, [pointer, double, double]),
        "move_to": (None, [pointer, double, double]), "line_to": (None, [pointer, double, double]),
        "curve_to": (None, [pointer] + [double] * 6), "close_path": (None, [pointer]),
        "new_path": (None, [pointer]), "clip": (None, [pointer]), "paint": (None, [pointer]),
        "fill": (None, [pointer]), "stroke": (None, [pointer]), "set_line_width": (None, [pointer, double]),
        "set_line_cap": (None, [pointer, integer]), "set_line_join": (None, [pointer, integer]),
        "arc": (None, [pointer] + [double] * 5),
    }
    for name, (restype, argtypes) in signatures.items():
        function = getattr(cairo, "cairo_" + name)
        function.restype, function.argtypes = restype, argtypes
        setattr(cairo, name, function)
    return cairo


def rgb(hex_color):
    return [int(hex_color[i:i + 2], 16) / 255 for i in [1, 3, 5]]


def draw_path(cairo, context, path):
    tokens = re.findall(r"[MLCZ]|-?\d+(?:\.\d+)?", path)
    i = 0
    counts = {"M": 2, "L": 2, "C": 6, "Z": 0}
    functions = {"M": cairo.move_to, "L": cairo.line_to, "C": cairo.curve_to, "Z": cairo.close_path}
    cairo.new_path(context)
    while i < len(tokens):
        command = tokens[i]
        count = counts[command]
        functions[command](context, *map(float, tokens[i + 1:i + 1 + count]))
        i += count + 1


def png(cairo, path, size, mask="rounded", mono=False, adaptive=False):
    surface = cairo.image_surface_create(0, size, size)
    context = cairo.create(surface)
    cairo.scale(context, size / 108, size / 108)
    if mask == "circle":
        cairo.arc(context, 54, 54, 54, 0, math.tau)
    else:
        draw_path(cairo, context, ROUNDED)
    cairo.clip(context)
    gradient = cairo.pattern_create_linear(0, 0, 0, 108)
    cairo.pattern_add_color_stop_rgb(gradient, 0, *rgb("#E5EDF5" if mono else TOP))
    cairo.pattern_add_color_stop_rgb(gradient, 1, *rgb("#E5EDF5" if mono else BOTTOM))
    cairo.set_source(context, gradient)
    cairo.paint(context)
    if adaptive:
        # Android displays the central 72dp of a 108dp adaptive layer.
        cairo.translate(context, -27, -27)
        cairo.scale(context, 1.5, 1.5)
    for shape, fill, stroke, width in ART:
        draw_path(cairo, context, shape)
        if fill:
            cairo.set_source_rgb(context, *rgb("#263C55" if mono else fill))
            cairo.fill(context)
        else:
            cairo.set_source_rgb(context, *rgb("#263C55" if mono else stroke))
            cairo.set_line_width(context, width)
            cairo.set_line_cap(context, 1)
            cairo.set_line_join(context, 1)
            cairo.stroke(context)
    path.parent.mkdir(parents=True, exist_ok=True)
    status = cairo.surface_write_to_png(surface, str(path).encode())
    cairo.destroy(context)
    cairo.pattern_destroy(gradient)
    cairo.surface_destroy(surface)
    if status:
        raise RuntimeError(f"PNG export failed: {path}, Cairo status {status}")


def main():
    resources()
    cairo = load_cairo()
    png(cairo, DESIGN / "icon-1024.png", 1024, adaptive=True)
    png(cairo, DESIGN / "icon-adaptive.png", 512, adaptive=True)
    png(cairo, DESIGN / "icon-round.png", 512, "circle", adaptive=True)
    png(cairo, DESIGN / "icon-themed.png", 512, mono=True, adaptive=True)
    for density, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        png(cairo, RES / f"mipmap-{density}/ic_launcher.png", size, adaptive=True)
        png(cairo, RES / f"mipmap-{density}/ic_launcher_round.png", size, "circle", adaptive=True)
    print("Generated SVG masters, PNG exports and Android launcher/header/notification resources.")


if __name__ == "__main__":
    main()
