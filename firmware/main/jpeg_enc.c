// Minimaler Baseline-JPEG-Encoder (4:4:4, Standard-Huffman-Tabellen)
// für die kleinen Tastenbilder (72x72 / 96x96). Breite/Höhe: Vielfache von 8.

#include <math.h>
#include <string.h>
#include "jpeg_enc.h"

static const uint8_t ZIGZAG[64] = {
     0,  1,  8, 16,  9,  2,  3, 10, 17, 24, 32, 25, 18, 11,  4,  5,
    12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13,  6,  7, 14, 21, 28,
    35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
    58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63,
};

// Standard-Quantisierungstabellen (natürliche Reihenfolge, ITU T.81 Anhang K)
static const uint8_t Q_LUM[64] = {
    16, 11, 10, 16, 24, 40, 51, 61,   12, 12, 14, 19, 26, 58, 60, 55,
    14, 13, 16, 24, 40, 57, 69, 56,   14, 17, 22, 29, 51, 87, 80, 62,
    18, 22, 37, 56, 68,109,103, 77,   24, 35, 55, 64, 81,104,113, 92,
    49, 64, 78, 87,103,121,120,101,   72, 92, 95, 98,112,100,103, 99,
};
static const uint8_t Q_CHR[64] = {
    17, 18, 24, 47, 99, 99, 99, 99,   18, 21, 26, 66, 99, 99, 99, 99,
    24, 26, 56, 99, 99, 99, 99, 99,   47, 66, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,   99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,   99, 99, 99, 99, 99, 99, 99, 99,
};

// Standard-Huffman-Tabellen
static const uint8_t DC_LUM_BITS[16] = { 0,1,5,1,1,1,1,1,1,0,0,0,0,0,0,0 };
static const uint8_t DC_LUM_VAL[12]  = { 0,1,2,3,4,5,6,7,8,9,10,11 };
static const uint8_t DC_CHR_BITS[16] = { 0,3,1,1,1,1,1,1,1,1,1,0,0,0,0,0 };
static const uint8_t DC_CHR_VAL[12]  = { 0,1,2,3,4,5,6,7,8,9,10,11 };
static const uint8_t AC_LUM_BITS[16] = { 0,2,1,3,3,2,4,3,5,5,4,4,0,0,1,0x7d };
static const uint8_t AC_LUM_VAL[162] = {
    0x01,0x02,0x03,0x00,0x04,0x11,0x05,0x12,0x21,0x31,0x41,0x06,0x13,0x51,0x61,0x07,
    0x22,0x71,0x14,0x32,0x81,0x91,0xa1,0x08,0x23,0x42,0xb1,0xc1,0x15,0x52,0xd1,0xf0,
    0x24,0x33,0x62,0x72,0x82,0x09,0x0a,0x16,0x17,0x18,0x19,0x1a,0x25,0x26,0x27,0x28,
    0x29,0x2a,0x34,0x35,0x36,0x37,0x38,0x39,0x3a,0x43,0x44,0x45,0x46,0x47,0x48,0x49,
    0x4a,0x53,0x54,0x55,0x56,0x57,0x58,0x59,0x5a,0x63,0x64,0x65,0x66,0x67,0x68,0x69,
    0x6a,0x73,0x74,0x75,0x76,0x77,0x78,0x79,0x7a,0x83,0x84,0x85,0x86,0x87,0x88,0x89,
    0x8a,0x92,0x93,0x94,0x95,0x96,0x97,0x98,0x99,0x9a,0xa2,0xa3,0xa4,0xa5,0xa6,0xa7,
    0xa8,0xa9,0xaa,0xb2,0xb3,0xb4,0xb5,0xb6,0xb7,0xb8,0xb9,0xba,0xc2,0xc3,0xc4,0xc5,
    0xc6,0xc7,0xc8,0xc9,0xca,0xd2,0xd3,0xd4,0xd5,0xd6,0xd7,0xd8,0xd9,0xda,0xe1,0xe2,
    0xe3,0xe4,0xe5,0xe6,0xe7,0xe8,0xe9,0xea,0xf1,0xf2,0xf3,0xf4,0xf5,0xf6,0xf7,0xf8,
    0xf9,0xfa,
};
static const uint8_t AC_CHR_BITS[16] = { 0,2,1,2,4,4,3,4,7,5,4,4,0,1,2,0x77 };
static const uint8_t AC_CHR_VAL[162] = {
    0x00,0x01,0x02,0x03,0x11,0x04,0x05,0x21,0x31,0x06,0x12,0x41,0x51,0x07,0x61,0x71,
    0x13,0x22,0x32,0x81,0x08,0x14,0x42,0x91,0xa1,0xb1,0xc1,0x09,0x23,0x33,0x52,0xf0,
    0x15,0x62,0x72,0xd1,0x0a,0x16,0x24,0x34,0xe1,0x25,0xf1,0x17,0x18,0x19,0x1a,0x26,
    0x27,0x28,0x29,0x2a,0x35,0x36,0x37,0x38,0x39,0x3a,0x43,0x44,0x45,0x46,0x47,0x48,
    0x49,0x4a,0x53,0x54,0x55,0x56,0x57,0x58,0x59,0x5a,0x63,0x64,0x65,0x66,0x67,0x68,
    0x69,0x6a,0x73,0x74,0x75,0x76,0x77,0x78,0x79,0x7a,0x82,0x83,0x84,0x85,0x86,0x87,
    0x88,0x89,0x8a,0x92,0x93,0x94,0x95,0x96,0x97,0x98,0x99,0x9a,0xa2,0xa3,0xa4,0xa5,
    0xa6,0xa7,0xa8,0xa9,0xaa,0xb2,0xb3,0xb4,0xb5,0xb6,0xb7,0xb8,0xb9,0xba,0xc2,0xc3,
    0xc4,0xc5,0xc6,0xc7,0xc8,0xc9,0xca,0xd2,0xd3,0xd4,0xd5,0xd6,0xd7,0xd8,0xd9,0xda,
    0xe2,0xe3,0xe4,0xe5,0xe6,0xe7,0xe8,0xe9,0xea,0xf2,0xf3,0xf4,0xf5,0xf6,0xf7,0xf8,
    0xf9,0xfa,
};

typedef struct { uint16_t code[256]; uint8_t size[256]; } huff_t;

typedef struct {
    uint8_t *out;
    size_t   cap, len;
    uint32_t bits;
    int      nbits;
    bool     overflow;
} writer_t;

static void put_byte(writer_t *w, uint8_t b)
{
    if (w->len < w->cap) w->out[w->len++] = b; else w->overflow = true;
}

static void put_word(writer_t *w, uint16_t v) { put_byte(w, v >> 8); put_byte(w, v & 0xFF); }

static void put_bits(writer_t *w, uint32_t code, int size)
{
    w->bits = (w->bits << size) | (code & ((1u << size) - 1));
    w->nbits += size;
    while (w->nbits >= 8) {
        uint8_t b = (w->bits >> (w->nbits - 8)) & 0xFF;
        put_byte(w, b);
        if (b == 0xFF) put_byte(w, 0x00);      // Byte-Stuffing
        w->nbits -= 8;
    }
}

static void flush_bits(writer_t *w)
{
    if (w->nbits > 0) put_bits(w, 0x7F, 8 - w->nbits);   // mit 1-Bits auffüllen
}

static void build_huff(huff_t *h, const uint8_t bits[16], const uint8_t *val)
{
    memset(h, 0, sizeof(*h));
    uint16_t code = 0;
    int k = 0;
    for (int len = 1; len <= 16; len++) {
        for (int i = 0; i < bits[len - 1]; i++) {
            h->code[val[k]] = code++;
            h->size[val[k]] = len;
            k++;
        }
        code <<= 1;
    }
}

static void write_dht(writer_t *w, uint8_t cls_id, const uint8_t bits[16], const uint8_t *val, int nval)
{
    put_word(w, 0xFFC4);
    put_word(w, 2 + 1 + 16 + nval);
    put_byte(w, cls_id);
    for (int i = 0; i < 16; i++) put_byte(w, bits[i]);
    for (int i = 0; i < nval; i++) put_byte(w, val[i]);
}

static float s_cos[8][8];
static bool  s_cos_ready = false;

static void init_cos(void)
{
    for (int u = 0; u < 8; u++) {
        float cu = u == 0 ? (float)(1.0 / sqrt(2.0)) : 1.0f;
        for (int x = 0; x < 8; x++) {
            s_cos[u][x] = 0.5f * cu * (float)cos((2 * x + 1) * u * M_PI / 16.0);
        }
    }
    s_cos_ready = true;
}

static int category(int v)
{
    if (v < 0) v = -v;
    int n = 0;
    while (v) { n++; v >>= 1; }
    return n;
}

static void encode_block(writer_t *w, const float in[64], const uint8_t q[64], int *dc_prev,
                         const huff_t *hdc, const huff_t *hac)
{
    float tmp[64];
    // Zeilen-DCT
    for (int y = 0; y < 8; y++) {
        for (int u = 0; u < 8; u++) {
            float s = 0;
            for (int x = 0; x < 8; x++) s += s_cos[u][x] * in[y * 8 + x];
            tmp[y * 8 + u] = s;
        }
    }
    int coef[64];
    for (int u = 0; u < 8; u++) {
        for (int v = 0; v < 8; v++) {
            float s = 0;
            for (int y = 0; y < 8; y++) s += s_cos[v][y] * tmp[y * 8 + u];
            int idx = v * 8 + u;
            coef[idx] = (int)lroundf(s / q[idx]);
        }
    }

    // DC
    int diff = coef[0] - *dc_prev;
    *dc_prev = coef[0];
    int cat = category(diff);
    put_bits(w, hdc->code[cat], hdc->size[cat]);
    if (cat) put_bits(w, diff < 0 ? diff - 1 : diff, cat);

    // AC
    int run = 0;
    for (int k = 1; k < 64; k++) {
        int v = coef[ZIGZAG[k]];
        if (v == 0) { run++; continue; }
        while (run > 15) { put_bits(w, hac->code[0xF0], hac->size[0xF0]); run -= 16; }
        int c = category(v);
        int sym = (run << 4) | c;
        put_bits(w, hac->code[sym], hac->size[sym]);
        put_bits(w, v < 0 ? v - 1 : v, c);
        run = 0;
    }
    if (run) put_bits(w, hac->code[0x00], hac->size[0x00]);   // EOB
}

size_t jpeg_encode_rgb(const uint8_t *rgb, int width, int height, int quality, uint8_t *out, size_t cap)
{
    if (!s_cos_ready) init_cos();
    if (quality < 1) quality = 1;
    if (quality > 100) quality = 100;
    int scale = quality < 50 ? 5000 / quality : 200 - quality * 2;
    uint8_t ql[64], qc[64];
    for (int i = 0; i < 64; i++) {
        int a = (Q_LUM[i] * scale + 50) / 100, b = (Q_CHR[i] * scale + 50) / 100;
        ql[i] = a < 1 ? 1 : a > 255 ? 255 : a;
        qc[i] = b < 1 ? 1 : b > 255 ? 255 : b;
    }
    static huff_t hdl, hal, hdc, hac;
    static bool huff_ready = false;
    if (!huff_ready) {
        build_huff(&hdl, DC_LUM_BITS, DC_LUM_VAL);
        build_huff(&hal, AC_LUM_BITS, AC_LUM_VAL);
        build_huff(&hdc, DC_CHR_BITS, DC_CHR_VAL);
        build_huff(&hac, AC_CHR_BITS, AC_CHR_VAL);
        huff_ready = true;
    }

    writer_t w = { .out = out, .cap = cap };
    put_word(&w, 0xFFD8);                               // SOI
    static const uint8_t app0[] = { 0xFF,0xE0,0,16,'J','F','I','F',0,1,1,0,0,1,0,1,0,0 };
    for (size_t i = 0; i < sizeof(app0); i++) put_byte(&w, app0[i]);
    for (int t = 0; t < 2; t++) {                      // DQT
        put_word(&w, 0xFFDB);
        put_word(&w, 67);
        put_byte(&w, t);
        const uint8_t *q = t ? qc : ql;
        for (int i = 0; i < 64; i++) put_byte(&w, q[ZIGZAG[i]]);
    }
    put_word(&w, 0xFFC0);                               // SOF0
    put_word(&w, 17);
    put_byte(&w, 8);
    put_word(&w, height);
    put_word(&w, width);
    put_byte(&w, 3);
    put_byte(&w, 1); put_byte(&w, 0x11); put_byte(&w, 0);
    put_byte(&w, 2); put_byte(&w, 0x11); put_byte(&w, 1);
    put_byte(&w, 3); put_byte(&w, 0x11); put_byte(&w, 1);
    write_dht(&w, 0x00, DC_LUM_BITS, DC_LUM_VAL, 12);
    write_dht(&w, 0x10, AC_LUM_BITS, AC_LUM_VAL, 162);
    write_dht(&w, 0x01, DC_CHR_BITS, DC_CHR_VAL, 12);
    write_dht(&w, 0x11, AC_CHR_BITS, AC_CHR_VAL, 162);
    put_word(&w, 0xFFDA);                               // SOS
    put_word(&w, 12);
    put_byte(&w, 3);
    put_byte(&w, 1); put_byte(&w, 0x00);
    put_byte(&w, 2); put_byte(&w, 0x11);
    put_byte(&w, 3); put_byte(&w, 0x11);
    put_byte(&w, 0); put_byte(&w, 63); put_byte(&w, 0);

    int dcy = 0, dcb = 0, dcr = 0;
    float by[64], bb[64], br[64];
    for (int my = 0; my < height; my += 8) {
        for (int mx = 0; mx < width; mx += 8) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    const uint8_t *p = rgb + ((my + y) * width + (mx + x)) * 3;
                    float r = p[0], g = p[1], b = p[2];
                    int i = y * 8 + x;
                    by[i] = 0.299f * r + 0.587f * g + 0.114f * b - 128.0f;
                    bb[i] = -0.168736f * r - 0.331264f * g + 0.5f * b;
                    br[i] = 0.5f * r - 0.418688f * g - 0.081312f * b;
                }
            }
            encode_block(&w, by, ql, &dcy, &hdl, &hal);
            encode_block(&w, bb, qc, &dcb, &hdc, &hac);
            encode_block(&w, br, qc, &dcr, &hdc, &hac);
            if (w.overflow) return 0;
        }
    }
    flush_bits(&w);
    put_word(&w, 0xFFD9);                               // EOI
    return w.overflow ? 0 : w.len;
}
