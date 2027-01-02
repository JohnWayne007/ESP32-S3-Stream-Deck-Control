// Statusanzeige auf dem Stream Deck vor der Übergabe an ScoreIn
//
// Ablauf:
//   1. Stream Deck angesteckt -> ESP zeigt Status-Kacheln (Deck "gehört" dem ESP).
//      Das Dock meldet ScoreIn in dieser Zeit KEIN Stream Deck.
//   2. ScoreIn verbindet sich mit dem Dock -> Kachel 2 "ScoreIn gefunden" (grün).
//   3. Taste 8 "ScoreIn starten" (oder Knopf im Webinterface) -> das Dock meldet
//      das Stream Deck, ScoreIn verbindet sich mit Port 5344 und übernimmt.
//   4. Verliert ScoreIn die Verbindung zum Dock (> 3 s) oder wird das Deck neu
//      angesteckt -> wieder Statusanzeige.
//   Tasten 25–28 (XL): ScoreIn über den Windows-Helper mit dem Spiel „Heim gegen Gast“
//   und 2 × 15/20/25/30 Min. (neu) starten; danach Taste 8 zum Übergeben.

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "esp_log.h"
#include "sdkconfig.h"
#include "deck_backend.h"
#include "cora_server.h"
#include "wifi_mgr.h"
#include "tile_render.h"
#include "jpeg_enc.h"
#include "esp_timer.h"
#include "nvs.h"
#include "helper.h"
#include "novastar.h"
#include "deck_ui.h"

static const char *TAG = "deck_ui";

#define LOOP_MS          200
#define LOST_MS          3000
#define START_KEY        7          // Taste 8
#define REPORT_LEN       1024
#define PAYLOAD_LEN      (REPORT_LEN - 8)
#define JPEG_CAP         12288
#define JPEG_QUALITY     90
#define MAX_TILES        32
#define MAX_KEYS         32
#define KEY_BACK         31         // Taste 32 (nur XL): 5 s halten -> zurück zur Statusanzeige
#define BACK_MS          5000
#define KEY_MUTE         8          // Taste 9
#define KEY_VOL_DOWN     9          // Taste 10
#define KEY_VOL_SHOW     10         // Taste 11
#define KEY_VOL_UP       11         // Taste 12
#define KEY_VOL_MAX      12         // Taste 13
#define KEY_GAP          13         // Taste 14: frei (Abstand zur Lautstärke)
#define KEY_SPEAKER      14         // Taste 15: Hallen-TV – Sprecher an/aus (nur XL)
#define KEY_HALL_MORE    15         // Taste 16: Hallen-TV – eigene Seite mit allen Schaltflächen (nur XL)
#define KEY_GAME_GAP     28         // Taste 29: frei
#define KEY_GAME_CUSTOM  29         // Taste 30: ScoreIn mit eigener Spielzeit starten
#define KEY_TIME_SET     30         // Taste 31: eigene Spielzeit festlegen (Ziffernblock)
#define CONFIRM_MS       3000       // folgenreiche Hallen-TV-Befehle: zweiter Druck innerhalb 3 s
#define HALL_SHOW_S      6          // Ergebnis so lange zeigen
// Seite Hallen-TV (Anordnung wie auf der Webseite: 4 je Reihe); Zurück wie „Abbruch“ in Spalte 5
static const int8_t s_hall_key[HALL_BTN_COUNT] = { 0, 1, 2, 3, 8, 9, 10, 11, 16, 17 };
#define KEY_PAGE_BACK    4          // Taste 5: zurück
// Ziffernblock „eigene Spielzeit“: 1–9 in 3×3, 0 unter der Anzeige, rechts Abbruch/Löschen/OK
static const int8_t s_pad_key[10] = { 19, 0, 1, 2, 8, 9, 10, 16, 17, 18 };   // Index = Ziffer
#define KEY_PAD_SHOW     3
#define KEY_PAD_CANCEL   4
#define KEY_PAD_DEL      12
#define KEY_PAD_OK       20
#define KEY_GAME_FIRST   24         // Tasten 25–28: ScoreIn mit Spiel starten (nur XL)
#define GAME_KEYS        4
#define KEY_NOVA_FIRST   16         // Tasten 17–23: Presets der LED-Wand (Novastar VX400, nur XL)
#define NOVA_KEYS        7
#define KEY_NOVA_BLACK   23         // Taste 24: LED-Wand schwarz / wieder hell (FTB)
#define NOVA_SHOW_S      20         // Fehler so lange auf der Taste zeigen
#define C_BLACK   0x000000
static const int s_game_min[GAME_KEYS] = { 15, 20, 25, 30 };
#define GAME_SHOW_S      20         // Ergebnis so lange auf der Taste zeigen

#define C_GREEN   0x1E9E4A
#define C_RED     0xC62828
#define C_BLUE    0x1F4E8C
#define C_YELLOW  0xD29922
#define C_ORANGE  0xD9730D
#define C_GREY    0x3A3F47
#define C_WHITE   0xFFFFFF
#define C_DIM     0xAAAAAA
#define C_DARK    0x111111
#define C_TEAL    0x0E6E6E

typedef enum { UI_NO_DECK, UI_STATUS, UI_SCOREIN, UI_UNSUPPORTED } ui_mode_t;
typedef enum { PG_MAIN, PG_HALL, PG_TIME } ui_page_t;   // Seiten der Statusanzeige (nur XL)

static volatile ui_page_t s_page = PG_MAIN;
static volatile bool s_page_changed = false;
static int     s_custom_min = 25;                      // eigene Spielzeit (NVS cfg/gamemin)
static char    s_pad[3];                               // Eingabe im Ziffernblock
static int     s_confirm_idx = -1;                     // Hallen-TV: wartet auf zweiten Druck
static int64_t s_confirm_t;

static volatile ui_mode_t s_mode = UI_NO_DECK;
static volatile bool s_start_req = false;
static volatile bool s_release_req = false;
static volatile bool s_key_down[MAX_KEYS];   // Tasten aktuell gedrückt (alle Modi)
static volatile bool s_suppress = false;     // Drücke ignorieren, bis alle Tasten los sind
static volatile int64_t s_back_since = 0;    // Taste 32 gedrückt seit (ms), 0 = nein
static volatile bool s_back_enabled = true;  // Option "Taste 32 – 5 s zurück" (NVS cfg/backkey)
static bool     s_initialized = false;       // Deck für Statusanzeige vorbereitet
static uint32_t s_drawn[MAX_TILES];          // Prüfsumme der gezeichneten Kacheln
static uint16_t s_px;
static bool     s_flip;
static uint8_t  s_keys;
static uint8_t *s_rgb;
static uint8_t *s_jpeg;

// ---------------------------------------------------------------------------

static bool model_params(uint16_t vid, uint16_t pid)
{
    if (vid != 0x0FD9) return false;
    switch (pid) {
    case 0x006C: case 0x008F: s_px = 96; s_keys = 32; s_flip = true; return true;  // XL
    case 0x0080: case 0x006D: s_px = 72; s_keys = 15; s_flip = true; return true;  // MK.2, Original V2
    default: return false;
    }
}

bool deck_ui_handed_over(void)
{
    return s_mode == UI_SCOREIN || s_mode == UI_UNSUPPORTED;
}

void deck_ui_request_start(void)   { s_start_req = true; }
void deck_ui_request_release(void) { s_release_req = true; }

const char *deck_ui_state_text(void)
{
    switch (s_mode) {
    case UI_STATUS:      return "Statusanzeige – Taste 8 startet ScoreIn";
    case UI_SCOREIN:     return "an ScoreIn übergeben";
    case UI_UNSUPPORTED: return "an ScoreIn übergeben (Modell ohne Statusanzeige)";
    default:             return "kein Stream Deck";
    }
}

static void set_page(ui_page_t p)
{
    s_page = p;
    s_confirm_idx = -1;
    s_page_changed = true;           // UI-Task löscht alle Tasten und zeichnet neu
}

static int pad_value(void) { return s_pad[0] ? atoi(s_pad) : 0; }

// eigene Spielzeit merken (NVS als Kopie); push = auch in den PC-Helper schreiben (gilt dann für die Tablet-App)
static void store_custom_min(int m, bool push)
{
    s_custom_min = m;
    if (push) cfg_gamemin_push(m);
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "gamemin", (uint8_t)m);
        nvs_commit(h);
        nvs_close(h);
    }
    ESP_LOGI(TAG, "eigene Spielzeit: 2 x %d Min%s", m, push ? "" : " (aus dem Helper)");
}

static void save_custom_min(int m) { store_custom_min(m, true); }

// Seite „Hallen-TV“: Schaltflächen drücken; folgenreiche erst beim zweiten Druck
static void hall_page_input(const bool *pressed)
{
    if (pressed[KEY_PAGE_BACK]) { set_page(PG_MAIN); return; }
    int64_t now = esp_timer_get_time() / 1000;
    for (int i = 0; i < HALL_BTN_COUNT; i++) {
        if (!pressed[s_hall_key[i]]) continue;
        if (HALL_BTNS[i].confirm && !(s_confirm_idx == i && now - s_confirm_t < CONFIRM_MS)) {
            s_confirm_idx = i;           // erster Druck: Kachel fragt „nochmal drücken“
            s_confirm_t = now;
            continue;
        }
        s_confirm_idx = -1;
        if (i == 2) helper_hall_toggle();   // Sprecher: über an/aus (prüft den Zustand)
        else        helper_hall_press(i);
    }
}

// Ziffernblock: Spielzeit 1–99 Minuten je Halbzeit
static void time_page_input(const bool *pressed)
{
    if (pressed[KEY_PAD_CANCEL]) { set_page(PG_MAIN); return; }
    if (pressed[KEY_PAD_DEL]) { size_t n = strlen(s_pad); if (n) s_pad[n - 1] = 0; }
    for (int dgt = 0; dgt <= 9; dgt++) {
        if (!pressed[s_pad_key[dgt]]) continue;
        size_t n = strlen(s_pad);
        if (n >= 2) continue;                // höchstens zwei Stellen (99)
        if (n == 0 && dgt == 0) continue;    // keine führende Null
        s_pad[n] = (char)('0' + dgt);
        s_pad[n + 1] = 0;
    }
    if (pressed[KEY_PAD_OK]) {
        int m = pad_value();
        if (m >= 1 && m <= 99) { save_custom_min(m); set_page(PG_MAIN); }
    }
}

void deck_ui_on_input(const uint8_t *d, size_t len)
{
    if (s_mode == UI_NO_DECK || s_mode == UI_UNSUPPORTED) return;
    if (len < 4 + START_KEY + 1 || d[0] != 0x01 || d[1] != 0x00) return;
    int n = (int)len - 4;
    if (n > MAX_KEYS) n = MAX_KEYS;
    bool any = false;
    bool pressed_now[MAX_KEYS] = { 0 };
    for (int k = 0; k < n; k++) {
        bool p = d[4 + k] != 0;
        pressed_now[k] = p && !s_key_down[k];
        s_key_down[k] = p;
        any |= p;
    }
    // Taste 32 gehalten: Zeit merken (ausgewertet im UI-Task, auch wenn ScoreIn das Deck hat)
    if (n > KEY_BACK && s_key_down[KEY_BACK]) {
        if (!s_back_since) s_back_since = esp_timer_get_time() / 1000;
    } else {
        s_back_since = 0;
    }
    if (s_suppress) {                      // nach Rückkehr: erst alle Tasten loslassen
        if (!any) s_suppress = false;
        return;
    }
    if (s_mode != UI_STATUS) return;
    if (s_page == PG_HALL) { hall_page_input(pressed_now); return; }
    if (s_page == PG_TIME) { time_page_input(pressed_now); return; }
    if (pressed_now[START_KEY]) s_start_req = true;
    if (pressed_now[KEY_MUTE])     helper_cmd("mute");
    if (pressed_now[KEY_VOL_DOWN]) helper_cmd("down");
    if (pressed_now[KEY_VOL_UP])   helper_cmd("up");
    if (pressed_now[KEY_VOL_MAX])  helper_cmd("max");
    if (s_keys > KEY_BACK && pressed_now[KEY_SPEAKER]) helper_hall_toggle();
    if (s_keys > KEY_BACK && pressed_now[KEY_HALL_MORE]) set_page(PG_HALL);
    if (s_keys >= KEY_GAME_FIRST + GAME_KEYS) {
        for (int g = 0; g < GAME_KEYS; g++)
            if (pressed_now[KEY_GAME_FIRST + g]) helper_scorein_start(s_game_min[g]);
    }
    if (s_keys > KEY_BACK) {
        if (pressed_now[KEY_GAME_CUSTOM]) helper_scorein_start(s_custom_min);
        if (pressed_now[KEY_TIME_SET]) { s_pad[0] = 0; set_page(PG_TIME); }
    }
    if (s_keys > KEY_NOVA_BLACK) {
        for (int i = 0; i < NOVA_KEYS; i++)
            if (pressed_now[KEY_NOVA_FIRST + i]) novastar_apply(i);
        if (pressed_now[KEY_NOVA_BLACK]) novastar_black_toggle();
    }
}

// ---------------------------------------------------------------------------

static void send_feature(uint8_t a, uint8_t b, uint8_t c)
{
    uint8_t *d = calloc(1, 32);
    if (!d) return;
    d[0] = a; d[1] = b; d[2] = c;
    deck_req_t r = { .type = DECK_REQ_FEAT_SET, .len = 32, .data = d };
    deck_usb_request(&r);
}

static void send_image(uint8_t key, const uint8_t *jpg, size_t len)
{
    size_t sent = 0;
    uint16_t page = 0;
    while (sent < len) {
        size_t n = len - sent > PAYLOAD_LEN ? PAYLOAD_LEN : len - sent;
        uint8_t *rep = calloc(1, REPORT_LEN);
        if (!rep) return;
        rep[0] = 0x02; rep[1] = 0x07; rep[2] = key;
        rep[3] = (sent + n == len) ? 1 : 0;
        rep[4] = n & 0xFF; rep[5] = n >> 8;
        rep[6] = page & 0xFF; rep[7] = page >> 8;
        memcpy(rep + 8, jpg + sent, n);
        deck_req_t r = { .type = DECK_REQ_OUT, .len = REPORT_LEN, .data = rep };
        deck_usb_request(&r);
        sent += n;
        page++;
    }
}

static uint32_t hash_tile(uint32_t bg, uint32_t fg, const char *a, const char *b, const char *c)
{
    uint32_t h = 2166136261u ^ bg ^ (fg << 1);
    const char *s[3] = { a, b, c };
    for (int i = 0; i < 3; i++) {
        for (const char *p = s[i] ? s[i] : ""; *p; p++) h = (h ^ (uint8_t)*p) * 16777619u;
        h = (h ^ 0xFF) * 16777619u;
    }
    return h ? h : 1;
}

static void draw_tile(int key, uint32_t bg, uint32_t fg, const char *a, const char *b, const char *c)
{
    if (key >= s_keys || key >= MAX_TILES) return;
    uint32_t h = hash_tile(bg, fg, a, b, c);
    if (s_drawn[key] == h) return;
    tile_render(s_rgb, s_px, bg, fg, a, b, c, s_flip);
    size_t len = jpeg_encode_rgb(s_rgb, s_px, s_px, JPEG_QUALITY, s_jpeg, JPEG_CAP);
    if (!len) {
        ESP_LOGW(TAG, "Kachel %d: JPEG zu groß", key + 1);
        return;
    }
    send_image(key, s_jpeg, len);
    s_drawn[key] = h;
}

// Tasten 9..13: PC-Lautstärke über den Helper am ScoreIn-PC
static void draw_volume(void)
{
    if (s_keys <= KEY_VOL_MAX) return;
    helper_status_t h;
    helper_get_status(&h);
    char pct[24];
    if (!h.configured || !h.ip_known || !h.reachable) {
        const char *why = !h.configured ? "einrichten" : !h.ip_known ? "PC unbekannt" : "PC-Helper fehlt";
        draw_tile(KEY_MUTE,     C_GREY, C_DIM, "Mute", NULL, NULL);
        draw_tile(KEY_VOL_DOWN, C_GREY, C_DIM, "–", "leiser", NULL);
        draw_tile(KEY_VOL_SHOW, C_GREY, C_DIM, "Lautstärke", "?", why);
        draw_tile(KEY_VOL_UP,   C_GREY, C_DIM, "+", "lauter", NULL);
        draw_tile(KEY_VOL_MAX,  C_GREY, C_DIM, "100 %", "max", NULL);
        return;
    }
    snprintf(pct, sizeof(pct), "%d %%", h.volume);
    if (h.muted) draw_tile(KEY_MUTE, C_RED, C_WHITE, "Mute", "STUMM", "Ton aus");
    else         draw_tile(KEY_MUTE, C_BLUE, C_WHITE, "Mute", "Ton an", NULL);
    draw_tile(KEY_VOL_DOWN, C_BLUE, C_WHITE, "–", "leiser", NULL);
    if (h.muted) draw_tile(KEY_VOL_SHOW, C_RED, C_WHITE, "Lautstärke", pct, "stumm");
    else         draw_tile(KEY_VOL_SHOW, C_GREEN, C_WHITE, "Lautstärke", pct, NULL);
    draw_tile(KEY_VOL_UP,   C_BLUE, C_WHITE, "+", "lauter", NULL);
    draw_tile(KEY_VOL_MAX,  C_BLUE, C_WHITE, "100 %", "max", NULL);
}

// Taste 15 (nur XL): Sprecher am Hallen-TV an/aus, über den Helper (ab 2.4)
static void draw_speaker(void)
{
    if (s_keys <= KEY_BACK) return;
    draw_tile(KEY_GAP, C_BLACK, C_DIM, NULL, NULL, NULL);
    helper_status_t h;
    helper_get_status(&h);
    helper_hall_t s;
    helper_get_hall(&s);
    if (!h.configured || !h.ip_known)  draw_tile(KEY_SPEAKER, C_GREY, C_DIM, "Sprecher", "?", "PC unbekannt");
    else if (s.busy)                   draw_tile(KEY_SPEAKER, C_YELLOW, C_DARK, "Sprecher", "schaltet …", NULL);
    else if (!s.setup)                 draw_tile(KEY_SPEAKER, C_GREY, C_DIM, "Sprecher", "Hallen-TV", "einrichten");
    else if (!s.ok)                    draw_tile(KEY_SPEAKER, C_GREY, C_DIM, "Sprecher", "?",
                                                 strstr(s.err, "nicht erreichbar") ? "PC-Helper fehlt" : "Hallen-TV?");
    else if (s.speaker == 1)           draw_tile(KEY_SPEAKER, C_GREEN, C_WHITE, "Sprecher", "AN", "drücken: aus");
    else if (s.speaker == 0)           draw_tile(KEY_SPEAKER, C_RED, C_WHITE, "Sprecher", "AUS", "drücken: an");
    else                               draw_tile(KEY_SPEAKER, C_GREY, C_DIM, "Sprecher", "?", "unbekannt");
}

// Taste 16 (nur XL): Hallen-TV – eigene Seite
static void draw_hall_more(void)
{
    if (s_keys <= KEY_BACK) return;
    helper_hall_t s;
    helper_get_hall(&s);
    if (s.ok) draw_tile(KEY_HALL_MORE, C_TEAL, C_WHITE, "Hallen-TV", "erweitert", "öffnen ▶");
    else      draw_tile(KEY_HALL_MORE, C_GREY, C_DIM, "Hallen-TV", "erweitert", "öffnen ▶");
}

// Umschalter auf der Hallen-TV-Seite: Name und Zustandswörter (grün = an, rot = aus – wie auf der Webseite)
static const char *const s_tog_name[HALL_TOGGLES] = { "Auto Off", "Auto Off 60s", "Sprecher", "Musik" };
static const char *const s_tog_on[HALL_TOGGLES]   = { "AKTIV", "AKTIV", "AN", "AN" };
static const char *const s_tog_off[HALL_TOGGLES]  = { "INAKTIV", "INAKTIV", "AUS", "AUS" };
static const char *const s_tog_act_on[HALL_TOGGLES]  = { "→ deaktivieren", "→ deaktivieren", "drücken: aus", "drücken: aus" };
static const char *const s_tog_act_off[HALL_TOGGLES] = { "→ aktivieren", "→ aktivieren", "drücken: an", "drücken: an" };

// Seite „Hallen-TV“: alle Schaltflächen der Seite /service
static void draw_hall_page(void)
{
    helper_hall_t s;
    helper_get_hall(&s);
    int64_t now = esp_timer_get_time() / 1000;
    if (s_confirm_idx >= 0 && now - s_confirm_t >= CONFIRM_MS) s_confirm_idx = -1;
    bool used[MAX_TILES] = { 0 };
    for (int i = 0; i < HALL_BTN_COUNT; i++) {
        const hall_btn_t *b = &HALL_BTNS[i];
        int key = s_hall_key[i];
        used[key] = true;
        bool sp_busy = i == 2 && s.busy && s.press_idx < 0;
        bool show = s.res_idx == i && s.res_age_s < HALL_SHOW_S;
        if (s.press_idx == i || sp_busy)       draw_tile(key, C_YELLOW, C_DARK, b->l1, b->l2, "sendet …");
        else if (s_confirm_idx == i)           draw_tile(key, C_ORANGE, C_WHITE, b->l1, b->l2, "nochmal drücken");
        else if (show && !s.res_ok)            draw_tile(key, C_RED, C_WHITE, b->l1, "✗ Fehler", s.res_msg[0] ? "siehe Web" : NULL);
        else if (!s.setup || !s.ok)            draw_tile(key, C_GREY, C_DIM, b->l1, b->l2, !s.setup ? "einrichten" : "?");
        else if (i < HALL_TOGGLES) {
            if (s.tog[i] == 1)                 draw_tile(key, C_GREEN, C_WHITE, s_tog_name[i], s_tog_on[i], s_tog_act_on[i]);
            else if (s.tog[i] == 0)            draw_tile(key, C_RED, C_WHITE, s_tog_name[i], s_tog_off[i], s_tog_act_off[i]);
            else                               draw_tile(key, C_GREY, C_WHITE, s_tog_name[i], "?", "umschalten");
        } else if (show)                       draw_tile(key, C_GREEN, C_WHITE, b->l1, b->l2, "✓ gesendet");
        else if (b->confirm)                   draw_tile(key, C_BLUE, C_WHITE, b->l1, b->l2, "2× drücken");
        else                                   draw_tile(key, C_BLUE, C_WHITE, b->l1, b->l2, NULL);
    }
    draw_tile(KEY_PAGE_BACK, C_RED, C_WHITE, "◀ Zurück", NULL, NULL);
    used[KEY_PAGE_BACK] = true;
    draw_tile(KEY_PAGE_BACK + 1, C_DARK, C_DIM, "Hallen-TV", s.ok ? "verbunden" : !s.setup ? "einrichten" : "nicht erreichbar", NULL);
    used[KEY_PAGE_BACK + 1] = true;
    for (int k = 0; k < s_keys && k < MAX_TILES; k++) if (!used[k]) draw_tile(k, C_BLACK, C_DIM, NULL, NULL, NULL);
}

// Seite „eigene Spielzeit“ (Ziffernblock)
static void draw_time_page(void)
{
    bool used[MAX_TILES] = { 0 };
    for (int dgt = 0; dgt <= 9; dgt++) {
        char t[2] = { (char)('0' + dgt), 0 };
        size_t n = strlen(s_pad);
        bool ok = n < 2 && !(n == 0 && dgt == 0);
        draw_tile(s_pad_key[dgt], ok ? C_BLUE : C_GREY, ok ? C_WHITE : C_DIM, t, NULL, NULL);
        used[s_pad_key[dgt]] = true;
    }
    char v[24], cur[24];
    snprintf(v, sizeof(v), "2 × %s", s_pad[0] ? s_pad : "…");
    snprintf(cur, sizeof(cur), "bisher %d", s_custom_min);
    draw_tile(KEY_PAD_SHOW, C_DARK, C_WHITE, v, "Minuten", s_pad[0] ? NULL : cur);
    int m = pad_value();
    draw_tile(KEY_PAD_CANCEL, C_RED, C_WHITE, "Abbruch", NULL, NULL);
    draw_tile(KEY_PAD_DEL, C_GREY, C_WHITE, "Löschen", NULL, NULL);
    if (m >= 1 && m <= 99) {
        char o[16];
        snprintf(o, sizeof(o), "2 × %d", m);
        draw_tile(KEY_PAD_OK, C_GREEN, C_WHITE, "OK", o, "bestätigen");
    } else {
        draw_tile(KEY_PAD_OK, C_GREY, C_DIM, "OK", "1 bis 99", "Minuten");
    }
    used[KEY_PAD_SHOW] = used[KEY_PAD_CANCEL] = used[KEY_PAD_DEL] = used[KEY_PAD_OK] = true;
    for (int k = 0; k < s_keys && k < MAX_TILES; k++) if (!used[k]) draw_tile(k, C_BLACK, C_DIM, NULL, NULL, NULL);
}

// kurze Fehlermeldung für eine Kachel
static const char *short_err(const char *m)
{
    if (strstr(m, "2.0"))             return "Helper 2.0 nötig";
    if (strstr(m, "nicht erreichbar")) return "PC-Helper fehlt";
    if (strstr(m, "PC-IP"))           return "PC unbekannt";
    if (strstr(m, "Kein offenes"))    return "Spiel fehlt";
    if (strstr(m, "nicht gefunden"))  return "ScoreIn fehlt";
    if (strstr(m, "nicht bereit"))    return "zu langsam";
    if (strstr(m, "beenden") || strstr(m, "beendet")) return "beenden ging nicht";
    return "siehe Web";
}

// Tasten 25–28: ScoreIn mit Spiel „Heim gegen Gast“ starten (2 × 15/20/25/30 Min.)
static void draw_games(void)
{
    if (s_keys < KEY_GAME_FIRST + GAME_KEYS) return;
    helper_status_t h;
    helper_get_status(&h);
    helper_scorein_t si;
    helper_get_scorein(&si);
    bool busy = si.phase == SI_SENDING || si.phase == SI_RUNNING;
    bool show = (si.phase == SI_DONE || si.phase == SI_ERROR) && si.age_s < GAME_SHOW_S;
    char t[3][24];
    int ng = s_keys > KEY_BACK ? GAME_KEYS + 1 : GAME_KEYS;   // XL: dazu die eigene Spielzeit (Taste 30)
    for (int g = 0; g < ng; g++) {
        int key = g < GAME_KEYS ? KEY_GAME_FIRST + g : KEY_GAME_CUSTOM;
        int min = g < GAME_KEYS ? s_game_min[g] : s_custom_min;
        snprintf(t[0], sizeof(t[0]), "2 × %d", min);
        bool mine = si.minutes == min;
        if (busy && mine) {
            snprintf(t[1], sizeof(t[1]), "startet … %d s", si.elapsed_s);
            draw_tile(key, C_YELLOW, C_DARK, t[0], "Minuten", t[1]);
        } else if (show && mine && si.phase == SI_DONE) {
            draw_tile(key, C_GREEN, C_WHITE, t[0], "✓ gestartet", "Taste 8 ▶");
        } else if (show && mine) {
            draw_tile(key, C_RED, C_WHITE, t[0], "✗ Fehler", short_err(si.msg));
        } else if (busy) {
            draw_tile(key, C_GREY, C_DIM, t[0], "Minuten", "bitte warten");
        } else if (!h.configured || !h.ip_known || !h.reachable) {
            draw_tile(key, C_GREY, C_DIM, t[0], "Minuten",
                      !h.configured ? "einrichten" : !h.ip_known ? "PC unbekannt" : "PC-Helper fehlt");
        } else {
            draw_tile(key, g < GAME_KEYS ? C_TEAL : C_ORANGE, C_WHITE, t[0], "Minuten", "Spiel starten ▶");
        }
    }
    if (s_keys > KEY_BACK) {
        draw_tile(KEY_GAME_GAP, C_BLACK, C_DIM, NULL, NULL, NULL);
        draw_tile(KEY_TIME_SET, busy ? C_GREY : C_DARK, busy ? C_DIM : C_WHITE, "Eigene", "Spielzeit", "festlegen ▶");
    }
}

// Tasten 17–23: Presets der LED-Wand (Novastar VX400) – Namen kommen vom Gerät; Taste 24: Schwarz
static void draw_nova(void)
{
    if (s_keys <= KEY_NOVA_BLACK) return;
    nova_status_t n;
    novastar_get(&n);
    // Taste 24: mit Helper ab 3.1 An / Aus / Auto (Minuten aus dem Helper in Klammern), sonst Schwarz (FTB)
    static char automin[24];
    snprintf(automin, sizeof(automin), "(%d Min.)", n.auto_min);
    if (!n.enabled || !n.ever)                     draw_tile(KEY_NOVA_BLACK, C_BLACK, C_DIM, NULL, NULL, NULL);
    else if (n.mode[0] && n.black_busy)            draw_tile(KEY_NOVA_BLACK, C_YELLOW, C_DARK, "LED-Wand", "schaltet …", NULL);
    else if (n.mode[0] && (!n.reachable || n.black < 0))
                                                   draw_tile(KEY_NOVA_BLACK, C_GREY, C_DIM, "LED-Wand", "nicht", "erreichbar");
    else if (n.mode[0] && n.black_result == -1 && n.black_age_s < NOVA_SHOW_S)
                                                   draw_tile(KEY_NOVA_BLACK, C_RED, C_WHITE, "LED-Wand", "✗ Fehler", "siehe Web");
    else if (n.mode[0] && strcmp(n.mode, "off") == 0)
                                                   draw_tile(KEY_NOVA_BLACK, C_RED, C_WHITE, "AUS", "schwarz", n.auto_avail ? "→ Auto" : "→ An");
    else if (n.mode[0] && strcmp(n.mode, "auto") == 0)
                                                   draw_tile(KEY_NOVA_BLACK, n.black == 1 ? C_RED : C_ORANGE, C_WHITE, "AUTO", automin,
                                                             n.black == 1 ? "jetzt schwarz" : "→ An");
    else if (n.mode[0])                            draw_tile(KEY_NOVA_BLACK, C_GREEN, C_WHITE, "AN", "LED-Wand", "→ Aus");
    else if (n.black_busy)                         draw_tile(KEY_NOVA_BLACK, C_YELLOW, C_DARK, "Schwarz", "schaltet …", NULL);
    else if (!n.reachable || n.black < 0)          draw_tile(KEY_NOVA_BLACK, C_GREY, C_DIM, "Schwarz", "LED-Wand", "?");
    else if (n.black_result == -1 && n.black_age_s < NOVA_SHOW_S)
                                                   draw_tile(KEY_NOVA_BLACK, C_RED, C_WHITE, "Schwarz", "✗ Fehler", "siehe Web");
    else if (n.black == 1)                         draw_tile(KEY_NOVA_BLACK, C_RED, C_WHITE, "SCHWARZ", "● Wand aus", "drücken: hell");
    else                                           draw_tile(KEY_NOVA_BLACK, C_DARK, C_WHITE, "Schwarz", "LED-Wand", "abblenden");
    for (int i = 0; i < NOVA_KEYS; i++) {
        int key = KEY_NOVA_FIRST + i;
        if (!n.enabled) { draw_tile(key, C_BLACK, C_DIM, NULL, NULL, NULL); continue; }
        if (!n.ever) {                                   // noch nie gelesen: nur ein Hinweis auf Taste 17
            if (i == 0) draw_tile(key, C_GREY, C_DIM, "LED-Wand", n.reachable ? "verbunden" : "nicht erreichbar",
                                  n.reachable ? NULL : n.host);
            else draw_tile(key, C_BLACK, C_DIM, NULL, NULL, NULL);
            continue;
        }
        if (i >= n.count) {
            if (i == 0 && n.count == 0) draw_tile(key, C_GREY, C_DIM, "LED-Wand", "keine Presets", NULL);
            else draw_tile(key, C_BLACK, C_DIM, NULL, NULL, NULL);
            continue;
        }
        const nova_preset_t *p = &n.p[i];
        if (n.loading == i)                      draw_tile(key, C_YELLOW, C_DARK, p->name, "lädt …", NULL);
        else if (!n.reachable)                   draw_tile(key, C_GREY, C_DIM, p->name, "LED-Wand", "nicht erreichbar");
        else if (n.result == -1 && n.result_idx == i && n.result_age_s < NOVA_SHOW_S)
                                                 draw_tile(key, C_RED, C_WHITE, p->name, "✗ Fehler", "siehe Web");
        else if (p->active)                      draw_tile(key, C_ORANGE, C_WHITE, p->name, "● läuft", "LED-Wand");
        else if (n.loading >= 0)                 draw_tile(key, C_GREY, C_DIM, p->name, "LED-Wand", "bitte warten");
        else                                     draw_tile(key, C_BLUE, C_WHITE, p->name, "LED-Wand", "laden ▶");
    }
}

static void draw_status_main(void);

static void draw_status(void)
{
    if (s_page_changed) {
        s_page_changed = false;
        memset(s_drawn, 0, sizeof(s_drawn));
        send_feature(0x03, 0x02, 0);      // alle Tasten löschen
    }
    if (s_page == PG_HALL) { draw_hall_page(); return; }
    if (s_page == PG_TIME) { draw_time_page(); return; }
    draw_status_main();
}

static void draw_status_main(void)
{
    wifi_status_t w;
    cora_status_t d;
    wifi_mgr_get_status(&w);
    cora_server_get_status(&d);
    char buf[3][40];

    // Taste 1: WLAN
    if (w.sta_connected) {
        draw_tile(0, C_GREEN, C_WHITE, "WLAN", w.sta_ssid, NULL);
    } else if (w.ap_active && !w.has_credentials) {
        draw_tile(0, C_RED, C_WHITE, "WLAN", "Setup-Modus", w.ap_ip);
    } else {
        draw_tile(0, C_RED, C_WHITE, "WLAN", "nicht verbunden", w.has_credentials ? w.sta_ssid : NULL);
    }

    // Taste 2: ScoreIn
    if (d.primary_connected) draw_tile(1, C_GREEN, C_WHITE, "ScoreIn", "gefunden", d.primary_ip);
    else                     draw_tile(1, C_RED, C_WHITE, "ScoreIn", "wartet …", NULL);

    // Taste 3: eigene IP (für die manuelle Eingabe in ScoreIn)
    snprintf(buf[0], sizeof(buf[0]), "Port %u", d.port);
    if (w.sta_connected) draw_tile(2, C_BLUE, C_WHITE, "Dock-IP", w.sta_ip, buf[0]);
    else                 draw_tile(2, C_GREY, C_DIM, "Dock-IP", "–", buf[0]);

    // Taste 4: WLAN-Signal
    if (w.sta_connected) {
        snprintf(buf[1], sizeof(buf[1]), "%d dBm", w.sta_rssi);
        if (w.sta_rssi >= -60)      draw_tile(3, C_GREEN, C_WHITE, "Signal", buf[1], "gut");
        else if (w.sta_rssi >= -72) draw_tile(3, C_YELLOW, C_DARK, "Signal", buf[1], "mittel");
        else                        draw_tile(3, C_ORANGE, C_WHITE, "Signal", buf[1], "schwach");
    } else {
        draw_tile(3, C_GREY, C_DIM, "Signal", "–", NULL);
    }

    draw_volume();
    draw_speaker();
    draw_hall_more();
    draw_games();
    draw_nova();

    // Taste 8: ScoreIn starten
    if (d.primary_connected) draw_tile(START_KEY, C_GREEN, C_WHITE, "ScoreIn", "starten", "▶ drücken");
    else                     draw_tile(START_KEY, C_GREY, C_DIM, "ScoreIn", "starten", "wartet");
}

static void enter_status(void)
{
    ESP_LOGI(TAG, "Statusanzeige auf dem Stream Deck");
    memset(s_drawn, 0, sizeof(s_drawn));
    s_back_since = 0;
    s_start_req = false;
    s_page = PG_MAIN;
    s_page_changed = false;
    send_feature(0x03, 0x02, 0);      // alle Tasten löschen
    send_feature(0x03, 0x08, 70);     // Helligkeit 70 %
    s_initialized = true;
    s_mode = UI_STATUS;
}

static void hand_over(void)
{
    ESP_LOGI(TAG, "Stream Deck wird an ScoreIn übergeben");
    draw_tile(START_KEY, C_BLUE, C_WHITE, "ScoreIn", "wird", "gestartet …");
    s_mode = UI_SCOREIN;
    s_initialized = false;
    cora_on_usb_change();             // Dock meldet ScoreIn jetzt das Stream Deck
}

static void ui_task(void *arg)
{
    bool was_ready = false;
    int lost_ms = 0;
    while (1) {
        vTaskDelay(pdMS_TO_TICKS(LOOP_MS));

        deck_usb_info_t i;
        deck_usb_get_info(&i);
        if (!i.ready) {
            if (was_ready) ESP_LOGI(TAG, "kein Stream Deck");
            was_ready = false;
            s_mode = UI_NO_DECK;
            s_initialized = false;
            continue;
        }
        if (!was_ready) {
            // Deck (neu) angesteckt
            was_ready = true;
            lost_ms = 0;
            if (model_params(i.vid, i.pid)) {
                enter_status();
            } else {
                ESP_LOGI(TAG, "Modell ohne Statusanzeige -> direkt an ScoreIn");
                s_mode = UI_UNSUPPORTED;
                cora_on_usb_change();
                continue;
            }
        }
        if (s_mode == UI_UNSUPPORTED) continue;

        // eigene Spielzeit aus dem PC-Helper übernehmen (z. B. in der Tablet-App geändert)
        int rm = cfg_gamemin_remote();
        if (rm >= 1 && rm <= 99 && rm != s_custom_min && s_page != PG_TIME) store_custom_min(rm, false);

        cora_status_t d;
        cora_server_get_status(&d);

        if (s_mode == UI_SCOREIN) {
            s_start_req = false;
            int64_t bs = s_back_since;
            if (s_back_enabled && bs && esp_timer_get_time() / 1000 - bs >= BACK_MS) {
                ESP_LOGI(TAG, "Taste 32 gehalten -> Statusanzeige");
                s_back_since = 0;
                s_suppress = true;          // gehaltene Tasten nicht als neue Drücke werten
                cora_on_usb_change();       // ScoreIn verliert das Stream Deck
                enter_status();
                continue;
            }
            if (s_release_req) {
                s_release_req = false;
                ESP_LOGI(TAG, "Statusanzeige zurückgeholt (Webinterface)");
                cora_on_usb_change();
                enter_status();
                continue;
            }
            if (!d.primary_connected) {
                lost_ms += LOOP_MS;
                if (lost_ms >= LOST_MS) {
                    ESP_LOGW(TAG, "ScoreIn nicht mehr verbunden -> Statusanzeige");
                    cora_on_usb_change();
                    enter_status();
                }
            } else {
                lost_ms = 0;
            }
            continue;
        }

        // Statusanzeige
        lost_ms = 0;
        s_release_req = false;
        if (s_start_req) {
            s_start_req = false;
            if (d.primary_connected) {
                hand_over();
                continue;
            }
            ESP_LOGW(TAG, "Taste 8 gedrückt, aber ScoreIn ist noch nicht mit dem Dock verbunden");
        }
        draw_status();
    }
}

void deck_ui_set_back_key(bool on)
{
    s_back_enabled = on;
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "backkey", on ? 1 : 0);
        nvs_commit(h);
        nvs_close(h);
    }
}

bool deck_ui_get_back_key(void) { return s_back_enabled; }

void deck_ui_start(void)
{
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READONLY, &h) == ESP_OK) {
        uint8_t v;
        if (nvs_get_u8(h, "backkey", &v) == ESP_OK) s_back_enabled = v != 0;
        if (nvs_get_u8(h, "gamemin", &v) == ESP_OK && v >= 1 && v <= 99) s_custom_min = v;
        nvs_close(h);
    }
    s_rgb = malloc(96 * 96 * 3);
    s_jpeg = malloc(JPEG_CAP);
    xTaskCreate(ui_task, "deck_ui", 6144, NULL, 6, NULL);
}
