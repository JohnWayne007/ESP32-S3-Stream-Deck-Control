#!/usr/bin/env python3
"""Erzeugt main/font_data.c/.h: Bitmap-Schrift (8-Bit-Alpha) für die Tastenbilder.
Aufruf: python tools/gen_font.py   (Pillow + DejaVuSansCondensed-Bold.ttf nötig, oder FONT=...)"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONT = os.environ.get("FONT", "/usr/share/fonts/truetype/dejavu/DejaVuSansCondensed-Bold.ttf")
SIZES = [8, 9, 10, 11, 12, 14, 17, 21]
CHARS = [chr(c) for c in range(32, 127)] + list("ÄÖÜäöüß…°–▶◀→✓·●éèáàçñ×✗")


def main():
    c = ["// Automatisch erzeugt von tools/gen_font.py – nicht von Hand ändern",
         '#include "font_data.h"', ""]
    fonts = []
    for size in SIZES:
        f = ImageFont.truetype(FONT, size)
        ascent, descent = f.getmetrics()
        data = bytearray()
        glyphs = []
        for ch in CHARS:
            adv = round(f.getlength(ch))
            bbox = f.getbbox(ch)            # relativ zur Grundlinie oben (y=0 = Oberkante ascent)
            if bbox[2] <= bbox[0] or bbox[3] <= bbox[1]:
                glyphs.append((ord(ch), adv, 0, 0, 0, 0, len(data)))
                continue
            w, h = bbox[2] - bbox[0], bbox[3] - bbox[1]
            img = Image.new("L", (w, h), 0)
            ImageDraw.Draw(img).text((-bbox[0], -bbox[1]), ch, font=f, fill=255)
            glyphs.append((ord(ch), adv, w, h, bbox[0], bbox[1], len(data)))
            data += img.tobytes()
        name = f"font{size}"
        c.append(f"static const uint8_t {name}_bits[{len(data)}] = {{" +
                 ",".join(str(b) for b in data) + "};")
        c.append(f"static const font_glyph_t {name}_glyphs[{len(glyphs)}] = {{")
        for g in glyphs:
            c.append("    {%d, %d, %d, %d, %d, %d, %d}," % g)
        c.append("};")
        fonts.append((name, size, ascent, descent, len(glyphs)))
    c.append("")
    c.append("const font_t font_list[] = {")
    for name, size, asc, desc, n in fonts:
        c.append(f"    {{ {size}, {asc}, {desc}, {n}, {name}_glyphs, {name}_bits }},")
    c.append("};")
    c.append(f"const int font_count = {len(fonts)};")

    h = """// Automatisch erzeugt von tools/gen_font.py
#pragma once
#include <stdint.h>

typedef struct {
    uint16_t cp;        // Unicode-Codepoint
    uint8_t  adv;       // Vorschub in Pixel
    uint8_t  w, h;      // Bitmapgröße
    int8_t   x, y;      // Versatz (y ab Oberkante der Zeile)
    uint32_t off;       // Offset in bits[]
} font_glyph_t;

typedef struct {
    uint8_t size;       // Pixelgröße
    uint8_t ascent, descent;
    uint16_t count;
    const font_glyph_t *glyphs;
    const uint8_t *bits;  // 8-Bit-Alpha
} font_t;

extern const font_t font_list[];   // aufsteigend nach Größe
extern const int font_count;
"""
    open(os.path.join(ROOT, "main", "font_data.c"), "w").write("\n".join(c) + "\n")
    open(os.path.join(ROOT, "main", "font_data.h"), "w").write(h)
    print("Schriftgrößen:", SIZES, "Glyphen:", len(CHARS))


if __name__ == "__main__":
    main()
