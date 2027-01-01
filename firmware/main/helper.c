// PC-Helper-Client: kurze HTTP-GET-Anfragen an streamdeck-helper.exe / .ps1
//   GET /status?key=…  -> {"ok":true,"volume":45,"muted":false}
//   GET /mute|down|up|max?key=…  -> gleiche Antwort nach der Änderung
//   GET /scorein/start?min=20&key=…  -> {"ok":true,"started":true}   (nur streamdeck-helper.exe ab 2.0)
//   GET /scorein/status?key=…  -> {"ok":true,"scorein":{"busy":"starting"|"","last":"…","lastOk":true}}
//   GET /halltv/status|sprecher-off|sprecher-on?key=…  -> {"ok":true,"halltv":{"speaker":"on"|"off"|"unknown"}}
//                                                          (streamdeck-helper.exe ab 2.4)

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
#include "cora_server.h"
#include "json_lite.h"
#include "helper.h"

static const char *TAG = "helper";

#define NVS_NS        "helper"
#define POLL_MS       2000
#define QLEN          8

static SemaphoreHandle_t s_lock;
static char  s_key[64];
static int   s_port = HELPER_DEFAULT_PORT;
static char  s_ip[16];                 // zuletzt bekannte PC-IP
static bool  s_reachable;
static int   s_volume = -1;
static bool  s_muted;
static char  s_state[96] = "nicht eingerichtet";
static volatile bool s_cfg_changed;

static char  s_queue[QLEN][8];

// ScoreIn-Start (Tasten 25–28)
static scorein_phase_t s_si_phase = SI_IDLE;
static int     s_si_min;
static int64_t s_si_t0, s_si_t1, s_si_next;
static char    s_si_msg[160];
#define SI_POLL_MS    1000
#define SI_TIMEOUT_MS 150000
static int   s_qhead, s_qtail;

// Hallen-TV (eigener Task, weil der Helper dafür ins Internet fragt und das dauern kann)
static int   s_hall_speaker = -1;
static bool  s_hall_ok, s_hall_setup = true, s_hall_busy;
static volatile bool s_hall_req;
static char  s_hall_err[80];
static int   s_hall_tog[HALL_TOGGLES] = { -1, -1, -1, -1 };
static volatile int s_hall_press = -1;          // angefordert
static int   s_hall_press_busy = -1;            // läuft
static int   s_hall_res_idx = -1;
static bool  s_hall_res_ok;
static int64_t s_hall_res_t;
static char  s_hall_res_msg[80];

const hall_btn_t HALL_BTNS[HALL_BTN_COUNT] = {
    { "auto-off",        "Auto Off",  NULL,      false },
    { "auto-off-60",     "Auto Off",  "60 sek",  false },
    { "sprecher",        "Sprecher",  "Off",     false },
    { "musik",           "Musik",     "Off",     false },
    { "caches",          "Caches",    "löschen", true  },
    { "restart-videodj", "Restart",   "Videodj", true  },
    { "restart-desktop", "Restart",   "Desktop", true  },
    { "reboot",          "Reboot",    NULL,      true  },
    { "tv-on",           "TV",        "On",      false },
    { "tv-off",          "TV",        "Off",     false },
};
#define HALL_POLL_MS      5000
#define HALL_IDLE_POLL_MS 30000           // Helper ohne Hallen-TV: selten nachfragen

static void lock(void)   { xSemaphoreTake(s_lock, portMAX_DELAY); }
static void unlock(void) { xSemaphoreGive(s_lock); }

static bool valid_key(const char *k)
{
    size_t n = strlen(k);
    if (n == 0 || n >= sizeof(s_key)) return false;
    for (size_t i = 0; i < n; i++) {
        char c = k[i];
        if (!isalnum((unsigned char)c) && c != '-' && c != '_' && c != '.') return false;
    }
    return true;
}

bool helper_set_config(const char *key, int port, char *err, size_t errlen)
{
    if (key[0] && !valid_key(key)) {
        snprintf(err, errlen, "Schlüssel: nur Buchstaben, Ziffern, - _ . (max. 63 Zeichen)");
        return false;
    }
    if (port <= 0 || port > 65535) { snprintf(err, errlen, "Port ungültig"); return false; }
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
        if (key[0]) nvs_set_str(h, "key", key); else nvs_erase_key(h, "key");
        nvs_set_u16(h, "port", (uint16_t)port);
        nvs_commit(h);
        nvs_close(h);
    }
    lock();
    snprintf(s_key, sizeof(s_key), "%s", key);
    s_port = port;
    unlock();
    s_cfg_changed = true;
    return true;
}

static bool http_get_t(const char *ip, int port, const char *key, const char *cmd,
                       char *resp, size_t resplen, char **body, char *err, size_t errlen, int tmo_s);

bool helper_request(const char *cmd, char *resp, size_t resplen, char **body, char *err, size_t errlen, int tmo_s)
{
    char ip[16], key[64];
    int port;
    lock();
    snprintf(ip, sizeof(ip), "%s", s_ip);
    snprintf(key, sizeof(key), "%s", s_key);
    port = s_port;
    unlock();
    if (!key[0]) { snprintf(err, errlen, "PC-Helper nicht eingerichtet (Schlüssel fehlt)"); return false; }
    if (!ip[0]) { snprintf(err, errlen, "PC-IP noch unbekannt (ScoreIn verbinden)"); return false; }
    return http_get_t(ip, port, key, cmd, resp, resplen, body, err, errlen, tmo_s);
}

void helper_get_config(char *key, size_t keylen, int *port)
{
    lock();
    snprintf(key, keylen, "%s", s_key);
    *port = s_port;
    unlock();
}

void helper_cmd(const char *cmd)
{
    lock();
    int next = (s_qtail + 1) % QLEN;
    if (next != s_qhead) {                    // voll -> verwerfen
        snprintf(s_queue[s_qtail], sizeof(s_queue[0]), "%s", cmd);
        s_qtail = next;
    }
    unlock();
}

void helper_get_status(helper_status_t *o)
{
    memset(o, 0, sizeof(*o));
    lock();
    o->configured = s_key[0] != 0;
    o->ip_known = s_ip[0] != 0;
    snprintf(o->ip, sizeof(o->ip), "%s", s_ip);
    o->port = s_port;
    o->reachable = s_reachable;
    o->volume = s_volume;
    o->muted = s_muted;
    snprintf(o->state, sizeof(o->state), "%s", s_state);
    unlock();
}

static void set_result(bool ok, int vol, bool muted, const char *state)
{
    lock();
    if (ok) { s_volume = vol; s_muted = muted; }
    s_reachable = ok;
    snprintf(s_state, sizeof(s_state), "%s", state);
    unlock();
}

// Eine HTTP-GET-Anfrage an den Helper; liefert den JSON-Text der Antwort in body
static bool http_get_t(const char *ip, int port, const char *key, const char *cmd,
                       char *resp, size_t resplen, char **body, char *err, size_t errlen, int tmo_s)
{
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_port = htons(port) };
    if (inet_pton(AF_INET, ip, &a.sin_addr) != 1) { snprintf(err, errlen, "PC-IP ungültig"); return false; }
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) { snprintf(err, errlen, "kein Socket frei"); return false; }
    int fl = fcntl(fd, F_GETFL, 0);
    fcntl(fd, F_SETFL, fl | O_NONBLOCK);
    int r = connect(fd, (struct sockaddr *)&a, sizeof(a));
    if (r < 0 && errno == EINPROGRESS) {
        fd_set wf; FD_ZERO(&wf); FD_SET(fd, &wf);
        struct timeval tv = { 1, 500000 };
        int so = 0; socklen_t sl = sizeof(so);
        if (select(fd + 1, NULL, &wf, NULL, &tv) <= 0 ||
            getsockopt(fd, SOL_SOCKET, SO_ERROR, &so, &sl) != 0 || so != 0) r = -1;
        else r = 0;
    }
    if (r < 0) {
        close(fd);
        snprintf(err, errlen, "Helper auf %s:%d nicht erreichbar", ip, port);
        return false;
    }
    fcntl(fd, F_SETFL, fl);
    struct timeval tv = { tmo_s, 0 };
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    char req[200];
    int n = snprintf(req, sizeof(req), "GET /%s%skey=%s HTTP/1.0\r\nHost: %s\r\n\r\n",
                     cmd, strchr(cmd, '?') ? "&" : "?", key, ip);
    if (n >= (int)sizeof(req) || send(fd, req, n, 0) != n) {
        close(fd);
        snprintf(err, errlen, "Senden fehlgeschlagen");
        return false;
    }
    int got = 0;
    while (got < (int)resplen - 1) {
        int k = recv(fd, resp + got, resplen - 1 - got, 0);
        if (k <= 0) break;
        got += k;
    }
    close(fd);
    resp[got] = 0;
    char *b = strstr(resp, "\r\n\r\n");
    if (!b) { snprintf(err, errlen, "keine Antwort vom Helper"); return false; }
    *body = b + 4;
    return true;
}

static bool http_get(const char *ip, int port, const char *key, const char *cmd,
                     char *resp, size_t resplen, char **body, char *err, size_t errlen)
{
    return http_get_t(ip, port, key, cmd, resp, resplen, body, err, errlen, 2);
}

// ok-Feld prüfen; bei Fehler den Text des Helpers in err
static bool body_ok(const char *body, jtok_t *t, int nt, char *err, size_t errlen)
{
    if (nt < 1 || t[0].type != JT_OBJECT) { snprintf(err, errlen, "Antwort unlesbar"); return false; }
    if (json_int(body, t, json_obj_get(body, t, 0, "ok"), 0) != 1) {
        char e[100];
        json_str(body, t, json_obj_get(body, t, 0, "error"), e, sizeof(e));
        snprintf(err, errlen, "Helper: %s", e[0] ? e : "Fehler");
        return false;
    }
    return true;
}

// Lautstärke-Befehl; liefert true und füllt vol/muted bei Erfolg
static bool http_cmd(const char *ip, int port, const char *key, const char *cmd,
                     int *vol, bool *muted, char *err, size_t errlen)
{
    char resp[768], *body;
    if (!http_get(ip, port, key, cmd, resp, sizeof(resp), &body, err, errlen)) return false;
    jtok_t t[24];
    int nt = json_parse(body, strlen(body), t, 24);
    if (!body_ok(body, t, nt, err, errlen)) return false;
    *vol = (int)json_int(body, t, json_obj_get(body, t, 0, "volume"), -1);
    *muted = json_int(body, t, json_obj_get(body, t, 0, "muted"), 0) == 1;
    return true;
}

// ---------- ScoreIn-Start ----------

void helper_scorein_start(int minutes)
{
    lock();
    if (s_si_phase != SI_SENDING && s_si_phase != SI_RUNNING) {
        s_si_phase = SI_SENDING;
        s_si_min = minutes;
        s_si_t0 = esp_timer_get_time() / 1000;
        s_si_next = 0;
        snprintf(s_si_msg, sizeof(s_si_msg), "wird gesendet …");
    }
    unlock();
}

void helper_get_scorein(helper_scorein_t *o)
{
    int64_t now = esp_timer_get_time() / 1000;
    lock();
    o->phase = s_si_phase;
    o->minutes = s_si_min;
    o->elapsed_s = s_si_phase == SI_IDLE ? 0 : (int)((now - s_si_t0) / 1000);
    o->age_s = (s_si_phase == SI_DONE || s_si_phase == SI_ERROR) ? (int)((now - s_si_t1) / 1000) : 0;
    snprintf(o->msg, sizeof(o->msg), "%s", s_si_msg);
    unlock();
}

static void si_finish(scorein_phase_t ph, const char *msg)
{
    lock();
    s_si_phase = ph;
    s_si_t1 = esp_timer_get_time() / 1000;
    snprintf(s_si_msg, sizeof(s_si_msg), "%s", msg);
    unlock();
    if (ph == SI_DONE) ESP_LOGI(TAG, "ScoreIn: %s", msg);
    else               ESP_LOGW(TAG, "ScoreIn: %s", msg);
}

// ein Schritt des ScoreIn-Starts (Auftrag senden bzw. Fortschritt abfragen)
static void si_step(const char *ip, int port, const char *key)
{
    int64_t now = esp_timer_get_time() / 1000;
    lock();
    scorein_phase_t ph = s_si_phase;
    int min = s_si_min;
    int64_t t0 = s_si_t0, next = s_si_next;
    unlock();
    if (ph != SI_SENDING && ph != SI_RUNNING) return;
    if (now < next) return;
    lock();
    s_si_next = now + SI_POLL_MS;
    unlock();

    static char resp[1536];
    char *body, err[120];
    jtok_t t[40];
    if (ph == SI_SENDING) {
        char cmd[32];
        snprintf(cmd, sizeof(cmd), "scorein/start?min=%d", min);
        if (!http_get(ip, port, key, cmd, resp, sizeof(resp), &body, err, sizeof(err))) {
            si_finish(SI_ERROR, err);
            return;
        }
        int nt = json_parse(body, strlen(body), t, 40);
        if (!body_ok(body, t, nt, err, sizeof(err))) {
            if (strstr(err, "unbekannt")) snprintf(err, sizeof(err), "streamdeck-helper.exe ab Version 2.0 nötig");
            si_finish(SI_ERROR, err);
            return;
        }
        lock();
        s_si_phase = SI_RUNNING;
        snprintf(s_si_msg, sizeof(s_si_msg), "ScoreIn wird gestartet …");
        s_si_next = now + 2000;
        unlock();
        ESP_LOGI(TAG, "ScoreIn-Start 2 x %d Min angefordert", min);
        return;
    }
    // SI_RUNNING: Fortschritt beim Helper abfragen
    if (now - t0 > SI_TIMEOUT_MS) { si_finish(SI_ERROR, "keine Rückmeldung vom Helper (Zeitüberschreitung)"); return; }
    if (!http_get(ip, port, key, "scorein/status", resp, sizeof(resp), &body, err, sizeof(err))) return;  // nochmal
    int nt = json_parse(body, strlen(body), t, 40);
    if (!body_ok(body, t, nt, err, sizeof(err))) return;
    int si = json_obj_get(body, t, 0, "scorein");
    if (si < 0) return;
    char busy[16], last[160];
    json_str(body, t, json_obj_get(body, t, si, "busy"), busy, sizeof(busy));
    if (busy[0]) return;                       // noch beschäftigt
    json_str(body, t, json_obj_get(body, t, si, "last"), last, sizeof(last));
    bool ok = json_int(body, t, json_obj_get(body, t, si, "lastOk"), 0) == 1;
    si_finish(ok ? SI_DONE : SI_ERROR, last[0] ? last : (ok ? "gestartet" : "fehlgeschlagen"));
}

// PC-IP dauerhaft merken (für den ScoreIn-Start, bevor ScoreIn läuft)
static void save_ip(const char *ip)
{
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_str(h, "ip", ip);
        nvs_commit(h);
        nvs_close(h);
    }
}

static void helper_task(void *arg)
{
    int64_t last_poll = 0;
    while (1) {
        vTaskDelay(pdMS_TO_TICKS(50));

        // PC-IP aus der ScoreIn-Verbindung übernehmen (letzte bekannte bleibt)
        cora_status_t d;
        cora_server_get_status(&d);
        if (d.primary_connected && d.primary_ip[0]) {
            lock();
            bool changed = strcmp(s_ip, d.primary_ip) != 0;
            if (changed) {
                snprintf(s_ip, sizeof(s_ip), "%s", d.primary_ip);
                last_poll = 0;
            }
            unlock();
            if (changed) save_ip(d.primary_ip);
        }

        char key[64], ip[16], cmd[8] = "";
        int port;
        lock();
        snprintf(key, sizeof(key), "%s", s_key);
        snprintf(ip, sizeof(ip), "%s", s_ip);
        port = s_port;
        if (s_qhead != s_qtail) {
            snprintf(cmd, sizeof(cmd), "%s", s_queue[s_qhead]);
            s_qhead = (s_qhead + 1) % QLEN;
        }
        unlock();

        if (!key[0]) {
            set_result(false, 0, false, "nicht eingerichtet – Schlüssel im Webinterface eintragen");
            if (s_si_phase == SI_SENDING) si_finish(SI_ERROR, "PC-Lautstärke/Helper nicht eingerichtet");
            continue;
        }
        if (!ip[0]) {
            set_result(false, 0, false, "PC-IP unbekannt – ScoreIn muss einmal mit dem Dock verbunden sein");
            if (s_si_phase == SI_SENDING) si_finish(SI_ERROR, "PC-IP unbekannt – ScoreIn muss einmal mit dem Dock verbunden gewesen sein");
            continue;
        }
        si_step(ip, port, key);
        int64_t now = esp_timer_get_time() / 1000;
        if (s_cfg_changed) { s_cfg_changed = false; last_poll = 0; }
        if (!cmd[0]) {
            if (now - last_poll < POLL_MS) continue;
            strcpy(cmd, "status");
        }
        last_poll = now;

        int vol = 0;
        bool muted = false;
        char err[80];
        if (http_cmd(ip, port, key, cmd, &vol, &muted, err, sizeof(err))) {
            char st[96];
            snprintf(st, sizeof(st), "verbunden mit %s:%d", ip, port);
            set_result(true, vol, muted, st);
            if (strcmp(cmd, "status") != 0) ESP_LOGI(TAG, "%s -> %d %%%s", cmd, vol, muted ? " (stumm)" : "");
        } else {
            set_result(false, 0, false, err);
            if (strcmp(cmd, "status") != 0) ESP_LOGW(TAG, "%s fehlgeschlagen: %s", cmd, err);
        }
    }
}

// ---------- Hallen-TV ----------

void helper_get_hall(helper_hall_t *o)
{
    memset(o, 0, sizeof(*o));
    lock();
    o->setup = s_hall_setup;
    o->ok = s_hall_ok;
    o->busy = s_hall_busy || s_hall_req;
    o->speaker = s_hall_speaker;
    snprintf(o->err, sizeof(o->err), "%s", s_hall_err);
    for (int i = 0; i < HALL_TOGGLES; i++) o->tog[i] = s_hall_tog[i];
    o->press_idx = s_hall_press_busy >= 0 ? s_hall_press_busy : s_hall_press;
    o->res_idx = s_hall_res_idx;
    o->res_ok = s_hall_res_ok;
    o->res_age_s = s_hall_res_idx >= 0 ? (int)((esp_timer_get_time() / 1000 - s_hall_res_t) / 1000) : 0;
    snprintf(o->res_msg, sizeof(o->res_msg), "%s", s_hall_res_msg);
    unlock();
}

void helper_hall_press(int idx)
{
    if (idx < 0 || idx >= HALL_BTN_COUNT) return;
    lock();
    if (s_hall_press < 0 && s_hall_press_busy < 0 && !s_hall_busy) s_hall_press = idx;
    unlock();
}

void helper_hall_toggle(void)
{
    lock();
    if (s_hall_ok && s_hall_speaker >= 0 && !s_hall_busy) s_hall_req = true;
    unlock();
}

// Anfrage an /halltv/…; Zustand übernehmen
static bool hall_query(const char *ip, int port, const char *key, const char *cmd, int tmo_s)
{
    static char resp[1024];
    char *body, err[80];
    jtok_t t[48];
    bool ok = http_get_t(ip, port, key, cmd, resp, sizeof(resp), &body, err, sizeof(err), tmo_s);
    int sp = -1, tog[HALL_TOGGLES] = { -1, -1, -1, -1 };
    bool setup = true;
    if (ok) {
        int nt = json_parse(body, strlen(body), t, 48);
        ok = body_ok(body, t, nt, err, sizeof(err));
        if (ok) {
            int h = json_obj_get(body, t, 0, "halltv");
            char s[12] = "";
            if (h >= 0) json_str(body, t, json_obj_get(body, t, h, "speaker"), s, sizeof(s));
            sp = strcmp(s, "on") == 0 ? 1 : strcmp(s, "off") == 0 ? 0 : -1;
            int tg = h >= 0 ? json_obj_get(body, t, h, "toggles") : -1;
            for (int i = 0; tg >= 0 && i < HALL_TOGGLES; i++) {
                char v[12] = "";
                json_str(body, t, json_obj_get(body, t, tg, HALL_BTNS[i].id), v, sizeof(v));
                tog[i] = strcmp(v, "on") == 0 ? 1 : strcmp(v, "off") == 0 ? 0 : -1;
            }
            if (tg < 0) tog[2] = sp;     // Helper 2.4: nur der Sprecher
        } else if (strstr(err, "nicht eingerichtet") || strstr(err, "unbekannter Befehl")) {
            setup = false;               // Helper ohne Hallen-TV oder älter als 2.4
        }
    }
    lock();
    s_hall_ok = ok;
    s_hall_setup = setup;
    if (ok) { s_hall_speaker = sp; s_hall_err[0] = 0; }
    else    { s_hall_speaker = -1; snprintf(s_hall_err, sizeof(s_hall_err), "%s", err); }
    for (int i = 0; i < HALL_TOGGLES; i++) s_hall_tog[i] = ok ? tog[i] : -1;
    unlock();
    return ok;
}

static void hall_task(void *arg)
{
    int64_t last = 0;
    while (1) {
        vTaskDelay(pdMS_TO_TICKS(100));
        char key[64], ip[16];
        int port, sp;
        bool setup, req;
        int press;
        lock();
        snprintf(key, sizeof(key), "%s", s_key);
        snprintf(ip, sizeof(ip), "%s", s_ip);
        port = s_port;
        sp = s_hall_speaker;
        setup = s_hall_setup;
        req = s_hall_req;
        press = s_hall_press;
        unlock();
        if (!key[0] || !ip[0]) continue;
        int64_t now = esp_timer_get_time() / 1000;
        if (press >= 0) {
            char cmd[64];
            snprintf(cmd, sizeof(cmd), "halltv/press?id=%s%s", HALL_BTNS[press].id,
                     HALL_BTNS[press].confirm ? "&confirm=1" : "");
            lock();
            s_hall_press_busy = press;
            s_hall_press = -1;
            unlock();
            ESP_LOGI(TAG, "Hallen-TV: %s", cmd);
            bool ok = hall_query(ip, port, key, cmd, 15);
            lock();
            s_hall_press_busy = -1;
            s_hall_res_idx = press;
            s_hall_res_ok = ok;
            s_hall_res_t = esp_timer_get_time() / 1000;
            snprintf(s_hall_res_msg, sizeof(s_hall_res_msg), "%s", ok ? "" : s_hall_err);
            if (!ok && strstr(s_hall_err, "unbekannter Befehl"))
                snprintf(s_hall_res_msg, sizeof(s_hall_res_msg), "Helper 2.5 nötig");
            unlock();
            last = now;
            continue;
        }
        if (req) {
            const char *cmd = sp == 0 ? "halltv/sprecher-on" : "halltv/sprecher-off";
            lock();
            s_hall_busy = true;
            s_hall_req = false;
            unlock();
            ESP_LOGI(TAG, "Hallen-TV: %s", cmd);
            hall_query(ip, port, key, cmd, 15);
            lock();
            s_hall_busy = false;
            unlock();
            last = now;
            continue;
        }
        if (now - last < (setup ? HALL_POLL_MS : HALL_IDLE_POLL_MS) && last) continue;
        last = now;
        hall_query(ip, port, key, "halltv/status", 9);
    }
}

void helper_start(void)
{
    s_lock = xSemaphoreCreateMutex();
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READONLY, &h) == ESP_OK) {
        size_t l = sizeof(s_key);
        if (nvs_get_str(h, "key", s_key, &l) != ESP_OK) s_key[0] = 0;
        uint16_t p;
        if (nvs_get_u16(h, "port", &p) == ESP_OK && p) s_port = p;
        l = sizeof(s_ip);
        if (nvs_get_str(h, "ip", s_ip, &l) != ESP_OK) s_ip[0] = 0;
        nvs_close(h);
    }
    xTaskCreate(helper_task, "helper", 5120, NULL, 3, NULL);
    xTaskCreate(hall_task, "hall", 4096, NULL, 2, NULL);
}
