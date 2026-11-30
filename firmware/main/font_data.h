// Automatisch erzeugt von tools/gen_font.py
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
