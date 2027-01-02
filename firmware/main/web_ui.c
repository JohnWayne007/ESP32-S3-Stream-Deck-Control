// Webinterface (Port 80)
//   GET  /             Oberfläche (index.html)
//   GET  /api/status   Status als JSON
//   GET  /api/scan     WLAN-Netzwerke suchen
//   POST /api/wifi     WLAN hinzufügen (ssid, pass, host) und verbinden
//   POST /api/forget   ssid=<name>: dieses WLAN löschen; all=1: alle + Neustart
//   POST /api/detach   Verbindung zu ScoreIn trennen
//   POST /api/reboot   Neustart
//   POST /api/ota      Firmware-Update (siehe ota.c)
//   GET  /api/helper   PC-Helper: Status und Einstellungen
//   POST /api/helper   key=<Schlüssel>&port=<Port> speichern
//   POST /api/usbfast  on=1|0: schneller Bildaufbau (Bulk-OUT), verbindet das Deck neu
//   POST /api/scorein  min=15|20|25|30: ScoreIn über streamdeck-helper.exe (ab 2.0) mit Spiel starten
//   POST /api/usbpipe  on=1|0: überlappende USB-Übertragung (bis zu 3 Pakete gleichzeitig)
//   POST /api/backkey  on=1|0: Taste 32 fünf Sekunden -> Statusanzeige
//   POST /api/volume   cmd=mute|down|up|max an den PC-Helper
//   GET  /helper.ps1   Helper-Skript (mit eingetragenem Schlüssel) herunterladen
//   GET  /api/backup   alle Einstellungen als JSON-Datei
//   POST /api/restore  Sicherung einspielen (JSON im Body), danach Neustart
//   *                  Captive-Portal-Umleitung auf /

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <ctype.h>
#include <stdarg.h>
#include "esp_log.h"
#include "esp_http_server.h"
#include "esp_timer.h"
#include "esp_system.h"
#include "esp_wifi.h"
#include "lwip/sockets.h"
#include "sdkconfig.h"
#include "wifi_mgr.h"
#include "deck_backend.h"
#include "cora_server.h"
#include "deck_ui.h"
#include "web_ui.h"
#include "ota.h"
#include "backup.h"
#include "helper.h"
#include "novastar.h"
#include "esp_random.h"
#include "esp_clk_tree.h"

static const char *TAG = "web";

extern const char index_html_start[] asm("_binary_index_html_start");
extern const char index_html_end[]   asm("_binary_index_html_end");
extern const char helper_ps1_start[] asm("_binary_streamdeck_helper_ps1_start");
extern const char helper_ps1_end[]   asm("_binary_streamdeck_helper_ps1_end");

// --- Helfer ----------------------------------------------------------------

// JSON-String inkl. Anführungszeichen anhängen
static size_t json_str(char *dst, size_t cap, const char *s)
{
    size_t j = 0;
    if (cap < 3) return 0;
    dst[j++] = '"';
    for (; s && *s && j + 7 < cap; s++) {
        unsigned char c = (unsigned char)*s;
        if (c == '"' || c == '\\') { dst[j++] = '\\'; dst[j++] = c; }
        else if (c < 0x20)         { j += snprintf(dst + j, cap - j, "\\u%04x", c); }
        else                       { dst[j++] = c; }
    }
    dst[j++] = '"';
    dst[j] = 0;
    return j;
}

typedef struct { char *buf; size_t cap; size_t len; } jb_t;

static void jb_raw(jb_t *b, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static void jb_raw(jb_t *b, const char *fmt, ...)
{
    if (b->len >= b->cap) return;
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(b->buf + b->len, b->cap - b->len, fmt, ap);
    va_end(ap);
    if (n > 0) b->len += n;
    if (b->len > b->cap) b->len = b->cap;
}

static void jb_kstr(jb_t *b, const char *key, const char *val)
{
    jb_raw(b, "\"%s\":", key);
    if (b->len < b->cap) b->len += json_str(b->buf + b->len, b->cap - b->len, val);
}

static void url_decode(char *s)
{
    char *o = s;
    for (; *s; s++) {
        if (*s == '+') {
            *o++ = ' ';
        } else if (*s == '%' && isxdigit((unsigned char)s[1]) && isxdigit((unsigned char)s[2])) {
            char hex[3] = { s[1], s[2], 0 };
            *o++ = (char)strtol(hex, NULL, 16);
            s += 2;
        } else {
            *o++ = *s;
        }
    }
    *o = 0;
}

static bool form_get(const char *body, const char *key, char *out, size_t outlen)
{
    if (httpd_query_key_value(body, key, out, outlen) != ESP_OK) {
        out[0] = 0;
        return false;
    }
    url_decode(out);
    return true;
}

static int read_body(httpd_req_t *r, char *buf, size_t cap)
{
    if (r->content_len >= cap) return -1;
    size_t got = 0;
    while (got < r->content_len) {
        int n = httpd_req_recv(r, buf + got, r->content_len - got);
        if (n <= 0) return -1;
        got += n;
    }
    buf[got] = 0;
    return got;
}

static esp_err_t send_json(httpd_req_t *r, const char *json)
{
    httpd_resp_set_type(r, "application/json");
    httpd_resp_set_hdr(r, "Cache-Control", "no-store");
    return httpd_resp_sendstr(r, json);
}

static esp_err_t send_err(httpd_req_t *r, const char *msg)
{
    char buf[160];
    jb_t b = { buf, sizeof(buf), 0 };
    jb_raw(&b, "{\"ok\":false,");
    jb_kstr(&b, "error", msg);
    jb_raw(&b, "}");
    httpd_resp_set_status(r, "400 Bad Request");
    return send_json(r, buf);
}

static const char *speed_name(uint8_t s)
{
    switch (s) {
    case 1: return "Low-Speed (1,5 Mbit/s)";
    case 2: return "Full-Speed (12 Mbit/s)";
    case 3: return "High-Speed (480 Mbit/s)";
    default: return "";
    }
}

// --- Handler ---------------------------------------------------------------

static esp_err_t h_index(httpd_req_t *r)
{
    httpd_resp_set_type(r, "text/html; charset=utf-8");
    httpd_resp_set_hdr(r, "Cache-Control", "no-store");
    return httpd_resp_send(r, index_html_start, index_html_end - index_html_start - 1);
}

static esp_err_t h_status(httpd_req_t *r)
{
    wifi_status_t w;
    deck_usb_info_t u;
    cora_status_t d;
    wifi_mgr_get_status(&w);
    deck_usb_get_info(&u);
    cora_server_get_status(&d);

    char *buf = malloc(2048);
    if (!buf) return httpd_resp_send_500(r);
    jb_t b = { buf, 2048, 0 };
    char tmp[16];

    jb_raw(&b, "{\"wifi\":{");
    jb_raw(&b, "\"configured\":%s,\"connected\":%s,\"ap_active\":%s,",
           w.has_credentials ? "true" : "false",
           w.sta_connected ? "true" : "false",
           w.ap_active ? "true" : "false");
    jb_kstr(&b, "ssid", w.sta_ssid);     jb_raw(&b, ",");
    jb_kstr(&b, "ip", w.sta_ip);         jb_raw(&b, ",");
    jb_raw(&b, "\"rssi\":%d,", w.sta_rssi);
    jb_kstr(&b, "ap_ssid", w.ap_ssid);   jb_raw(&b, ",");
    jb_kstr(&b, "ap_ip", w.ap_ip);       jb_raw(&b, ",");
    jb_kstr(&b, "hostname", w.hostname);
    jb_raw(&b, ",\"max_saved\":%d,\"saved\":[", WIFI_MAX_NETS);
    {
        char ssids[WIFI_MAX_NETS][33];
        int active = -1;
        int n = wifi_mgr_list(ssids, WIFI_MAX_NETS, &active);
        for (int i = 0; i < n; i++) {
            if (i) jb_raw(&b, ",");
            jb_raw(&b, "{");
            jb_kstr(&b, "ssid", ssids[i]);
            jb_raw(&b, ",\"active\":%s}", i == active ? "true" : "false");
        }
    }
    jb_raw(&b, "]},\"usb\":{");

    jb_raw(&b, "\"connected\":%s", u.ready ? "true" : "false");
    if (u.ready) {
        const char *model = deck_usb_model_name(u.vid, u.pid);
        jb_raw(&b, ",\"elgato\":%s,", u.vid == 0x0FD9 ? "true" : "false");
        snprintf(tmp, sizeof(tmp), "%04x", u.vid); jb_kstr(&b, "vid", tmp); jb_raw(&b, ",");
        snprintf(tmp, sizeof(tmp), "%04x", u.pid); jb_kstr(&b, "pid", tmp); jb_raw(&b, ",");
        snprintf(tmp, sizeof(tmp), "%x.%02x", u.bcd_device >> 8, u.bcd_device & 0xFF);
        jb_kstr(&b, "version", tmp);              jb_raw(&b, ",");
        jb_kstr(&b, "model", model ? model : (u.product[0] ? u.product : "Unbekanntes Gerät"));
        jb_raw(&b, ",");
        jb_kstr(&b, "manufacturer", u.manufacturer); jb_raw(&b, ",");
        jb_kstr(&b, "product", u.product);           jb_raw(&b, ",");
        jb_kstr(&b, "serial", u.serial);             jb_raw(&b, ",");
        jb_kstr(&b, "speed", speed_name(u.speed));
        jb_raw(&b, ",\"workaround\":%s,\"out_mode\":%u", u.workaround ? "true" : "false", u.out_mode);
    }
    jb_raw(&b, ",\"fast\":%s", u.bulk_pref ? "true" : "false");
    {
        deck_usb_stats_t ss;
        deck_usb_get_stats(&ss);
        jb_raw(&b, ",\"pipe\":%s,\"stats\":{\"images\":%lu,\"kb\":%lu,\"keys\":%u,\"ms\":%lu,"
               "\"usb_ms\":%lu,\"last_kb\":%lu,\"kbs\":%lu,\"depth\":%u}",
               ss.pipe_pref ? "true" : "false", (unsigned long)ss.images, (unsigned long)ss.kbytes,
               ss.last_keys, (unsigned long)ss.last_ms, (unsigned long)ss.last_usb_ms,
               (unsigned long)ss.last_kb, (unsigned long)ss.usb_kbs, ss.depth);
    }
    jb_raw(&b, "},\"dock\":{\"port\":%u,\"primary\":%s,\"attached\":%s,",
           d.port, d.primary_connected ? "true" : "false", d.secondary_connected ? "true" : "false");
    jb_kstr(&b, "primary_ip", d.primary_ip); jb_raw(&b, ",");
    jb_kstr(&b, "client", d.secondary_ip);
    jb_raw(&b, ",\"messages\":%lu,\"errors\":%lu,\"handed_over\":%s,", (unsigned long)d.messages,
           (unsigned long)u.usb_errors, deck_ui_handed_over() ? "true" : "false");
    jb_kstr(&b, "deck_state", deck_ui_state_text());
    jb_raw(&b, ",\"back_key\":%s", deck_ui_get_back_key() ? "true" : "false");
    jb_raw(&b, "},");

    ota_info_t oi;
    ota_get_info(&oi);
    jb_raw(&b, "\"system\":{\"uptime\":%lld,\"heap\":%lu,\"pending_verify\":%s,",
           (long long)(esp_timer_get_time() / 1000000), (unsigned long)esp_get_free_heap_size(),
           oi.pending_verify ? "true" : "false");
    jb_kstr(&b, "version", oi.version);       jb_raw(&b, ",");
    jb_kstr(&b, "build", oi.build_date);      jb_raw(&b, ",");
    jb_kstr(&b, "build_time", oi.build_time); jb_raw(&b, ",");
    jb_kstr(&b, "idf", oi.idf_version);       jb_raw(&b, ",");
    jb_kstr(&b, "partition", oi.partition);
    uint32_t cpu_hz = 0;
    esp_clk_tree_src_get_freq_hz(SOC_MOD_CLK_CPU, ESP_CLK_TREE_SRC_FREQ_PRECISION_CACHED, &cpu_hz);
#if defined(CONFIG_COMPILER_OPTIMIZATION_PERF)
    const char *opt = "Leistung (-O2)";
#elif defined(CONFIG_COMPILER_OPTIMIZATION_SIZE)
    const char *opt = "Größe (-Os)";
#elif defined(CONFIG_COMPILER_OPTIMIZATION_NONE)
    const char *opt = "keine (-O0)";
#else
    const char *opt = "Debug (-Og)";
#endif
    jb_raw(&b, ",\"cpu_mhz\":%lu,", (unsigned long)(cpu_hz / 1000000));
    jb_kstr(&b, "opt", opt);
    jb_raw(&b, "}}");

    esp_err_t err = send_json(r, buf);
    free(buf);
    return err;
}

static int cmp_rssi(const void *a, const void *b)
{
    return ((const wifi_ap_record_t *)b)->rssi - ((const wifi_ap_record_t *)a)->rssi;
}

static esp_err_t h_scan(httpd_req_t *r)
{
    const int MAXN = 24;
    wifi_ap_record_t *recs = calloc(MAXN, sizeof(wifi_ap_record_t));
    char *buf = malloc(3072);
    if (!recs || !buf) { free(recs); free(buf); return httpd_resp_send_500(r); }

    int n = wifi_mgr_scan(recs, MAXN);
    if (n < 0) {
        free(recs); free(buf);
        return send_err(r, "Suche fehlgeschlagen, bitte erneut versuchen");
    }
    qsort(recs, n, sizeof(wifi_ap_record_t), cmp_rssi);

    jb_t b = { buf, 3072, 0 };
    jb_raw(&b, "{\"ok\":true,\"networks\":[");
    int out = 0;
    for (int i = 0; i < n; i++) {
        const char *ssid = (const char *)recs[i].ssid;
        if (!ssid[0]) continue;
        bool dup = false;   // gleiche SSID (mehrere Access Points) nur einmal, stärkster zuerst
        for (int k = 0; k < i; k++) {
            if (strcmp(ssid, (const char *)recs[k].ssid) == 0) { dup = true; break; }
        }
        if (dup) continue;
        if (out++) jb_raw(&b, ",");
        jb_raw(&b, "{");
        jb_kstr(&b, "ssid", ssid);
        jb_raw(&b, ",\"rssi\":%d,\"channel\":%d,\"secure\":%s}",
               recs[i].rssi, recs[i].primary,
               recs[i].authmode == WIFI_AUTH_OPEN ? "false" : "true");
    }
    jb_raw(&b, "]}");
    esp_err_t err = send_json(r, buf);
    free(recs);
    free(buf);
    return err;
}

static bool valid_hostname(const char *h)
{
    size_t n = strlen(h);
    if (n == 0 || n > 32 || h[0] == '-' || h[n - 1] == '-') return false;
    for (size_t i = 0; i < n; i++) {
        if (!isalnum((unsigned char)h[i]) && h[i] != '-') return false;
    }
    return true;
}

static esp_err_t h_wifi(httpd_req_t *r)
{
    char body[768];
    if (read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage zu groß");

    char ssid[100], pass[200], host[100];
    form_get(body, "ssid", ssid, sizeof(ssid));
    form_get(body, "pass", pass, sizeof(pass));
    form_get(body, "host", host, sizeof(host));

    size_t sl = strlen(ssid), pl = strlen(pass);
    if (sl == 0 || sl > 32)            return send_err(r, "SSID fehlt oder ist zu lang (max. 32 Zeichen)");
    if (pl > 0 && (pl < 8 || pl > 64)) return send_err(r, "Passwort muss 8 bis 64 Zeichen haben (oder leer bei offenem WLAN)");
    if (host[0] && !valid_hostname(host)) return send_err(r, "Hostname: nur Buchstaben, Ziffern und '-' (max. 32)");

    wifi_add_result_t res = wifi_mgr_add(ssid, pass, host);
    if (!res.ok) return send_err(r, "Maximal 8 WLANs speicherbar – bitte zuerst eines löschen");

    send_json(r, res.restart ? "{\"ok\":true,\"restart\":true}" : "{\"ok\":true,\"restart\":false}");
    if (res.restart) wifi_mgr_restart_later(1500);
    return ESP_OK;
}

// Body "ssid=<name>": nur dieses WLAN löschen; "all=1": alle löschen + Neustart
static esp_err_t h_forget(httpd_req_t *r)
{
    char body[256] = { 0 };
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    char ssid[100], all[4];
    form_get(body, "ssid", ssid, sizeof(ssid));
    form_get(body, "all", all, sizeof(all));

    if (all[0] == '1') {
        wifi_mgr_forget();
        send_json(r, "{\"ok\":true,\"restart\":true}");
        wifi_mgr_restart_later(1500);
        return ESP_OK;
    }
    if (!ssid[0]) return send_err(r, "Kein WLAN angegeben");
    if (!wifi_mgr_remove(ssid)) return send_err(r, "WLAN nicht gefunden");
    return send_json(r, "{\"ok\":true,\"restart\":false}");
}

static esp_err_t h_detach(httpd_req_t *r)
{
    cora_server_disconnect_all();
    return send_json(r, "{\"ok\":true}");
}

// Body "on=1": Stream Deck an ScoreIn übergeben, "on=0": Statusanzeige zurückholen
static esp_err_t h_handover(httpd_req_t *r)
{
    char body[32] = { 0 }, on[4];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "on", on, sizeof(on));
    if (on[0] == '0') deck_ui_request_release();
    else deck_ui_request_start();
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_backup(httpd_req_t *r)
{
    ota_info_t oi;
    ota_get_info(&oi);
    size_t len = 0;
    char *js = backup_export(oi.version, &len);
    if (!js) return httpd_resp_send_500(r);
    char cd[96];
    snprintf(cd, sizeof(cd), "attachment; filename=\"streamdeck-dock-einstellungen-%s.json\"", oi.version);
    httpd_resp_set_type(r, "application/json");
    httpd_resp_set_hdr(r, "Cache-Control", "no-store");
    httpd_resp_set_hdr(r, "Content-Disposition", cd);
    esp_err_t err = httpd_resp_send(r, js, len);
    free(js);
    return err;
}

static esp_err_t h_restore(httpd_req_t *r)
{
    if (r->content_len == 0 || r->content_len > 16384) return send_err(r, "Datei fehlt oder ist zu groß");
    char *body = malloc(r->content_len + 1);
    if (!body) return httpd_resp_send_500(r);
    if (read_body(r, body, r->content_len + 1) < 0) { free(body); return send_err(r, "Übertragung fehlgeschlagen"); }
    char err[96];
    bool ok = backup_import(body, r->content_len, err, sizeof(err));
    free(body);
    if (!ok) return send_err(r, err);
    send_json(r, "{\"ok\":true,\"restart\":true}");
    wifi_mgr_restart_later(1500);
    return ESP_OK;
}

static esp_err_t h_helper_get(httpd_req_t *r)
{
    helper_status_t h;
    helper_get_status(&h);
    char key[64];
    int port;
    helper_get_config(key, sizeof(key), &port);
    char buf[900];
    jb_t b = { buf, sizeof(buf), 0 };
    jb_raw(&b, "{\"configured\":%s,\"ip_known\":%s,\"reachable\":%s,\"volume\":%d,\"muted\":%s,\"port\":%d,",
           h.configured ? "true" : "false", h.ip_known ? "true" : "false", h.reachable ? "true" : "false",
           h.volume, h.muted ? "true" : "false", port);
    jb_kstr(&b, "ip", h.ip);       jb_raw(&b, ",");
    jb_kstr(&b, "key", key);       jb_raw(&b, ",");
    jb_kstr(&b, "state", h.state);
    helper_scorein_t si;
    helper_get_scorein(&si);
    static const char *ph[] = { "idle", "sending", "running", "done", "error" };
    jb_raw(&b, ",\"scorein\":{\"phase\":\"%s\",\"min\":%d,\"elapsed\":%d,\"age\":%d,",
           ph[si.phase], si.minutes, si.elapsed_s, si.age_s);
    jb_kstr(&b, "msg", si.msg);
    jb_raw(&b, "}}");
    return send_json(r, buf);
}

// POST /api/scorein  min=15|20|25|30 – ScoreIn über den Windows-Helper mit dem Spiel starten
static esp_err_t h_scorein(httpd_req_t *r)
{
    char body[32] = { 0 }, v[8];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "min", v, sizeof(v));
    int m = atoi(v);
    if (m < 1 || m > 45) return send_err(r, "Spielzeit ungültig");
    helper_scorein_start(m);
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_helper_set(httpd_req_t *r)
{
    char body[256], key[100], port[12], err[96];
    if (read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage zu groß");
    form_get(body, "key", key, sizeof(key));
    form_get(body, "port", port, sizeof(port));
    int p = port[0] ? atoi(port) : HELPER_DEFAULT_PORT;
    if (!helper_set_config(key, p, err, sizeof(err))) return send_err(r, err);
    return send_json(r, "{\"ok\":true}");
}

// GET /api/novastar – LED-Wand: Einstellungen, Zustand und Presets (Namen vom VX400)
static esp_err_t h_nova_get(httpd_req_t *r)
{
    nova_status_t n;
    novastar_get(&n);
    bool en; char url[128];
    novastar_get_config(&en, url, sizeof(url));
    char buf[1800];
    jb_t b = { buf, sizeof(buf), 0 };
    jb_raw(&b, "{\"enabled\":%s,\"reachable\":%s,\"ever\":%s,\"total\":%d,\"loading\":%d,\"result\":%d,\"resultIdx\":%d,\"resultAge\":%d,\"port\":%d,",
           en ? "true" : "false", n.reachable ? "true" : "false", n.ever ? "true" : "false", n.total,
           n.loading, n.result, n.result_idx, n.result_age_s, n.port);
    jb_kstr(&b, "url", url);     jb_raw(&b, ",");
    jb_kstr(&b, "host", n.host); jb_raw(&b, ",");
    jb_kstr(&b, "state", n.state);
    jb_raw(&b, ",\"black\":%d,\"blackBusy\":%s,\"blackResult\":%d,\"blackAge\":%d,",
           n.black, n.black_busy ? "true" : "false", n.black_result, n.black_age_s);
    jb_kstr(&b, "blackErr", n.black_err);
    jb_raw(&b, ",\"autoAvail\":%s,\"autoMin\":%d,", n.auto_avail ? "true" : "false", n.auto_min);
    jb_kstr(&b, "mode", n.mode);
    jb_raw(&b, ",\"presets\":[");
    for (int i = 0; i < n.count; i++) {
        jb_raw(&b, "%s{\"active\":%s,\"serial\":%d,", i ? "," : "", n.p[i].active ? "true" : "false", n.p[i].serial);
        jb_kstr(&b, "name", n.p[i].name);
        jb_raw(&b, "}");
    }
    jb_raw(&b, "]}");
    return send_json(r, buf);
}

// POST /api/novastar  on=1|0&url=… – Einstellungen speichern
static esp_err_t h_nova_set(httpd_req_t *r)
{
    char body[320], on[4], url[200], err[120];
    if (read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage zu groß");
    form_get(body, "on", on, sizeof(on));
    form_get(body, "url", url, sizeof(url));
    if (!novastar_set_config(on[0] == '1', url, err, sizeof(err))) return send_err(r, err);
    return send_json(r, "{\"ok\":true}");
}

// POST /api/novastar/apply  i=<Index> – Preset laden
static esp_err_t h_nova_apply(httpd_req_t *r)
{
    char body[32] = { 0 }, v[8];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "i", v, sizeof(v));
    if (!v[0] || !novastar_apply(atoi(v))) return send_err(r, "LED-Wand nicht bereit (nicht erreichbar oder lädt gerade)");
    return send_json(r, "{\"ok\":true}");
}

// POST /api/novastar/black – LED-Wand schwarz bzw. wieder hell (FTB)
static esp_err_t h_nova_black(httpd_req_t *r)
{
    char body[16];
    if (r->content_len > 0) read_body(r, body, sizeof(body));
    if (!novastar_black_toggle()) return send_err(r, "LED-Wand nicht bereit (nicht erreichbar oder schaltet gerade)");
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_usbfast(httpd_req_t *r)
{
    char body[32] = { 0 }, on[4];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "on", on, sizeof(on));
    deck_usb_set_fast(on[0] == '1');
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_usbpipe(httpd_req_t *r)
{
    char body[32] = { 0 }, on[4];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "on", on, sizeof(on));
    deck_usb_set_pipelining(on[0] == '1');
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_backkey(httpd_req_t *r)
{
    char body[32] = { 0 }, on[4];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "on", on, sizeof(on));
    deck_ui_set_back_key(on[0] == '1');
    return send_json(r, "{\"ok\":true}");
}

static esp_err_t h_volume(httpd_req_t *r)
{
    char body[64] = { 0 }, cmd[12];
    if (r->content_len > 0 && read_body(r, body, sizeof(body)) < 0) return send_err(r, "Anfrage ungültig");
    form_get(body, "cmd", cmd, sizeof(cmd));
    if (strcmp(cmd, "mute") && strcmp(cmd, "down") && strcmp(cmd, "up") && strcmp(cmd, "max"))
        return send_err(r, "Unbekannter Befehl");
    helper_cmd(cmd);
    return send_json(r, "{\"ok\":true}");
}

// Helper-Skript ausliefern: Schlüssel, Port, ESP-IP und Firmware-Version eintragen.
// Ist noch kein Schlüssel gesetzt, wird ein zufälliger erzeugt und gespeichert.
static esp_err_t h_helper_ps1(httpd_req_t *r)
{
    char key[64], port_s[8], err[96];
    int port;
    helper_get_config(key, sizeof(key), &port);
    if (!key[0]) {
        for (int i = 0; i < 16; i++) key[i] = "abcdefghjkmnpqrstuvwxyz23456789"[esp_random() % 31];
        key[16] = 0;
        if (!helper_set_config(key, port, err, sizeof(err))) return send_err(r, err);
    }
    snprintf(port_s, sizeof(port_s), "%d", port);
    wifi_status_t w;
    wifi_mgr_get_status(&w);
    ota_info_t oi;
    ota_get_info(&oi);
    const struct { const char *ph; const char *val; } rep[] = {
        { "@@KEY@@", key }, { "@@PORT@@", port_s }, { "@@ESP_IP@@", w.sta_ip }, { "@@FW@@", oi.version },
    };

    const char *s = helper_ps1_start;
    size_t total = helper_ps1_end - helper_ps1_start - 1;  // ohne abschließende 0
    const char *end = s + total;
    httpd_resp_set_type(r, "application/octet-stream");
    httpd_resp_set_hdr(r, "Content-Disposition", "attachment; filename=\"streamdeck-helper.ps1\"");
    httpd_resp_set_hdr(r, "Cache-Control", "no-store");
    while (s < end) {
        const char *next = strstr(s, "@@");
        if (!next || next >= end) { httpd_resp_send_chunk(r, s, end - s); break; }
        httpd_resp_send_chunk(r, s, next - s);
        bool done = false;
        for (size_t i = 0; i < sizeof(rep) / sizeof(rep[0]); i++) {
            size_t l = strlen(rep[i].ph);
            if (strncmp(next, rep[i].ph, l) == 0) {
                httpd_resp_send_chunk(r, rep[i].val, strlen(rep[i].val));
                s = next + l;
                done = true;
                break;
            }
        }
        if (!done) { httpd_resp_send_chunk(r, "@@", 2); s = next + 2; }
    }
    return httpd_resp_send_chunk(r, NULL, 0);
}

static esp_err_t h_reboot(httpd_req_t *r)
{
    send_json(r, "{\"ok\":true,\"restart\":true}");
    wifi_mgr_restart_later(1000);
    return ESP_OK;
}

// Alles Unbekannte (z.B. Captive-Portal-Erkennung von Android/iOS/Windows)
// auf die Startseite umleiten
static esp_err_t h_redirect(httpd_req_t *r)
{
    const char *loc = "/";
    int fd = httpd_req_to_sockfd(r);
    struct sockaddr_in6 peer;
    socklen_t pl = sizeof(peer);
    if (getpeername(fd, (struct sockaddr *)&peer, &pl) == 0) {
        uint32_t ip = 0;
        if (peer.sin6_family == AF_INET) {
            ip = ntohl(((struct sockaddr_in *)&peer)->sin_addr.s_addr);
        } else if (peer.sin6_family == AF_INET6) {
            const uint8_t *a6 = peer.sin6_addr.s6_addr;  // IPv4-mapped ::ffff:a.b.c.d
            ip = ((uint32_t)a6[12] << 24) | (a6[13] << 16) | (a6[14] << 8) | a6[15];
        }
        if ((ip & 0xFFFFFF00) == 0xC0A80400) loc = "http://192.168.4.1/";
    }
    httpd_resp_set_status(r, "302 Found");
    httpd_resp_set_hdr(r, "Location", loc);
    return httpd_resp_send(r, NULL, 0);
}

// ---------------------------------------------------------------------------

void web_ui_start(void)
{
    httpd_config_t cfg = HTTPD_DEFAULT_CONFIG();
    cfg.max_uri_handlers = 30;
    cfg.uri_match_fn = httpd_uri_match_wildcard;
    cfg.lru_purge_enable = true;
    cfg.stack_size = 8192;
    cfg.core_id = 1;
    cfg.recv_wait_timeout = 15;   // Firmware-Upload

    httpd_handle_t srv = NULL;
    if (httpd_start(&srv, &cfg) != ESP_OK) {
        ESP_LOGE(TAG, "Webserver konnte nicht starten");
        return;
    }

    const httpd_uri_t uris[] = {
        { .uri = "/",            .method = HTTP_GET,  .handler = h_index  },
        { .uri = "/api/status",  .method = HTTP_GET,  .handler = h_status },
        { .uri = "/api/scan",    .method = HTTP_GET,  .handler = h_scan   },
        { .uri = "/api/wifi",    .method = HTTP_POST, .handler = h_wifi   },
        { .uri = "/api/forget",  .method = HTTP_POST, .handler = h_forget },
        { .uri = "/api/detach",  .method = HTTP_POST, .handler = h_detach },
        { .uri = "/api/reboot",  .method = HTTP_POST, .handler = h_reboot },
        { .uri = "/api/handover", .method = HTTP_POST, .handler = h_handover },
        { .uri = "/api/helper",  .method = HTTP_GET,  .handler = h_helper_get },
        { .uri = "/api/helper",  .method = HTTP_POST, .handler = h_helper_set },
        { .uri = "/api/backkey", .method = HTTP_POST, .handler = h_backkey },
        { .uri = "/api/usbfast", .method = HTTP_POST, .handler = h_usbfast },
        { .uri = "/api/usbpipe", .method = HTTP_POST, .handler = h_usbpipe },
        { .uri = "/api/scorein", .method = HTTP_POST, .handler = h_scorein },
        { .uri = "/api/volume",  .method = HTTP_POST, .handler = h_volume },
        { .uri = "/api/novastar", .method = HTTP_GET,  .handler = h_nova_get },
        { .uri = "/api/novastar", .method = HTTP_POST, .handler = h_nova_set },
        { .uri = "/api/novastar/apply", .method = HTTP_POST, .handler = h_nova_apply },
        { .uri = "/api/novastar/black", .method = HTTP_POST, .handler = h_nova_black },
        { .uri = "/helper.ps1",  .method = HTTP_GET,  .handler = h_helper_ps1 },
        { .uri = "/api/backup",  .method = HTTP_GET,  .handler = h_backup },
        { .uri = "/api/restore", .method = HTTP_POST, .handler = h_restore },
    };
    for (size_t i = 0; i < sizeof(uris) / sizeof(uris[0]); i++) {
        httpd_register_uri_handler(srv, &uris[i]);
    }
    ota_register(srv);
    // Captive-Portal-Umleitung zuletzt registrieren (Wildcard)
    const httpd_uri_t redir = { .uri = "/*", .method = HTTP_GET, .handler = h_redirect };
    httpd_register_uri_handler(srv, &redir);
    ESP_LOGI(TAG, "Webinterface läuft auf Port 80");
}
