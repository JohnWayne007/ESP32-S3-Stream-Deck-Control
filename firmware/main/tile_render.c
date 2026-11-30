// Zeichnet Statuskacheln (Hintergrundfarbe + bis zu 3 Textzeilen) als RGB888.
#include <string.h>
#include "font_data.h"
#include "tile_render.h"

static int utf8_next(const char **s)
{
    const unsigned char *p = (const unsigned char *)*s;
    int cp;
    if (!*p) return 0;
    if (p[0] < 0x80) { cp = p[0]; *s += 1; }
    else if ((p[0] & 0xE0) == 0xC0 && p[1]) { cp = ((p[0] & 0x1F) << 6) | (p[1] & 0x3F); *s += 2; }
    else if ((p[0] & 0xF0) == 0xE0 && p[1] && p[2]) {
        cp = ((p[0] & 0x0F) << 12) | ((p[1] & 0x3F) << 6) | (p[2] & 0x3F); *s += 3;
    } else {
        // 4-Byte-Zeichen (z.B. Emoji) oder ungültig -> überspringen
        int n = (p[0] & 0xF8) == 0xF0 ? 4 : 1;
        for (int i = 1; i < n; i++) if (!p[i]) { n = i; break; }
        *s += n;
        cp = '?';
    }
    return cp;
}

static const font_glyph_t *find_glyph(const font_t *f, int cp)
{
    for (int i = 0; i < f->count; i++) if (f->glyphs[i].cp == cp) return &f->glyphs[i];
    for (int i = 0; i < f->count; i++) if (f->glyphs[i].cp == '?') return &f->glyphs[i];
    return NULL;
}

static int text_width(const font_t *f, const char *s, int max_chars)
{
    int w = 0, n = 0, cp;
    while ((max_chars < 0 || n < max_chars) && (cp = utf8_next(&s))) {
        const font_glyph_t *g = find_glyph(f, cp);
        if (g) w += g->adv;
        n++;
    }
    return w;
}

static int char_count(const char *s)
{
    int n = 0;
    while (utf8_next(&s)) n++;
    return n;
}

static void draw_text(uint8_t *rgb, int px, const font_t *f, int x, int y, const char *s, int max_chars,
                      bool ellipsis, uint32_t fg)
{
    uint8_t fr = fg >> 16, fgc = fg >> 8, fb = fg;
    int n = 0, cp;
    for (int pass = 0; pass < 2; pass++) {
        const char *t = pass == 0 ? s : "…";
        if (pass == 1 && !ellipsis) break;
        n = 0;
        while ((pass == 1 || max_chars < 0 || n < max_chars) && (cp = utf8_next(&t))) {
            const font_glyph_t *g = find_glyph(f, cp);
            n++;
            if (!g) continue;
            for (int gy = 0; gy < g->h; gy++) {
                int yy = y + g->y + gy;
                if (yy < 0 || yy >= px) continue;
                for (int gx = 0; gx < g->w; gx++) {
                    int xx = x + g->x + gx;
                    if (xx < 0 || xx >= px) continue;
                    uint8_t a = f->bits[g->off + gy * g->w + gx];
                    if (!a) continue;
                    uint8_t *p = rgb + (yy * px + xx) * 3;
                    p[0] = (p[0] * (255 - a) + fr * a) / 255;
                    p[1] = (p[1] * (255 - a) + fgc * a) / 255;
                    p[2] = (p[2] * (255 - a) + fb * a) / 255;
                }
            }
            x += g->adv;
        }
    }
}

// Größte Schrift <= max_size wählen, die in die Breite passt
static const font_t *fit_font(const char *s, int max_size, int avail, int *chars, bool *ellipsis)
{
    const font_t *best = &font_list[0];
    for (int i = font_count - 1; i >= 0; i--) {
        if (font_list[i].size > max_size) continue;
        if (text_width(&font_list[i], s, -1) <= avail) {
            *chars = -1;
            *ellipsis = false;
            return &font_list[i];
        }
        best = &font_list[i];
    }
    // Passt nicht: kleinste Schrift, mit "…" kürzen
    int ell = text_width(best, "…", -1);
    int total = char_count(s);
    int n = total;
    while (n > 0 && text_width(best, s, n) + ell > avail) n--;
    *chars = n;
    *ellipsis = true;
    return best;
}

void tile_render(uint8_t *rgb, int px, uint32_t bg, uint32_t fg,
                 const char *line1, const char *line2, const char *line3, bool flip)
{
    for (int i = 0; i < px * px; i++) {
        rgb[i * 3] = bg >> 16; rgb[i * 3 + 1] = bg >> 8; rgb[i * 3 + 2] = bg;
    }
    const char *lines[3] = { line1, line2, line3 };
    // Erste Zeile (Titel) größer
    int max_title = px >= 96 ? 21 : 17;
    int max_text  = px >= 96 ? 14 : 12;
    int avail = px - 4;

    const font_t *f[3] = { 0 };
    int chars[3], lh[3], total = 0, n = 0;
    bool ell[3];
    for (int i = 0; i < 3; i++) {
        if (!lines[i] || !lines[i][0]) continue;
        f[i] = fit_font(lines[i], i == 0 ? max_title : max_text, avail, &chars[i], &ell[i]);
        lh[i] = f[i]->size + (f[i]->size + 3) / 4;
        total += lh[i];
        n++;
    }
    int y = (px - total) / 2;
    for (int i = 0; i < 3; i++) {
        if (!f[i]) continue;
        int w = text_width(f[i], lines[i], chars[i]) + (ell[i] ? text_width(f[i], "…", -1) : 0);
        int x = (px - w) / 2;
        int yo = (lh[i] - (f[i]->ascent + f[i]->descent)) / 2;
        draw_text(rgb, px, f[i], x, y + yo, lines[i], chars[i], ell[i], fg);
        y += lh[i];
    }

    if (flip) {     // 180° drehen (Stream Deck MK.2 / XL)
        int n2 = px * px;
        for (int i = 0; i < n2 / 2; i++) {
            uint8_t *a = rgb + i * 3, *b = rgb + (n2 - 1 - i) * 3;
            for (int k = 0; k < 3; k++) { uint8_t t = a[k]; a[k] = b[k]; b[k] = t; }
        }
    }
}
