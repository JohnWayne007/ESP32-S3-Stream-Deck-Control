#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include "json_lite.h"

// Rekursiver Abstieg; füllt tok[] in Dokumentreihenfolge
typedef struct { const char *js; size_t len; size_t pos; jtok_t *tok; int max; int n; } jp_t;

static void skip_ws(jp_t *p)
{
    while (p->pos < p->len) {
        char c = p->js[p->pos];
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') p->pos++;
        else break;
    }
}

static int new_tok(jp_t *p, jtype_t type, int start)
{
    if (p->n >= p->max) return -1;
    jtok_t *t = &p->tok[p->n];
    t->type = type; t->start = start; t->end = -1; t->size = 0; t->next = -1;
    return p->n++;
}

static int parse_value(jp_t *p, int depth);

static int parse_string(jp_t *p)
{
    size_t start = ++p->pos;                 // nach "
    while (p->pos < p->len) {
        char c = p->js[p->pos];
        if (c == '\\') { p->pos += 2; continue; }
        if (c == '"') {
            int i = new_tok(p, JT_STRING, (int)start);
            if (i < 0) return -1;
            p->tok[i].end = (int)p->pos;
            p->tok[i].next = p->n;
            p->pos++;
            return i;
        }
        p->pos++;
    }
    return -2;
}

static int parse_value(jp_t *p, int depth)
{
    if (depth > 64) return -2;
    skip_ws(p);
    if (p->pos >= p->len) return -2;
    char c = p->js[p->pos];
    if (c == '"') return parse_string(p);
    if (c == '{' || c == '[') {
        bool obj = c == '{';
        int i = new_tok(p, obj ? JT_OBJECT : JT_ARRAY, (int)p->pos);
        if (i < 0) return -1;
        p->pos++;
        skip_ws(p);
        char close = obj ? '}' : ']';
        if (p->pos < p->len && p->js[p->pos] == close) {
            p->pos++;
            p->tok[i].end = (int)p->pos;
            p->tok[i].next = p->n;
            return i;
        }
        while (1) {
            skip_ws(p);
            if (obj) {
                if (p->pos >= p->len || p->js[p->pos] != '"') return -2;
                int k = parse_string(p);
                if (k < 0) return k;
                skip_ws(p);
                if (p->pos >= p->len || p->js[p->pos] != ':') return -2;
                p->pos++;
            }
            int v = parse_value(p, depth + 1);
            if (v < 0) return v;
            p->tok[i].size++;
            skip_ws(p);
            if (p->pos >= p->len) return -2;
            if (p->js[p->pos] == ',') { p->pos++; continue; }
            if (p->js[p->pos] == close) {
                p->pos++;
                p->tok[i].end = (int)p->pos;
                p->tok[i].next = p->n;
                return i;
            }
            return -2;
        }
    }
    // Primitive: Zahl, true, false, null
    size_t start = p->pos;
    while (p->pos < p->len) {
        char d = p->js[p->pos];
        if (d == ',' || d == '}' || d == ']' || d == ' ' || d == '\n' || d == '\r' || d == '\t') break;
        p->pos++;
    }
    if (p->pos == start) return -2;
    int i = new_tok(p, JT_PRIMITIVE, (int)start);
    if (i < 0) return -1;
    p->tok[i].end = (int)p->pos;
    p->tok[i].next = p->n;
    return i;
}

int json_parse(const char *js, size_t len, jtok_t *tok, int max_tok)
{
    jp_t p = { js, len, 0, tok, max_tok, 0 };
    int r = parse_value(&p, 0);
    if (r < 0) return r;
    return p.n;
}

bool json_eq(const char *js, const jtok_t *t, int i, const char *s)
{
    if (i < 0 || t[i].type != JT_STRING) return false;
    size_t n = strlen(s);
    return (size_t)(t[i].end - t[i].start) == n && memcmp(js + t[i].start, s, n) == 0;
}

int json_obj_get(const char *js, const jtok_t *t, int obj, const char *key)
{
    if (obj < 0 || t[obj].type != JT_OBJECT) return -1;
    int i = obj + 1;
    for (int k = 0; k < t[obj].size; k++) {
        int val = i + 1;
        if (json_eq(js, t, i, key)) return val;
        i = t[val].next;
    }
    return -1;
}

int json_arr_get(const jtok_t *t, int arr, int idx)
{
    if (arr < 0 || t[arr].type != JT_ARRAY || idx >= t[arr].size) return -1;
    int i = arr + 1;
    for (int k = 0; k < idx; k++) i = t[i].next;
    return i;
}

static int hexv(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

void json_str(const char *js, const jtok_t *t, int i, char *out, size_t n)
{
    if (!n) return;
    out[0] = 0;
    if (i < 0 || t[i].type != JT_STRING) return;
    size_t o = 0;
    for (int p = t[i].start; p < t[i].end && o + 1 < n; p++) {
        char c = js[p];
        if (c != '\\') { out[o++] = c; continue; }
        if (++p >= t[i].end) break;
        c = js[p];
        switch (c) {
        case 'n': out[o++] = '\n'; break;
        case 't': out[o++] = '\t'; break;
        case 'r': out[o++] = '\r'; break;
        case 'b': case 'f': break;
        case 'u': {
            if (p + 4 >= t[i].end) { p = t[i].end; break; }
            int a = hexv(js[p + 1]), b = hexv(js[p + 2]), c2 = hexv(js[p + 3]), d = hexv(js[p + 4]);
            p += 4;
            if (a < 0 || b < 0 || c2 < 0 || d < 0) break;
            unsigned cp = (a << 12) | (b << 8) | (c2 << 4) | d;
            if (cp >= 0xD800 && cp <= 0xDFFF) { cp = '?'; }      // Surrogates: vereinfachen
            if (cp < 0x80) { out[o++] = cp; }
            else if (cp < 0x800) {
                if (o + 2 >= n) break;
                out[o++] = 0xC0 | (cp >> 6); out[o++] = 0x80 | (cp & 0x3F);
            } else {
                if (o + 3 >= n) break;
                out[o++] = 0xE0 | (cp >> 12); out[o++] = 0x80 | ((cp >> 6) & 0x3F); out[o++] = 0x80 | (cp & 0x3F);
            }
            break;
        }
        default: out[o++] = c; break;        // \" \\ \/
        }
    }
    out[o] = 0;
}

long json_int(const char *js, const jtok_t *t, int i, long def)
{
    if (i < 0 || t[i].type != JT_PRIMITIVE) return def;
    if (js[t[i].start] == 't') return 1;
    if (js[t[i].start] == 'f') return 0;
    if (js[t[i].start] == 'n') return def;
    return strtol(js + t[i].start, NULL, 10);
}

bool json_is_null(const char *js, const jtok_t *t, int i)
{
    return i < 0 || (t[i].type == JT_PRIMITIVE && js[t[i].start] == 'n');
}

void json_raw(const char *js, const jtok_t *t, int i, const char **p, int *len)
{
    if (i < 0) { *p = "null"; *len = 4; return; }
    int s = t[i].start, e = t[i].end;
    if (t[i].type == JT_STRING) { s--; e++; }
    *p = js + s;
    *len = e - s;
}

size_t json_escape(const char *s, char *out, size_t n)
{
    size_t o = 0;
    if (n < 3) { if (n) out[0] = 0; return 0; }
    out[o++] = '"';
    for (; s && *s; s++) {
        unsigned char c = *s;
        size_t need = (c == '"' || c == '\\') ? 2 : c < 0x20 ? 6 : 1;
        if (o + need + 2 > n) break;                   // Platz für '"' und NUL
        if (c == '"' || c == '\\') { out[o++] = '\\'; out[o++] = c; }
        else if (c < 0x20) { o += snprintf(out + o, n - o, "\\u%04x", c); }
        else out[o++] = c;
    }
    out[o++] = '"';
    out[o] = 0;
    return o;
}
