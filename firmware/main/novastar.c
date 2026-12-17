// LED-Wand (Novastar VX400) – Presets lesen und laden über die Schnittstelle der Weboberfläche.
//
// Am Gerät geprüft (13.12.2026, VX400 mit Weboberfläche „unico“ auf Port 19999):
//   Jede Anfrage trägt die Kopfzeilen  ip: <IP des VX400>,  port: 8088,  protocol: http.
//   GET  /unico/v1/node/open-detail  -> {"code":0,"data":{"sn":"…","startTime":"…"}}
//   Schlüssel (Kopfzeile Authorization) = JWT HS256 mit {"SN":"<sn>"}, signiert mit startTime.
//   GET  /unico/v1/preset            -> {"code":0,"data":{"list":[{guid,serial,name,currentRegion,switchEffect},…]}}
//   POST /unico/v1/preset/apply      -> lädt ein Preset (targetRegion 2 = Programm)
//   Schwarz (FTB): Zustand je Bildschirm in GET /unico/v1/screen/list-detail ("ftb":{"enable":0|1,"time":…});
//   schalten wie die Weboberfläche: {"screenGuidList":[…],"ftb":{"enable":1,"time":…}} an
//   POST /unico/v1/ucenter/screen/ftb (sonst PUT /unico/v1/screen/ftb). Geschaltet werden die Bildschirme,
//   die in den Presets vorkommen (die LED-Wand, nicht der Monitorausgang MVR).
//   Falscher Schlüssel: {"code":8273,"message":": token is not correct"} – z. B. nach Neustart des VX400.

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/semphr.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "nvs.h"
#include "lwip/sockets.h"
#include "lwip/netdb.h"
#include "json_lite.h"
#include "novastar.h"

static const char *TAG = "nova";

#define NVS_NS       "nova"
#define POLL_MS      5000
#define RESP_CAP     (24 * 1024)
#define TOK_CAP      700
#define NODE_PORT    "8088"
#define RESULT_SHOW_S 20

static SemaphoreHandle_t s_lock;
static bool  s_enabled = true;
static char  s_url[128] = NOVA_DEFAULT_URL;
static nova_status_t s_st;                    // unter s_lock
static volatile int  s_apply_req = -1;        // angeforderter Index
static volatile int  s_black_req = -1;        // gewünschter Zustand 0/1, -1 = nichts
#define WALL_MAX 4
static char s_wall[WALL_MAX][40];             // Bildschirme der LED-Wand (aus den Presets)
static int  s_wall_n, s_ftb_time;
static int64_t s_black_t;
static volatile bool s_wake;
static int64_t s_result_t;
static char  s_token[200], s_token_host[64];

static void lock(void)   { xSemaphoreTake(s_lock, portMAX_DELAY); }
static void unlock(void) { xSemaphoreGive(s_lock); }

// ---------------------------------------------------------------- Adresse

static void parse_url(const char *url, char *host, size_t hl, int *port)
{
    const char *p = strstr(url, "://");
    p = p ? p + 3 : url;
    while (*p == ' ') p++;
    size_t n = 0;
    while (p[n] && (isalnum((unsigned char)p[n]) || p[n] == '.' || p[n] == '-') && n + 1 < hl) { host[n] = p[n]; n++; }
    host[n] = 0;
    *port = 19999;
    if (p[n] == ':') {
        int v = atoi(p + n + 1);
        if (v > 0 && v < 65536) *port = v;
    }
}

bool novastar_set_config(bool enabled, const char *url, char *err, size_t errlen)
{
    char host[64]; int port;
    parse_url(url, host, sizeof(host), &port);
    if (enabled && !host[0]) { snprintf(err, errlen, "Adresse fehlt (z. B. %s)", NOVA_DEFAULT_URL); return false; }
    if (strlen(url) >= sizeof(s_url)) { snprintf(err, errlen, "Adresse zu lang"); return false; }
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "on", enabled ? 1 : 0);
        nvs_set_str(h, "url", url);
        nvs_commit(h);
        nvs_close(h);
    }
    lock();
    s_enabled = enabled;
    snprintf(s_url, sizeof(s_url), "%s", url);
    s_st.ever = false; s_st.count = 0; s_st.total = 0; s_st.reachable = false;
    snprintf(s_st.state, sizeof(s_st.state), enabled ? "verbinde …" : "ausgeschaltet");
    unlock();
    s_token[0] = 0;
    s_wake = true;
    return true;
}

void novastar_get_config(bool *enabled, char *url, size_t urllen)
{
    lock();
    *enabled = s_enabled;
    snprintf(url, urllen, "%s", s_url);
    unlock();
}

void novastar_get(nova_status_t *o)
{
    lock();
    *o = s_st;
    o->enabled = s_enabled;
    if (s_st.result) o->result_age_s = (int)((esp_timer_get_time() - s_result_t) / 1000000);
    if (s_st.black_result) o->black_age_s = (int)((esp_timer_get_time() - s_black_t) / 1000000);
    unlock();
}

bool novastar_black_toggle(void)
{
    lock();
    bool ok = s_enabled && s_st.reachable && s_st.loading < 0 && !s_st.black_busy && s_st.black >= 0;
    if (ok) { s_st.black_busy = true; s_black_req = s_st.black == 1 ? 0 : 1; }
    unlock();
    if (ok) s_wake = true;
    return ok;
}

bool novastar_apply(int idx)
{
    lock();
    bool ok = s_enabled && s_st.reachable && s_st.loading < 0 && !s_st.black_busy && idx >= 0 && idx < s_st.count;
    if (ok) { s_st.loading = idx; s_apply_req = idx; }
    unlock();
    if (ok) s_wake = true;
    return ok;
}

// ---------------------------------------------------------------- SHA-256 / HMAC / JWT

typedef struct { uint32_t h[8]; uint8_t buf[64]; uint64_t len; size_t n; } sha_t;
static const uint32_t K[64] = {
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,
    0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,
    0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,
    0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2 };
#define ROR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))
static void sha_block(sha_t *s, const uint8_t *p)
{
    uint32_t w[64], a, b, c, d, e, f, g, h;
    for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[4*i] << 24 | (uint32_t)p[4*i+1] << 16 | (uint32_t)p[4*i+2] << 8 | p[4*i+3];
    for (int i = 16; i < 64; i++) {
        uint32_t s0 = ROR(w[i-15], 7) ^ ROR(w[i-15], 18) ^ (w[i-15] >> 3);
        uint32_t s1 = ROR(w[i-2], 17) ^ ROR(w[i-2], 19) ^ (w[i-2] >> 10);
        w[i] = w[i-16] + s0 + w[i-7] + s1;
    }
    a = s->h[0]; b = s->h[1]; c = s->h[2]; d = s->h[3]; e = s->h[4]; f = s->h[5]; g = s->h[6]; h = s->h[7];
    for (int i = 0; i < 64; i++) {
        uint32_t t1 = h + (ROR(e, 6) ^ ROR(e, 11) ^ ROR(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i];
        uint32_t t2 = (ROR(a, 2) ^ ROR(a, 13) ^ ROR(a, 22)) + ((a & b) ^ (a & c) ^ (b & c));
        h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
    }
    s->h[0] += a; s->h[1] += b; s->h[2] += c; s->h[3] += d; s->h[4] += e; s->h[5] += f; s->h[6] += g; s->h[7] += h;
}
static void sha_init(sha_t *s)
{
    static const uint32_t iv[8] = { 0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19 };
    memcpy(s->h, iv, sizeof(iv)); s->len = 0; s->n = 0;
}
static void sha_add(sha_t *s, const void *data, size_t len)
{
    const uint8_t *p = data;
    s->len += len;
    while (len--) { s->buf[s->n++] = *p++; if (s->n == 64) { sha_block(s, s->buf); s->n = 0; } }
}
static void sha_end(sha_t *s, uint8_t out[32])
{
    uint64_t bits = s->len * 8;
    uint8_t one = 0x80, zero = 0;
    sha_add(s, &one, 1);
    while (s->n != 56) sha_add(s, &zero, 1);
    uint8_t L[8];
    for (int i = 0; i < 8; i++) L[i] = (uint8_t)(bits >> (56 - 8 * i));
    sha_add(s, L, 8);
    for (int i = 0; i < 8; i++) { out[4*i] = s->h[i] >> 24; out[4*i+1] = s->h[i] >> 16; out[4*i+2] = s->h[i] >> 8; out[4*i+3] = s->h[i]; }
}
static void hmac256(const char *key, const char *msg, uint8_t out[32])
{
    uint8_t k[64] = { 0 }, ipad[64], opad[64], inner[32];
    size_t kl = strlen(key);
    if (kl > 64) { sha_t s; sha_init(&s); sha_add(&s, key, kl); sha_end(&s, k); } else memcpy(k, key, kl);
    for (int i = 0; i < 64; i++) { ipad[i] = k[i] ^ 0x36; opad[i] = k[i] ^ 0x5c; }
    sha_t s;
    sha_init(&s); sha_add(&s, ipad, 64); sha_add(&s, msg, strlen(msg)); sha_end(&s, inner);
    sha_init(&s); sha_add(&s, opad, 64); sha_add(&s, inner, 32); sha_end(&s, out);
}
static size_t b64url(const uint8_t *in, size_t n, char *out)
{
    static const char T[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    size_t o = 0;
    for (size_t i = 0; i < n; i += 3) {
        uint32_t v = (uint32_t)in[i] << 16 | (i + 1 < n ? (uint32_t)in[i+1] << 8 : 0) | (i + 2 < n ? in[i+2] : 0);
        out[o++] = T[(v >> 18) & 63]; out[o++] = T[(v >> 12) & 63];
        if (i + 1 < n) out[o++] = T[(v >> 6) & 63];
        if (i + 2 < n) out[o++] = T[v & 63];
    }
    out[o] = 0;
    return o;
}
static void make_jwt(const char *sn, const char *start, char *out, size_t cap)
{
    char head[64], body[96], payload[80], msg[200];
    const char *h = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    b64url((const uint8_t *)h, strlen(h), head);
    snprintf(payload, sizeof(payload), "{\"SN\":\"%s\"}", sn);
    b64url((const uint8_t *)payload, strlen(payload), body);
    snprintf(msg, sizeof(msg), "%s.%s", head, body);
    uint8_t sig[32]; char s64[48];
    hmac256(start, msg, sig);
    b64url(sig, 32, s64);
    size_t lm = strlen(msg), ls = strlen(s64);
    if (lm + 1 + ls + 1 > cap) { if (cap) out[0] = 0; return; }
    memcpy(out, msg, lm); out[lm] = '.'; memcpy(out + lm + 1, s64, ls + 1);
}

// ---------------------------------------------------------------- HTTP

// Anfrage senden, Antwort (Körper) nach resp; liefert HTTP-Status oder -1 (err gesetzt)
static int http_req(const char *host, int port, const char *method, const char *path, const char *auth,
                    const char *body, char *resp, size_t cap, char **out_body, char *err, size_t errlen)
{
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_port = htons(port) };
    if (inet_pton(AF_INET, host, &a.sin_addr) != 1) {
        struct addrinfo hints = { .ai_family = AF_INET, .ai_socktype = SOCK_STREAM }, *res = NULL;
        if (getaddrinfo(host, NULL, &hints, &res) != 0 || !res) { snprintf(err, errlen, "Adresse %s unbekannt", host); return -1; }
        a.sin_addr = ((struct sockaddr_in *)res->ai_addr)->sin_addr;
        freeaddrinfo(res);
    }
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) { snprintf(err, errlen, "kein Socket frei"); return -1; }
    int fl = fcntl(fd, F_GETFL, 0);
    fcntl(fd, F_SETFL, fl | O_NONBLOCK);
    int r = connect(fd, (struct sockaddr *)&a, sizeof(a));
    if (r < 0 && errno == EINPROGRESS) {
        fd_set wf; FD_ZERO(&wf); FD_SET(fd, &wf);
        struct timeval tv = { 2, 0 };
        int so = 0; socklen_t sl = sizeof(so);
        if (select(fd + 1, NULL, &wf, NULL, &tv) <= 0 ||
            getsockopt(fd, SOL_SOCKET, SO_ERROR, &so, &sl) != 0 || so != 0) r = -1;
        else r = 0;
    }
    if (r < 0) { close(fd); snprintf(err, errlen, "nicht erreichbar"); return -1; }
    fcntl(fd, F_SETFL, fl);
    struct timeval tv = { strcmp(method, "POST") ? 4 : 15, 0 };
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    char req[640];
    int bl = body ? (int)strlen(body) : 0;
    int n = snprintf(req, sizeof(req),
        "%s %s HTTP/1.0\r\nHost: %s:%d\r\nip: %s\r\nport: " NODE_PORT "\r\nprotocol: http\r\n"
        "Accept: application/json\r\nConnection: close\r\n", method, path, host, port, host);
    if (auth && n < (int)sizeof(req)) n += snprintf(req + n, sizeof(req) - n, "Authorization: %s\r\n", auth);
    if (body && n < (int)sizeof(req)) n += snprintf(req + n, sizeof(req) - n, "Content-Type: application/json\r\nContent-Length: %d\r\n", bl);
    if (n < (int)sizeof(req)) n += snprintf(req + n, sizeof(req) - n, "\r\n");
    if (n >= (int)sizeof(req) || send(fd, req, n, 0) != n || (body && send(fd, body, bl, 0) != bl)) {
        close(fd); snprintf(err, errlen, "Senden fehlgeschlagen"); return -1;
    }
    size_t got = 0;
    while (got < cap - 1) {
        int k = recv(fd, resp + got, cap - 1 - got, 0);
        if (k <= 0) break;
        got += k;
    }
    close(fd);
    resp[got] = 0;
    char *b = strstr(resp, "\r\n\r\n");
    if (!b || strncmp(resp, "HTTP/", 5)) { snprintf(err, errlen, got ? "unlesbare Antwort" : "keine Antwort"); return -1; }
    *out_body = b + 4;
    const char *sp = strchr(resp, ' ');
    return sp ? atoi(sp + 1) : 0;
}

// Kopf der Antwort {"code":…,"message":…} prüfen; 0 = ok, sonst code (err gesetzt)
static int api_code(const char *body, char *err, size_t errlen)
{
    // nur die ersten Felder ansehen (die Liste kann lang sein)
    const char *c = strstr(body, "\"code\"");
    if (!c) { snprintf(err, errlen, "unerwartete Antwort"); return -2; }
    c = strchr(c, ':');
    int code = c ? atoi(c + 1) : -2;
    if (code == 0 || code == 200) return 0;
    const char *m = strstr(body, "\"message\"");
    char msg[80] = "";
    if (m && (m = strchr(m, ':')) && (m = strchr(m, '"'))) {
        m++;
        size_t i = 0;
        while (*m && *m != '"' && i + 1 < sizeof(msg)) msg[i++] = *m++;
        msg[i] = 0;
    }
    const char *mm = msg; while (*mm == ':' || *mm == ' ') mm++;
    snprintf(err, errlen, "Gerät meldet: %s (%d)", *mm ? mm : "Fehler", code);
    return code;
}

// Aufruf mit Schlüssel; bei ungültigem Schlüssel einmal neu holen
static char *s_resp;
static int authed(const char *host, int port, const char *method, const char *path, const char *body,
                  char **out, char *err, size_t errlen)
{
    for (int attempt = 0; attempt < 2; attempt++) {
        if (!s_token[0] || strcmp(s_token_host, host)) {
            char *b;
            int st = http_req(host, port, "GET", "/unico/v1/node/open-detail", NULL, NULL, s_resp, RESP_CAP, &b, err, errlen);
            if (st < 0) return -1;
            if (st == 404) { snprintf(err, errlen, "keine Novastar-Schnittstelle (Adresse/Port prüfen)"); return -1; }
            if (api_code(b, err, errlen)) return -1;
            jtok_t t[24];
            int nt = json_parse(b, strlen(b), t, 24);
            int d = nt > 0 ? json_obj_get(b, t, 0, "data") : -1;
            char sn[48] = "", start[32] = "";
            if (d >= 0) {
                json_str(b, t, json_obj_get(b, t, d, "sn"), sn, sizeof(sn));
                json_str(b, t, json_obj_get(b, t, d, "startTime"), start, sizeof(start));
                if (!start[0]) {                               // falls als Zahl geliefert
                    const char *p; int l;
                    int i = json_obj_get(b, t, d, "startTime");
                    if (i >= 0) { json_raw(b, t, i, &p, &l); snprintf(start, sizeof(start), "%.*s", l, p); }
                }
            }
            if (!sn[0] || !start[0]) { snprintf(err, errlen, "Gerät nennt keine Seriennummer"); return -1; }
            make_jwt(sn, start, s_token, sizeof(s_token));
            snprintf(s_token_host, sizeof(s_token_host), "%s", host);
        }
        int st = http_req(host, port, method, path, s_token, body, s_resp, RESP_CAP, out, err, errlen);
        if (st < 0) return -1;
        if (st == 404) { snprintf(err, errlen, "Schnittstelle nicht gefunden (%s)", path); return -1; }
        int code = api_code(*out, err, errlen);
        if (code == 0) return 0;
        if (code == -2) return -1;
        s_token[0] = 0;                                         // Schlüssel neu holen, noch einmal
    }
    return -1;
}

// ---------------------------------------------------------------- Presets lesen

// Ende des JSON-Werts ab p (Objekt/Array/String), NULL wenn unvollständig
static const char *skip_value(const char *p)
{
    if (*p == '"') {
        for (p++; *p; p++) { if (*p == '\\' && p[1]) p++; else if (*p == '"') return p + 1; }
        return NULL;
    }
    int depth = 0;
    for (; *p; p++) {
        if (*p == '"') { p = skip_value(p); if (!p) return NULL; p--; continue; }
        if (*p == '{' || *p == '[') depth++;
        else if (*p == '}' || *p == ']') { if (--depth == 0) return p + 1; }
    }
    return NULL;
}

static void add_wall(const char *g)
{
    if (!g[0]) return;
    for (int i = 0; i < s_wall_n; i++) if (!strcmp(s_wall[i], g)) return;
    if (s_wall_n < WALL_MAX) snprintf(s_wall[s_wall_n++], sizeof(s_wall[0]), "%s", g);
}

static int read_presets(const char *body, nova_preset_t *out, int *total)
{
    s_wall_n = 0;
    const char *l = strstr(body, "\"list\"");
    if (!l || !(l = strchr(l, '['))) return -1;
    jtok_t *t = malloc(sizeof(jtok_t) * TOK_CAP);
    if (!t) return -1;
    int n = 0, all = 0;
    const char *p = l + 1;
    nova_preset_t tmp;
    while (1) {
        while (*p == ' ' || *p == ',' || *p == '\n' || *p == '\r' || *p == '\t') p++;
        if (*p != '{') break;
        const char *e = skip_value(p);
        if (!e) break;                                 // abgeschnitten
        all++;
        int nt = json_parse(p, e - p, t, TOK_CAP);
        if (nt > 0 && t[0].type == JT_OBJECT) {
            memset(&tmp, 0, sizeof(tmp));
            json_str(p, t, json_obj_get(p, t, 0, "guid"), tmp.guid, sizeof(tmp.guid));
            json_str(p, t, json_obj_get(p, t, 0, "name"), tmp.name, sizeof(tmp.name));
            tmp.serial = (int)json_int(p, t, json_obj_get(p, t, 0, "serial"), 0);
            tmp.active = (json_int(p, t, json_obj_get(p, t, 0, "currentRegion"), 0) & 2) != 0;
            int se = json_obj_get(p, t, 0, "switchEffect");
            if (se >= 0) {
                tmp.eff_type = (int)json_int(p, t, json_obj_get(p, t, se, "type"), 0);
                tmp.eff_time = (int)json_int(p, t, json_obj_get(p, t, se, "time"), 0);
            }
            if (!tmp.name[0]) snprintf(tmp.name, sizeof(tmp.name), "Preset %d", tmp.serial);
            int scr = json_obj_get(p, t, 0, "screens");
            if (scr >= 0 && t[scr].type == JT_ARRAY) {
                for (int k = 0; k < t[scr].size; k++) {
                    int el = json_arr_get(t, scr, k);
                    char g[40] = "";
                    if (el >= 0) json_str(p, t, json_obj_get(p, t, el, "guid"), g, sizeof(g));
                    add_wall(g);
                }
            }
            if (tmp.guid[0]) {
                // nach serial sortiert einfügen, max. NOVA_MAX behalten
                int pos = n;
                while (pos > 0 && out[pos - 1].serial > tmp.serial) pos--;
                if (pos < NOVA_MAX) {
                    int last = n < NOVA_MAX ? n : NOVA_MAX - 1;
                    for (int i = last; i > pos; i--) out[i] = out[i - 1];
                    out[pos] = tmp;
                    if (n < NOVA_MAX) n++;
                }
            }
        }
        p = e;
    }
    free(t);
    *total = all;
    return n;
}

// ---------------------------------------------------------------- Task

static void set_state(bool reachable, const char *fmt, const char *arg)
{
    lock();
    s_st.reachable = reachable;
    snprintf(s_st.state, sizeof(s_st.state), fmt, arg);
    if (!reachable) for (int i = 0; i < s_st.count; i++) s_st.p[i].active = false;
    if (!reachable) s_st.black = -1;
    unlock();
}

// Nächstes "key": im Text ab s (vor limit, falls gesetzt); liefert Zeiger hinter dem Doppelpunkt
static const char *keypos(const char *s, const char *key, const char *limit)
{
    char pat[32];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    for (const char *p = strstr(s, pat); p && (!limit || p < limit); p = strstr(p + 1, pat)) {
        const char *q = p + strlen(pat);
        while (*q == ' ' || *q == '\t' || *q == '\r' || *q == '\n') q++;
        if (*q != ':') continue;
        q++;
        while (*q == ' ' || *q == '\t' || *q == '\r' || *q == '\n') q++;
        return q;
    }
    return NULL;
}

// Bildschirmliste: ist die LED-Wand schwarz (FTB)? 1/0, -1 unbekannt
static int read_black(const char *host, int port)
{
    char err[120], *b;
    if (authed(host, port, "GET", "/unico/v1/screen/list-detail", NULL, &b, err, sizeof(err)) < 0) return -1;
    int seen = 0, on = 0, tmax = 0;
    const char *p = keypos(b, "screenIdObj", NULL);
    while (p) {
        const char *next = keypos(p, "screenIdObj", NULL);
        const char *ty = keypos(p, "type", next);
        int type = ty ? atoi(ty) : 0;
        char g[40] = "";
        const char *gp = keypos(p, "guid", next);
        if (gp && *gp == '"' && gp - p < 120) {
            gp++;
            size_t i = 0;
            while (gp[i] && gp[i] != '"' && i + 1 < sizeof(g)) { g[i] = gp[i]; i++; }
            g[i] = 0;
        }
        bool wall = false;
        if (s_wall_n) { for (int i = 0; i < s_wall_n; i++) if (!strcmp(s_wall[i], g)) wall = true; }
        else wall = type != 8 && type != 0;                     // ohne Presets: alles außer Monitorausgang
        const char *f = keypos(p, "ftb", next);
        if (wall && f && *f == '{') {
            const char *fe = strchr(f, '}');
            const char *en = keypos(f, "enable", fe), *tm = keypos(f, "time", fe);
            seen++;
            if (en && atoi(en) == 1) on++;
            if (tm && atoi(tm) > tmax) tmax = atoi(tm);
            if (!s_wall_n && g[0]) add_wall(g);
        }
        p = next;
    }
    if (!seen) return -1;
    s_ftb_time = tmax;
    return on ? 1 : 0;
}

static void refresh(const char *host, int port)
{
    char err[120], *b;
    if (authed(host, port, "GET", "/unico/v1/preset", NULL, &b, err, sizeof(err)) < 0) {
        set_state(false, "%s", err);
        return;
    }
    nova_preset_t list[NOVA_MAX];
    int total = 0;
    int n = read_presets(b, list, &total);
    if (n < 0) { set_state(false, "%s", "Preset-Liste unlesbar"); return; }
    int black = read_black(host, port);
    lock();
    s_st.black = black;
    memcpy(s_st.p, list, sizeof(list));
    s_st.count = n;
    s_st.total = total;
    s_st.reachable = true;
    s_st.ever = true;
    const char *act = NULL;
    for (int i = 0; i < n; i++) if (list[i].active) act = list[i].name;
    if (black == 1) snprintf(s_st.state, sizeof(s_st.state), "LED-Wand ist SCHWARZ%s%.60s", act ? " – Preset: " : "", act ? act : "");
    else if (n == 0) snprintf(s_st.state, sizeof(s_st.state), "verbunden – keine Presets gespeichert");
    else if (act) snprintf(s_st.state, sizeof(s_st.state), "aktiv: %s", act);
    else snprintf(s_st.state, sizeof(s_st.state), "verbunden – kein Preset aktiv");
    unlock();
}

static void do_apply(const char *host, int port, int idx)
{
    nova_preset_t p;
    lock();
    bool ok = idx >= 0 && idx < s_st.count;
    if (ok) p = s_st.p[idx];
    unlock();
    char err[120] = "", *b, body[360];
    bool good = false;
    if (ok) {
        snprintf(body, sizeof(body),
            "{\"auxiliary\":{\"keyFrame\":{\"enable\":1},\"switchEffect\":{\"type\":%d,\"time\":%d},\"swapEnable\":1,"
            "\"effect\":{\"enable\":1}},\"serial\":%d,\"targetRegion\":2,\"presetId\":\"%s\"}",
            p.eff_type, p.eff_time, p.serial, p.guid);
        good = authed(host, port, "POST", "/unico/v1/preset/apply", body, &b, err, sizeof(err)) == 0;
        ESP_LOGI(TAG, "Preset „%s“ laden: %s", p.name, good ? "ok" : err);
    }
    lock();
    s_st.loading = -1;
    s_st.result = good ? 1 : -1;
    s_st.result_idx = idx;
    s_result_t = esp_timer_get_time();
    if (!good) snprintf(s_st.state, sizeof(s_st.state), "„%.24s“ nicht geladen: %.72s", ok ? p.name : "?", ok ? err : "ungültig");
    unlock();
    if (good) { vTaskDelay(pdMS_TO_TICKS(300)); refresh(host, port); }
}

static void do_black(const char *host, int port, int want)
{
    char err[120] = "", *b, body[300], ftb[48], guids[180] = "";
    size_t gl = 0;
    for (int i = 0; i < s_wall_n && gl + 45 < sizeof(guids); i++)
        gl += snprintf(guids + gl, sizeof(guids) - gl, "%s\"%s\"", i ? "," : "", s_wall[i]);
    snprintf(ftb, sizeof(ftb), "{\"enable\":%d,\"time\":%d}", want, s_ftb_time);
    snprintf(body, sizeof(body), "{\"screenGuidList\":[%s],\"ftb\":%s}", guids, ftb);
    bool good = false;
    if (!s_wall_n) snprintf(err, sizeof(err), "kein Bildschirm der LED-Wand gefunden");
    else {
        // 1) wie die Weboberfläche (ucenter), 2) direkt am Bildschirm
        const char *meth[2] = { "POST", "PUT" };
        const char *path[2] = { "/unico/v1/ucenter/screen/ftb", "/unico/v1/screen/ftb" };
        for (int k = 0; k < 2 && !good; k++) {
            char e2[120];
            if (authed(host, port, meth[k], path[k], body, &b, e2, sizeof(e2)) == 0) {
                vTaskDelay(pdMS_TO_TICKS(400));
                int now = read_black(host, port);
                if (now == want) good = true;
                else snprintf(err, sizeof(err), "VX400 hat nicht umgeschaltet");
            } else if (!err[0] || !strstr(e2, "nicht gefunden")) {
                snprintf(err, sizeof(err), "%s", strstr(e2, "nicht gefunden") ? "VX400 nimmt den Befehl „Schwarz“ nicht an" : e2);
            }
        }
    }
    ESP_LOGI(TAG, "LED-Wand %s: %s", want ? "schwarz" : "hell", good ? "ok" : err);
    lock();
    s_st.black_busy = false;
    s_st.black_result = good ? 1 : -1;
    s_black_t = esp_timer_get_time();
    snprintf(s_st.black_err, sizeof(s_st.black_err), "%.99s", good ? "" : err);
    unlock();
    refresh(host, port);
}

static void nova_task(void *arg)
{
    int64_t next = 0;
    while (1) {
        char url[128], host[64];
        int port;
        bool en;
        lock();
        en = s_enabled;
        snprintf(url, sizeof(url), "%s", s_url);
        unlock();
        parse_url(url, host, sizeof(host), &port);
        lock();
        snprintf(s_st.host, sizeof(s_st.host), "%s", host);
        s_st.port = port;
        unlock();

        int req = s_apply_req;
        int breq = s_black_req;
        if (en && host[0] && breq >= 0) {
            s_black_req = -1;
            if (!s_resp) s_resp = malloc(RESP_CAP);
            if (s_resp) do_black(host, port, breq);
            else { lock(); s_st.black_busy = false; unlock(); }
            next = esp_timer_get_time() / 1000 + POLL_MS;
        } else if (en && host[0] && req >= 0) {
            s_apply_req = -1;
            if (!s_resp) s_resp = malloc(RESP_CAP);
            if (s_resp) do_apply(host, port, req);
            else { lock(); s_st.loading = -1; unlock(); }
            next = esp_timer_get_time() / 1000 + POLL_MS;
        } else if (en && host[0] && esp_timer_get_time() / 1000 >= next) {
            if (!s_resp) s_resp = malloc(RESP_CAP);
            if (s_resp) refresh(host, port);
            else set_state(false, "%s", "zu wenig Speicher");
            next = esp_timer_get_time() / 1000 + POLL_MS;
        }
        if (!en && s_resp) { free(s_resp); s_resp = NULL; }
        for (int i = 0; i < 20 && !s_wake; i++) vTaskDelay(pdMS_TO_TICKS(50));
        if (s_wake) { s_wake = false; next = 0; }
    }
}

void novastar_start(void)
{
    s_lock = xSemaphoreCreateMutex();
    s_st.loading = -1;
    s_st.black = -1;
    snprintf(s_st.state, sizeof(s_st.state), "verbinde …");
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READONLY, &h) == ESP_OK) {
        uint8_t on = 1;
        if (nvs_get_u8(h, "on", &on) == ESP_OK) s_enabled = on != 0;
        size_t l = sizeof(s_url);
        if (nvs_get_str(h, "url", s_url, &l) != ESP_OK) snprintf(s_url, sizeof(s_url), "%s", NOVA_DEFAULT_URL);
        nvs_close(h);
    }
    if (!s_enabled) snprintf(s_st.state, sizeof(s_st.state), "ausgeschaltet");
    xTaskCreate(nova_task, "nova", 6144, NULL, 3, NULL);
}
