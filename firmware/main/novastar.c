// LED-Wand (Novastar VX400) über den PC-Helper (ab 2.7) – der ESP spricht den VX400 nicht selbst an.
//
//   GET /nova/status           -> {"ok":true,"nova":{"configured","reachable","host","black",
//                                  "presets":[{"serial","guid","name","active"},…],"error"}}
//   GET /nova/preset?serial=N  -> Preset laden, Antwort wie /nova/status
//   GET /nova/black?on=1|0     -> Schwarz (FTB) an/aus, Antwort wie /nova/status
//   GET /nova/mode?set=next    -> ab Helper 3.1: Taste 24 An → Aus → Auto → An ("mode","autoAvail","autoMin")
//   GET /config                -> {"ok":true,"config":{"gameMin":25,"novaUrl":"…",…}}
//   GET /config/set?gameMin=N  -> eigene Spielzeit im Helper speichern (gilt auch für die Tablet-App)

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/semphr.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "nvs.h"
#include "json_lite.h"
#include "helper.h"
#include "novastar.h"

static const char *TAG = "nova";

#define NVS_NS        "nova"
#define POLL_MS       5000
#define RESP_CAP      (8 * 1024)
#define TOK_MAX       400

static SemaphoreHandle_t s_lock;
static bool  s_enabled = true;
static char  s_url[128];                      // Adresse laut Helper (nur Anzeige)
static nova_status_t s_st;                    // unter s_lock
static volatile int  s_apply_req = -1;        // angeforderter Index
static volatile int  s_black_req = -1;        // gewünschter Zustand 0/1, 2 = nächster Modus (Helper 3.1), -1 = nichts
static volatile int  s_gamemin_push = 0;      // zu sendende eigene Spielzeit
static volatile int  s_gamemin_remote = 0;    // eigene Spielzeit laut Helper
static int64_t s_black_t, s_result_t;
static volatile bool s_wake;
static char *s_resp;
static jtok_t s_tok[TOK_MAX];

static void lock(void)   { xSemaphoreTake(s_lock, portMAX_DELAY); }
static void unlock(void) { xSemaphoreGive(s_lock); }

// ---------------------------------------------------------------- öffentliche Aufrufe

bool novastar_set_config(bool enabled, const char *url, char *err, size_t errlen)
{
    (void)url; (void)err; (void)errlen;       // Adresse wird im PC-Helper eingestellt
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "on", enabled ? 1 : 0);
        nvs_erase_key(h, "url");
        nvs_commit(h);
        nvs_close(h);
    }
    lock();
    s_enabled = enabled;
    if (!enabled) snprintf(s_st.state, sizeof(s_st.state), "ausgeschaltet");
    unlock();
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
    if (ok) { s_st.black_busy = true; s_black_req = s_st.mode[0] ? 2 : (s_st.black == 1 ? 0 : 1); }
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

int cfg_gamemin_remote(void) { return s_gamemin_remote; }

void cfg_gamemin_push(int m)
{
    if (m < 1 || m > 99) return;
    s_gamemin_push = m;
    s_gamemin_remote = m;
    s_wake = true;
}

// ---------------------------------------------------------------- Antworten des Helpers

// Stand der LED-Wand aus der Antwort übernehmen; false = Antwort unbrauchbar (err gefüllt)
static bool take_nova(const char *body, char *err, size_t errlen)
{
    int nt = json_parse(body, strlen(body), s_tok, TOK_MAX);
    if (nt < 1 || s_tok[0].type != JT_OBJECT) { snprintf(err, errlen, "Antwort des Helpers unlesbar"); return false; }
    int nv = json_obj_get(body, s_tok, 0, "nova");
    char e[100] = "";
    json_str(body, s_tok, json_obj_get(body, s_tok, 0, "error"), e, sizeof(e));
    if (nv < 0) {
        snprintf(err, errlen, "%s", e[0] && strcmp(e, "unbekannter Befehl") ? e : "PC-Helper ab 2.7 nötig");
        return false;
    }
    if (!e[0]) json_str(body, s_tok, json_obj_get(body, s_tok, nv, "error"), e, sizeof(e));
    bool reach = json_int(body, s_tok, json_obj_get(body, s_tok, nv, "reachable"), 0) == 1;
    bool conf = json_int(body, s_tok, json_obj_get(body, s_tok, nv, "configured"), 0) == 1;
    int arr = json_obj_get(body, s_tok, nv, "presets");
    nova_preset_t p[NOVA_MAX];
    int n = 0, total = 0;
    if (arr >= 0 && s_tok[arr].type == JT_ARRAY) {
        total = s_tok[arr].size;
        for (int i = 0; i < total && n < NOVA_MAX; i++) {
            int o = json_arr_get(s_tok, arr, i);
            if (o < 0) break;
            memset(&p[n], 0, sizeof(p[n]));
            p[n].serial = (int)json_int(body, s_tok, json_obj_get(body, s_tok, o, "serial"), 0);
            json_str(body, s_tok, json_obj_get(body, s_tok, o, "guid"), p[n].guid, sizeof(p[n].guid));
            json_str(body, s_tok, json_obj_get(body, s_tok, o, "name"), p[n].name, sizeof(p[n].name));
            p[n].active = json_int(body, s_tok, json_obj_get(body, s_tok, o, "active"), 0) == 1;
            if (p[n].guid[0]) n++;
        }
    }
    lock();
    json_str(body, s_tok, json_obj_get(body, s_tok, nv, "host"), s_st.host, sizeof(s_st.host));
    s_st.port = 19999;
    s_st.reachable = reach;
    if (reach || n > 0) {
        memcpy(s_st.p, p, sizeof(p));
        s_st.count = n;
        s_st.total = total;
        s_st.ever = true;
    }
    s_st.black = reach ? (int)json_int(body, s_tok, json_obj_get(body, s_tok, nv, "black"), -1) : -1;
    s_st.mode[0] = 0;
    json_str(body, s_tok, json_obj_get(body, s_tok, nv, "mode"), s_st.mode, sizeof(s_st.mode));
    s_st.auto_avail = json_int(body, s_tok, json_obj_get(body, s_tok, nv, "autoAvail"), 0) == 1;
    s_st.auto_min = (int)json_int(body, s_tok, json_obj_get(body, s_tok, nv, "autoMin"), 0);
    if (reach) snprintf(s_st.state, sizeof(s_st.state), "verbunden über den PC-Helper");
    else if (!conf) snprintf(s_st.state, sizeof(s_st.state), "Adresse des VX400 im PC-Helper eintragen");
    else snprintf(s_st.state, sizeof(s_st.state), "nicht erreichbar%s%s", e[0] ? " – " : "", e);
    unlock();
    return true;
}

static void helper_down(const char *err)
{
    lock();
    s_st.reachable = false;
    s_st.black = -1;
    snprintf(s_st.state, sizeof(s_st.state), "%s", err);
    unlock();
}

static void take_config(const char *body)
{
    int nt = json_parse(body, strlen(body), s_tok, TOK_MAX);
    if (nt < 1) return;
    int cf = json_obj_get(body, s_tok, 0, "config");
    if (cf < 0) return;
    int m = (int)json_int(body, s_tok, json_obj_get(body, s_tok, cf, "gameMin"), 0);
    if (m >= 1 && m <= 99 && !s_gamemin_push) s_gamemin_remote = m;
    lock();
    json_str(body, s_tok, json_obj_get(body, s_tok, cf, "novaUrl"), s_url, sizeof(s_url));
    unlock();
}

// ---------------------------------------------------------------- Task

static void do_request(const char *cmd, int tmo_s, int kind)   // kind: 0 Stand, 1 Preset, 2 Schwarz
{
    char err[120], *body;
    bool ok = helper_request(cmd, s_resp, RESP_CAP, &body, err, sizeof(err), tmo_s);
    bool cmd_ok = false;
    if (ok) {
        int nt = json_parse(body, strlen(body), s_tok, TOK_MAX);
        cmd_ok = nt > 0 && json_int(body, s_tok, json_obj_get(body, s_tok, 0, "ok"), 0) == 1;
        if (!take_nova(body, err, sizeof(err))) { helper_down(err); ok = false; }
        else if (!cmd_ok && kind) {
            char e[100] = "";
            json_parse(body, strlen(body), s_tok, TOK_MAX);
            json_str(body, s_tok, json_obj_get(body, s_tok, 0, "error"), e, sizeof(e));
            snprintf(err, sizeof(err), "%s", e[0] ? e : "Fehler");
        }
    } else {
        helper_down(err);
    }
    if (kind == 1) {
        lock();
        s_st.result = ok && cmd_ok ? 1 : -1;
        s_st.result_idx = s_st.loading;
        s_st.loading = -1;
        if (s_st.result < 0) snprintf(s_st.state, sizeof(s_st.state), "Preset nicht geladen: %.90s", err);   // gekürzt: passt sicher in state
        s_result_t = esp_timer_get_time();
        unlock();
    } else if (kind == 2) {
        lock();
        s_st.black_busy = false;
        s_st.black_result = ok && cmd_ok ? 1 : -1;
        if (s_st.black_result < 0) snprintf(s_st.black_err, sizeof(s_st.black_err), "%.90s", err);
        s_black_t = esp_timer_get_time();
        unlock();
    }
}

static void sync_config(void)
{
    char err[120], *body, cmd[40];
    int push = s_gamemin_push;
    if (push) snprintf(cmd, sizeof(cmd), "config/set?gameMin=%d", push);
    else snprintf(cmd, sizeof(cmd), "config");
    if (helper_request(cmd, s_resp, RESP_CAP, &body, err, sizeof(err), 3)) {
        if (push && strstr(body, "\"ok\":true")) { s_gamemin_push = 0; ESP_LOGI(TAG, "eigene Spielzeit 2 x %d im Helper gespeichert", push); }
        take_config(body);
    }
}

static void nova_task(void *arg)
{
    int64_t next = 0;
    while (1) {
        bool en;
        lock();
        en = s_enabled;
        unlock();
        int req = s_apply_req, breq = s_black_req;
        char cmd[48];
        if (en && breq >= 0) {
            s_black_req = -1;
            if (breq == 2) snprintf(cmd, sizeof(cmd), "nova/mode?set=next");
            else snprintf(cmd, sizeof(cmd), "nova/black?on=%d", breq);
            do_request(cmd, 15, 2);
            next = esp_timer_get_time() / 1000 + POLL_MS;
        } else if (en && req >= 0) {
            s_apply_req = -1;
            int serial;
            lock();
            serial = req < s_st.count ? s_st.p[req].serial : -1;
            unlock();
            snprintf(cmd, sizeof(cmd), "nova/preset?serial=%d", serial);
            do_request(cmd, 15, 1);
            next = esp_timer_get_time() / 1000 + POLL_MS;
        } else if (esp_timer_get_time() / 1000 >= next || s_gamemin_push) {
            sync_config();                            // eigene Spielzeit usw. (auch ohne LED-Wand)
            if (en) do_request("nova/status", 8, 0);
            next = esp_timer_get_time() / 1000 + POLL_MS;
        }
        for (int i = 0; i < 20 && !s_wake; i++) vTaskDelay(pdMS_TO_TICKS(50));
        if (s_wake) { s_wake = false; next = 0; }
    }
}

void novastar_start(void)
{
    s_lock = xSemaphoreCreateMutex();
    s_st.loading = -1;
    s_st.black = -1;
    snprintf(s_st.state, sizeof(s_st.state), "frage den PC-Helper …");
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READONLY, &h) == ESP_OK) {
        uint8_t on = 1;
        if (nvs_get_u8(h, "on", &on) == ESP_OK) s_enabled = on != 0;
        nvs_close(h);
    }
    if (!s_enabled) snprintf(s_st.state, sizeof(s_st.state), "ausgeschaltet");
    s_resp = malloc(RESP_CAP);
    if (!s_resp) { ESP_LOGE(TAG, "zu wenig Speicher"); return; }
    xTaskCreate(nova_task, "nova", 6144, NULL, 3, NULL);
}
