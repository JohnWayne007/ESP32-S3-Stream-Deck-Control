// USB-Seite: Stream Deck am USB-OTG-Port des ESP32-S3 (Host-Modus) als HID-Gerät
//
//  - liest Tastendrücke (Interrupt-IN) und meldet sie an cora_server
//  - führt Output-/Feature-Reports aus, die ScoreIn über das Netzwerk schickt
//  - Full-Speed-Workaround: Geräte wie das Stream Deck XL melden auch bei
//    Full-Speed 512/1024-Byte-Pakete. Der ESP32-S3 kann max. 64 Byte (bzw. 408)
//    -> Paketgröße wird auf 64 begrenzt, Output-Reports (Tastenbilder) gehen
//    als HID SET_REPORT über den Control-Kanal (feste Länge, kein Zerstückeln).

#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "esp_intr_alloc.h"
#include "usb/usb_host.h"
#include "sdkconfig.h"
#include "nvs.h"
#include "deck_backend.h"
#include "deck_ui.h"

static const char *TAG = "deck";

#define MAX_INTF        8
#define IN_LEN          512
#define FEATURE_GET_LEN 64
#define CTRL_WAIT_MS    2000
#define OUT_WAIT_MS     1500
#define REQ_QUEUE_LEN   24

static usb_host_client_handle_t g_client;

static struct {
    usb_device_handle_t hdl;
    usb_device_desc_t   desc;
    uint8_t  speed;
    uint8_t  num_intf;
    uint8_t  intf_num[MAX_INTF];
    bool     claimed[MAX_INTF];
    uint8_t  hid_intf;
    uint8_t  in_ep, out_ep;
    uint16_t in_mps, out_mps;
    bool     out_ctrl;          // Output-Reports per SET_REPORT
    bool     out_bulk;          // Ausgabe-Endpoint als Bulk betrieben (schnell)
    bool     patched;
} g_dev;

static volatile bool    g_ready = false;
static volatile bool    g_gone = false;
static volatile uint8_t g_new_addr = 0;

static usb_transfer_t  *g_in_xfer = NULL;
static size_t           g_in_len = 0;
static volatile bool    g_in_pending = false;
static volatile bool    g_in_reset = false;
static volatile bool    g_out_reset = false;
static volatile bool    g_worker_busy = false;

// Fallback, falls das Gerät Output-Reports per SET_REPORT nicht annimmt:
// Interrupt-OUT erzwingen (in NVS gespeichert) und Gerät neu verbinden
static bool             g_out_intr_forced = false;
// Schneller Bildaufbau: Interrupt-OUT-Endpoint als Bulk ansprechen. Bei Full-Speed
// wird ein Interrupt-Endpoint nur einmal pro Millisekunde mit 64 Byte bedient
// (= 64 KB/s), Bulk-Pakete gehen dagegen direkt hintereinander. Auf der Leitung
// sind beide Transaktionen gleich, das Gerät merkt keinen Unterschied.
// Bei Fehlern automatisch zurück auf Interrupt (in NVS gespeichert).
static bool             g_bulk_pref = true;
static int              g_bulk_errors = 0;
static volatile bool    g_suspend = false;      // bis zum Neu-Verbinden nichts senden
static volatile int     g_power_cycle = 0;      // 1 = ausschalten, 2 = warten auf Gerät weg

static QueueHandle_t     g_req_q;
static SemaphoreHandle_t g_info_mutex;
static deck_usb_info_t   g_info;

// ---------------------------------------------------------------------------

const char *deck_usb_model_name(uint16_t vid, uint16_t pid)
{
    if (vid != 0x0FD9) return NULL;
    switch (pid) {
    case 0x0060: return "Stream Deck (Original)";
    case 0x006D: return "Stream Deck (Original V2)";
    case 0x0080: return "Stream Deck MK.2";
    case 0x0063: return "Stream Deck Mini";
    case 0x0090: return "Stream Deck Mini (2022)";
    case 0x006C: return "Stream Deck XL";
    case 0x008F: return "Stream Deck XL (2022)";
    case 0x0084: return "Stream Deck +";
    case 0x009A: return "Stream Deck Neo";
    case 0x0086: return "Stream Deck Pedal";
    default:     return NULL;
    }
}

void deck_usb_get_info(deck_usb_info_t *out)
{
    xSemaphoreTake(g_info_mutex, portMAX_DELAY);
    *out = g_info;
    xSemaphoreGive(g_info_mutex);
}

static void count_error(void)
{
    xSemaphoreTake(g_info_mutex, portMAX_DELAY);
    g_info.usb_errors++;
    xSemaphoreGive(g_info_mutex);
}

static const char *status_name(usb_transfer_status_t st)
{
    switch (st) {
    case USB_TRANSFER_STATUS_COMPLETED: return "OK";
    case USB_TRANSFER_STATUS_ERROR:     return "ERROR";
    case USB_TRANSFER_STATUS_TIMED_OUT: return "TIMEOUT";
    case USB_TRANSFER_STATUS_CANCELED:  return "CANCELED";
    case USB_TRANSFER_STATUS_STALL:     return "STALL";
    case USB_TRANSFER_STATUS_OVERFLOW:  return "OVERFLOW";
    case USB_TRANSFER_STATUS_SKIPPED:   return "SKIPPED";
    case USB_TRANSFER_STATUS_NO_DEVICE: return "NO_DEVICE";
    default:                            return "?";
    }
}

static void str_desc_to_ascii(const usb_str_desc_t *d, char *out, size_t n)
{
    out[0] = 0;
    if (!d || d->bLength < 2) return;
    int cnt = (d->bLength - 2) / 2;
    size_t j = 0;
    for (int i = 0; i < cnt && j + 1 < n; i++) {
        uint16_t c = d->wData[i];
        out[j++] = (c >= 0x20 && c < 0x7F) ? (char)c : '?';
    }
    out[j] = 0;
}

static inline size_t round_up(size_t x, size_t m)
{
    return m ? ((x + m - 1) / m) * m : x;
}

// ---------------------------------------------------------------------------
// Endpoint-Wiederherstellung

static void free_cb(usb_transfer_t *t)
{
    usb_host_transfer_free(t);
}

// CLEAR_FEATURE(ENDPOINT_HALT) an das Gerät -> Data-Toggle wieder synchron
static void clear_halt_on_device(uint8_t ep)
{
    usb_transfer_t *t;
    if (usb_host_transfer_alloc(8, 0, &t) != ESP_OK) return;
    uint8_t *s = t->data_buffer;
    s[0] = 0x02; s[1] = 0x01; s[2] = 0; s[3] = 0; s[4] = ep; s[5] = 0; s[6] = 0; s[7] = 0;
    t->num_bytes = 8;
    t->device_handle = g_dev.hdl;
    t->bEndpointAddress = 0;
    t->callback = free_cb;
    t->timeout_ms = 1000;
    if (usb_host_transfer_submit_control(g_client, t) != ESP_OK) usb_host_transfer_free(t);
}

static void ep_reset(uint8_t ep)
{
    usb_host_endpoint_halt(g_dev.hdl, ep);
    usb_host_endpoint_flush(g_dev.hdl, ep);
    usb_host_endpoint_clear(g_dev.hdl, ep);
}

// ---------------------------------------------------------------------------
// Tastendrücke (Interrupt-IN)

static void in_submit(void);

static void in_cb(usb_transfer_t *t)
{
    g_in_pending = false;
    if (t->status == USB_TRANSFER_STATUS_COMPLETED) {
        if (t->actual_num_bytes > 0) {
            deck_ui_on_input(t->data_buffer, t->actual_num_bytes);   // Statusanzeige (Taste 8)
            cora_on_input(t->data_buffer, t->actual_num_bytes);      // an ScoreIn (nur nach Übergabe verbunden)
        }
        if (g_ready && !g_gone) in_submit();
    } else if (t->status != USB_TRANSFER_STATUS_CANCELED && t->status != USB_TRANSFER_STATUS_NO_DEVICE) {
        ESP_LOGW(TAG, "Tasten lesen: %s", status_name(t->status));
        count_error();
        g_in_reset = true;          // im usb_client_task zurücksetzen
    }
}

static void in_submit(void)
{
    if (!g_in_xfer || g_in_pending) return;
    g_in_xfer->num_bytes = g_in_len;
    if (usb_host_transfer_submit(g_in_xfer) == ESP_OK) {
        g_in_pending = true;
    } else {
        g_in_reset = true;
    }
}

// ---------------------------------------------------------------------------
// Anfragen von ScoreIn (Worker-Task, streng nacheinander)

typedef struct {
    SemaphoreHandle_t done;
    usb_transfer_status_t status;
    int  actual;
    bool abandoned;             // Worker wartet nicht mehr -> Callback räumt auf
} req_ctx_t;

static portMUX_TYPE g_ctx_mux = portMUX_INITIALIZER_UNLOCKED;

static void req_cb(usb_transfer_t *t)
{
    req_ctx_t *c = (req_ctx_t *)t->context;
    taskENTER_CRITICAL(&g_ctx_mux);
    bool abandoned = c->abandoned;
    c->status = t->status;
    c->actual = t->actual_num_bytes;
    taskEXIT_CRITICAL(&g_ctx_mux);
    if (abandoned) {
        vSemaphoreDelete(c->done);
        free(c);
        usb_host_transfer_free(t);
        g_worker_busy = false;
    } else {
        xSemaphoreGive(c->done);
    }
}

static void st_arrival(const deck_req_t *r);

bool deck_usb_request(deck_req_t *req)
{
    st_arrival(req);
    if (xQueueSend(g_req_q, req, pdMS_TO_TICKS(2000)) != pdTRUE) {
        ESP_LOGW(TAG, "Warteschlange voll, Anfrage verworfen");
        free(req->data);
        return false;
    }
    return true;
}

static void fill_setup(uint8_t *s, uint8_t bm, uint8_t req, uint16_t val, uint16_t idx, uint16_t len)
{
    s[0] = bm; s[1] = req;
    s[2] = val & 0xFF; s[3] = val >> 8;
    s[4] = idx & 0xFF; s[5] = idx >> 8;
    s[6] = len & 0xFF; s[7] = len >> 8;
}

static const char *req_name(deck_req_type_t t)
{
    switch (t) {
    case DECK_REQ_FEAT_GET: return "Feature lesen";
    case DECK_REQ_FEAT_SET: return "Feature setzen";
    default:                return "Bild/Output";
    }
}

static void drain_queue(void)
{
    deck_req_t r;
    while (xQueueReceive(g_req_q, &r, 0) == pdTRUE) {
        if (r.type == DECK_REQ_FEAT_GET) {
            cora_on_feature_result(r.conn_gen, r.msg_id, r.report_id, NULL, 0, false);
        }
        free(r.data);
    }
}

// Gerät nimmt Output-Reports per SET_REPORT nicht an -> dauerhaft Interrupt-OUT
static void out_ctrl_failed(void)
{
    if (g_out_intr_forced) return;
    g_out_intr_forced = true;
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "outintr", 1);
        nvs_commit(h);
        nvs_close(h);
    }
    ESP_LOGW(TAG, "Stream Deck nimmt Bilder per SET_REPORT nicht an -> wechsle dauerhaft auf "
                  "Interrupt-OUT und verbinde das Gerät neu");
    g_suspend = true;
    drain_queue();
    g_power_cycle = 1;
}

static void set_bulk_pref(bool on)
{
    g_bulk_pref = on;
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "outbulk", on ? 1 : 0);
        nvs_commit(h);
        nvs_close(h);
    }
    xSemaphoreTake(g_info_mutex, portMAX_DELAY);
    g_info.bulk_pref = on;
    xSemaphoreGive(g_info_mutex);
}

// Bulk-Übertragung klappt mit diesem Gerät nicht -> dauerhaft zurück auf Interrupt-OUT
static void out_bulk_failed(void)
{
    if (!g_dev.out_bulk || !g_bulk_pref) return;
    set_bulk_pref(false);
    ESP_LOGW(TAG, "Schneller Bildaufbau (Bulk) funktioniert mit diesem Stream Deck nicht -> "
                  "zurück auf Interrupt-OUT, Gerät wird neu verbunden");
    g_suspend = true;
    drain_queue();
    g_power_cycle = 1;
}

void deck_usb_set_fast(bool on)
{
    if (on == g_bulk_pref) return;
    set_bulk_pref(on);
    g_bulk_errors = 0;
    ESP_LOGI(TAG, "Schneller Bildaufbau %s -> Stream Deck wird neu verbunden", on ? "ein" : "aus");
    if (g_ready) {
        g_suspend = true;
        drain_queue();
        g_power_cycle = 1;
    }
}


// ---------------------------------------------------------------------------
// Überlappende Ausgabe: bis zu OUT_POOL Bild-Pakete gleichzeitig beim USB-Host.
// Der Host arbeitet sie in Reihenfolge ab; der ESP muss nicht nach jedem Paket
// auf die Bestätigung warten, bevor er das nächste vorbereitet.

#define OUT_POOL      3
#define OUT_POOL_BUF  1024

typedef struct {
    usb_transfer_t *t;
    volatile bool   busy;
    uint32_t conn_gen, msg_id;
    uint8_t  hid_op, report_id;
    bool     req_ack, image;
    uint16_t len;
} out_slot_t;

static out_slot_t        g_out[OUT_POOL];
static bool              g_out_pool_ok = false;
static SemaphoreHandle_t g_out_free;           // zählt freie Slots
static volatile int      g_out_inflight = 0;
static bool              g_pipe_pref = true;

// --- Messwerte ---------------------------------------------------------------
#define BURST_GAP_MS 300
static portMUX_TYPE g_st_mux = portMUX_INITIALIZER_UNLOCKED;
static struct {
    uint32_t images, bytes_total;
    // laufender Aufbau
    bool     active;
    int64_t  start_us, last_arrival_us, last_done_us;
    uint32_t keys, bytes;
    int64_t  busy_us, busy_since_us;
    // letzter abgeschlossener Aufbau
    uint16_t last_keys;
    uint32_t last_ms, last_usb_ms, last_kb, usb_kbs;
} g_st;

// im Lock aufrufen
static void st_finish_if_idle(int64_t now)
{
    if (g_st.active && g_out_inflight == 0 && now - g_st.last_arrival_us > BURST_GAP_MS * 1000 &&
        g_st.last_done_us >= g_st.last_arrival_us) {
        g_st.active = false;
        if (g_st.keys) {
            g_st.last_keys = g_st.keys;
            g_st.last_ms = (uint32_t)((g_st.last_done_us - g_st.start_us) / 1000);
            g_st.last_usb_ms = (uint32_t)(g_st.busy_us / 1000);
            g_st.last_kb = (g_st.bytes + 512) / 1024;
            g_st.usb_kbs = g_st.busy_us > 0 ? (uint32_t)((uint64_t)g_st.bytes * 1000000ULL / 1024 / g_st.busy_us) : 0;
        }
    }
}

// Bild-Paket von ScoreIn angekommen (Report 0x02 0x07)
static void st_arrival(const deck_req_t *r)
{
    if (r->type != DECK_REQ_OUT || r->len < 4 || !r->data || r->data[0] != 0x02 || r->data[1] != 0x07) return;
    int64_t now = esp_timer_get_time();
    taskENTER_CRITICAL(&g_st_mux);
    st_finish_if_idle(now);
    if (!g_st.active) {
        g_st.active = true;
        g_st.start_us = now;
        g_st.keys = 0; g_st.bytes = 0; g_st.busy_us = 0;
        g_st.last_done_us = now;
        g_st.busy_since_us = now;
    }
    g_st.last_arrival_us = now;
    taskEXIT_CRITICAL(&g_st_mux);
}

static void st_busy_begin(void)
{
    taskENTER_CRITICAL(&g_st_mux);
    if (g_out_inflight++ == 0) g_st.busy_since_us = esp_timer_get_time();
    taskEXIT_CRITICAL(&g_st_mux);
}

static void st_busy_end(bool image, bool last_page, uint32_t bytes, bool ok)
{
    int64_t now = esp_timer_get_time();
    taskENTER_CRITICAL(&g_st_mux);
    if (--g_out_inflight == 0 && g_st.active) g_st.busy_us += now - g_st.busy_since_us;
    if (ok && image) {
        g_st.bytes_total += bytes;
        if (last_page) g_st.images++;
        if (g_st.active) {
            g_st.bytes += bytes;
            if (last_page) g_st.keys++;
            g_st.last_done_us = now;
        }
    }
    taskEXIT_CRITICAL(&g_st_mux);
}

void deck_usb_get_stats(deck_usb_stats_t *o)
{
    memset(o, 0, sizeof(*o));
    taskENTER_CRITICAL(&g_st_mux);
    st_finish_if_idle(esp_timer_get_time());
    o->images = g_st.images;
    o->kbytes = g_st.bytes_total / 1024;
    o->last_keys = g_st.last_keys;
    o->last_ms = g_st.last_ms;
    o->last_usb_ms = g_st.last_usb_ms;
    o->last_kb = g_st.last_kb;
    o->usb_kbs = g_st.usb_kbs;
    taskEXIT_CRITICAL(&g_st_mux);
    o->pipe_pref = g_pipe_pref;
    o->depth = (g_pipe_pref && g_out_pool_ok && g_dev.out_ep && !g_dev.out_ctrl) ? OUT_POOL : 1;
}

static void out_pool_cb(usb_transfer_t *t)
{
    out_slot_t *s = (out_slot_t *)t->context;
    bool ok = t->status == USB_TRANSFER_STATUS_COMPLETED;
    if (!ok) {
        ESP_LOGW(TAG, "Bild/Output %s (ID 0x%02x, %u Bytes): %s", g_dev.out_bulk ? "per Bulk-OUT" : "per Interrupt-OUT",
                 s->report_id, (unsigned)s->len, status_name(t->status));
        count_error();
        if (t->status != USB_TRANSFER_STATUS_NO_DEVICE && t->status != USB_TRANSFER_STATUS_CANCELED) {
            g_out_reset = true;
            if (g_dev.out_bulk && ++g_bulk_errors >= 3) out_bulk_failed();
        }
    } else {
        g_bulk_errors = 0;
    }
    bool last_page = s->image && t->num_bytes >= 4 && t->data_buffer[3] != 0;
    uint32_t conn_gen = s->conn_gen, msg_id = s->msg_id;
    uint8_t hid_op = s->hid_op;
    bool req_ack = s->req_ack, image = s->image;
    uint16_t len = s->len;
    s->busy = false;
    st_busy_end(image, last_page, len, ok);
    xSemaphoreGive(g_out_free);
    cora_on_write_done(conn_gen, msg_id, hid_op, req_ack, ok);
}

static void out_pool_init(void)
{
    g_out_free = xSemaphoreCreateCounting(OUT_POOL, OUT_POOL);
    for (int i = 0; i < OUT_POOL; i++) {
        if (usb_host_transfer_alloc(OUT_POOL_BUF, 0, &g_out[i].t) != ESP_OK) return;
        g_out[i].t->callback = out_pool_cb;
        g_out[i].t->context = &g_out[i];
    }
    g_out_pool_ok = true;
}

// Wartet, bis alle Bild-Pakete erledigt sind (vor Control-Übertragungen)
static bool out_wait_idle(int ms)
{
    int64_t until = esp_timer_get_time() + (int64_t)ms * 1000;
    while (g_out_inflight > 0) {
        if (esp_timer_get_time() > until) return false;
        vTaskDelay(1);
    }
    return true;
}

// Bild-Paket über den Pool senden. false = normalen Weg nehmen.
static bool out_pipelined(deck_req_t *r)
{
    if (!g_out_pool_ok || r->len > OUT_POOL_BUF || r->len == 0) return false;
    int depth = g_pipe_pref ? OUT_POOL : 1;
    // freien Slot holen; hängt der Endpoint, zurücksetzen lassen
    int64_t until = esp_timer_get_time() + (int64_t)OUT_WAIT_MS * 1000;
    bool reset_done = false;
    while (1) {
        if (g_out_inflight < depth && xSemaphoreTake(g_out_free, pdMS_TO_TICKS(5)) == pdTRUE) break;
        if (!g_ready || g_gone || g_suspend) {
            free(r->data); r->data = NULL;
            return true;
        }
        if (esp_timer_get_time() > until) {
            if (reset_done) {
                ESP_LOGE(TAG, "Bild/Output: keine Antwort vom Gerät");
                count_error();
                if (g_dev.out_bulk) out_bulk_failed();
                free(r->data); r->data = NULL;
                cora_on_write_done(r->conn_gen, r->msg_id, r->hid_op, r->req_ack, false);
                return true;
            }
            g_out_reset = true;                       // Endpoint zurücksetzen (bricht hängende Pakete ab)
            reset_done = true;
            until = esp_timer_get_time() + (int64_t)CTRL_WAIT_MS * 1000;
        }
        if (g_out_inflight >= depth) vTaskDelay(1);
    }
    out_slot_t *s = NULL;
    for (int i = 0; i < OUT_POOL; i++) if (!g_out[i].busy) { s = &g_out[i]; break; }
    if (!s) {                                         // sollte nicht vorkommen
        xSemaphoreGive(g_out_free);
        return false;
    }
    s->busy = true;
    s->conn_gen = r->conn_gen; s->msg_id = r->msg_id; s->hid_op = r->hid_op; s->req_ack = r->req_ack;
    s->report_id = r->data[0]; s->len = r->len;
    s->image = r->len >= 4 && r->data[0] == 0x02 && r->data[1] == 0x07;
    memcpy(s->t->data_buffer, r->data, r->len);
    free(r->data); r->data = NULL;
    s->t->num_bytes = s->len;
    s->t->device_handle = g_dev.hdl;
    s->t->bEndpointAddress = g_dev.out_ep;
    s->t->timeout_ms = 1000;
    st_busy_begin();
    if (usb_host_transfer_submit(s->t) != ESP_OK) {
        ESP_LOGW(TAG, "Bild/Output: Übertragung nicht möglich");
        count_error();
        g_out_reset = true;
        s->busy = false;
        st_busy_end(false, false, 0, false);
        xSemaphoreGive(g_out_free);
        cora_on_write_done(s->conn_gen, s->msg_id, s->hid_op, s->req_ack, false);
    }
    return true;
}

void deck_usb_set_pipelining(bool on)
{
    g_pipe_pref = on;
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READWRITE, &h) == ESP_OK) {
        nvs_set_u8(h, "outpipe", on ? 1 : 0);
        nvs_commit(h);
        nvs_close(h);
    }
    ESP_LOGI(TAG, "Überlappende USB-Übertragung %s", on ? "ein" : "aus");
}

static void worker_task(void *arg)
{
    deck_req_t r;
    while (1) {
        xQueueReceive(g_req_q, &r, portMAX_DELAY);

        if (!g_ready || g_gone || g_suspend) {
            if (r.type == DECK_REQ_FEAT_GET) {
                cora_on_feature_result(r.conn_gen, r.msg_id, r.report_id, NULL, 0, false);
            }
            free(r.data);
            continue;
        }

        bool ctrl = true;
        size_t data_len;
        if (r.type == DECK_REQ_FEAT_GET) data_len = FEATURE_GET_LEN;
        else data_len = r.len;
        if (r.type == DECK_REQ_OUT && !g_dev.out_ctrl) ctrl = false;

        // Bild-Pakete überlappend senden; Control-Übertragungen erst, wenn alle Bilder raus sind
        if (r.type == DECK_REQ_OUT && !ctrl) {
            if (out_pipelined(&r)) continue;
        } else {
            out_wait_idle(CTRL_WAIT_MS);
        }

        usb_transfer_t *t;
        size_t buf = ctrl ? 8 + data_len : (data_len ? data_len : 1);
        if (usb_host_transfer_alloc(buf, 0, &t) != ESP_OK) {
            free(r.data);
            continue;
        }
        uint8_t *b = t->data_buffer;
        switch (r.type) {
        case DECK_REQ_FEAT_GET:     // GET_REPORT(Feature, id)
            fill_setup(b, 0xA1, 0x01, (0x03 << 8) | r.report_id, g_dev.hid_intf, FEATURE_GET_LEN);
            break;
        case DECK_REQ_FEAT_SET:     // SET_REPORT(Feature, id)
            fill_setup(b, 0x21, 0x09, (0x03 << 8) | r.data[0], g_dev.hid_intf, r.len);
            memcpy(b + 8, r.data, r.len);
            break;
        case DECK_REQ_OUT:
            if (ctrl) {             // SET_REPORT(Output, id)
                fill_setup(b, 0x21, 0x09, (0x02 << 8) | r.data[0], g_dev.hid_intf, r.len);
                memcpy(b + 8, r.data, r.len);
            } else {
                memcpy(b, r.data, r.len);
            }
            break;
        }
        if (r.type != DECK_REQ_FEAT_GET && r.len) r.report_id = r.data[0];
        free(r.data);
        r.data = NULL;

        req_ctx_t *c = calloc(1, sizeof(req_ctx_t));
        c->done = xSemaphoreCreateBinary();
        t->num_bytes = ctrl ? (int)(8 + data_len) : (int)data_len;
        t->device_handle = g_dev.hdl;
        t->bEndpointAddress = ctrl ? 0 : g_dev.out_ep;
        t->callback = req_cb;
        t->context = c;
        t->timeout_ms = 1000;

        g_worker_busy = true;
        esp_err_t err = ctrl ? usb_host_transfer_submit_control(g_client, t) : usb_host_transfer_submit(t);
        bool ok = false;
        int actual = 0;
        if (err != ESP_OK) {
            ESP_LOGW(TAG, "Übertragung nicht möglich: %s", esp_err_to_name(err));
            count_error();
            if (!ctrl) g_out_reset = true;
            vSemaphoreDelete(c->done);
            free(c);
            usb_host_transfer_free(t);
            g_worker_busy = false;
        } else {
            bool got = xSemaphoreTake(c->done, pdMS_TO_TICKS(ctrl ? CTRL_WAIT_MS : OUT_WAIT_MS));
            if (!got && !ctrl) {
                // Interrupt-OUT hängt -> Endpoint zurücksetzen lassen, dann weiter warten
                g_out_reset = true;
                got = xSemaphoreTake(c->done, pdMS_TO_TICKS(CTRL_WAIT_MS));
            }
            if (got) {
                ok = c->status == USB_TRANSFER_STATUS_COMPLETED;
                actual = c->actual;
                if (ok && !ctrl) g_bulk_errors = 0;
                if (!ok) {
                    ESP_LOGW(TAG, "%s %s (ID 0x%02x, %u Bytes): %s", req_name(r.type),
                             ctrl ? "per EP0" : g_dev.out_bulk ? "per Bulk-OUT" : "per Interrupt-OUT", r.report_id, (unsigned)data_len,
                             status_name(c->status));
                    count_error();
                    if (!ctrl && c->status != USB_TRANSFER_STATUS_NO_DEVICE) {
                        g_out_reset = true;
                        if (g_dev.out_bulk && ++g_bulk_errors >= 3) out_bulk_failed();
                    }
                    if (ctrl && r.type == DECK_REQ_OUT && c->status == USB_TRANSFER_STATUS_STALL) out_ctrl_failed();
                }
                if (r.type == DECK_REQ_FEAT_GET) {
                    int n = actual > 8 ? actual - 8 : 0;
                    cora_on_feature_result(r.conn_gen, r.msg_id, r.report_id, b + 8, n, ok && n > 0);
                } else {
                    cora_on_write_done(r.conn_gen, r.msg_id, r.hid_op, r.req_ack, ok);
                }
                vSemaphoreDelete(c->done);
                free(c);
                usb_host_transfer_free(t);
                g_worker_busy = false;
            } else {
                // Transfer hängt weiter: Callback räumt später auf
                ESP_LOGE(TAG, "%s %s (ID 0x%02x, %u Bytes): keine Antwort vom Gerät", req_name(r.type),
                         ctrl ? "per EP0" : g_dev.out_bulk ? "per Bulk-OUT" : "per Interrupt-OUT", r.report_id, (unsigned)data_len);
                count_error();
                taskENTER_CRITICAL(&g_ctx_mux);
                c->abandoned = true;
                taskEXIT_CRITICAL(&g_ctx_mux);
                if (r.type == DECK_REQ_FEAT_GET) {
                    cora_on_feature_result(r.conn_gen, r.msg_id, r.report_id, NULL, 0, false);
                }
                if (!ctrl && g_dev.out_bulk) {
                    out_bulk_failed();
                } else if (ctrl && r.type == DECK_REQ_OUT) {
                    out_ctrl_failed();
                } else if (ctrl) {
                    // Control-Kanal blockiert -> Gerät neu verbinden
                    ESP_LOGW(TAG, "Control-Kanal blockiert -> Stream Deck wird neu verbunden");
                    g_suspend = true;
                    drain_queue();
                    g_power_cycle = 1;
                }
                // g_worker_busy bleibt true, bis der Callback kommt
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Gerät öffnen / schließen

static void open_device(uint8_t addr)
{
    memset(&g_dev, 0, sizeof(g_dev));
    if (usb_host_device_open(g_client, addr, &g_dev.hdl) != ESP_OK) {
        ESP_LOGE(TAG, "Gerät %u konnte nicht geöffnet werden", addr);
        g_dev.hdl = NULL;
        return;
    }

    usb_device_info_t info;
    const usb_device_desc_t *dd;
    const usb_config_desc_t *cd;
    if (usb_host_device_info(g_dev.hdl, &info) != ESP_OK ||
        usb_host_get_device_descriptor(g_dev.hdl, &dd) != ESP_OK ||
        usb_host_get_active_config_descriptor(g_dev.hdl, &cd) != ESP_OK) {
        usb_host_device_close(g_client, g_dev.hdl);
        g_dev.hdl = NULL;
        return;
    }
    g_dev.desc = *dd;
    g_dev.speed = (info.speed == USB_SPEED_LOW) ? 1 : (info.speed == USB_SPEED_FULL) ? 2 : 3;

    // Konfiguration durchlaufen: erstes HID-Interface mit seinen Interrupt-Endpoints
    const uint8_t *p = (const uint8_t *)cd;
    int total = cd->wTotalLength, off = 0;
    int cur_alt = 0, cur_intf = -1, cur_class = 0;
    bool have_hid = false;
    while (off + 2 <= total) {
        uint8_t len = p[off], type = p[off + 1];
        if (len < 2 || off + len > total) break;
        if (type == USB_B_DESCRIPTOR_TYPE_INTERFACE && len >= 9) {
            const usb_intf_desc_t *id = (const usb_intf_desc_t *)(p + off);
            cur_alt = id->bAlternateSetting;
            cur_intf = id->bInterfaceNumber;
            cur_class = id->bInterfaceClass;
            if (cur_alt == 0 && g_dev.num_intf < MAX_INTF) g_dev.intf_num[g_dev.num_intf++] = cur_intf;
            if (cur_alt == 0 && cur_class == 0x03 && !have_hid) {
                have_hid = true;
                g_dev.hid_intf = cur_intf;
            }
        } else if (type == USB_B_DESCRIPTOR_TYPE_ENDPOINT && len >= 7 && cur_alt == 0 &&
                   have_hid && cur_intf == g_dev.hid_intf) {
            const usb_ep_desc_t *ed = (const usb_ep_desc_t *)(p + off);
            uint8_t ep = ed->bEndpointAddress;
            uint16_t mps = ed->wMaxPacketSize & 0x7FF;
            if ((ed->bmAttributes & 0x03) == 0x03) {    // Interrupt
                ESP_LOGI(TAG, "  EP 0x%02x mps=%u", ep, mps);
                if (g_dev.speed != 3 && mps > 64) {
                    // Workaround: Full-Speed erlaubt max. 64 Byte
                    ((usb_ep_desc_t *)ed)->wMaxPacketSize = 64;
                    mps = 64;
                    g_dev.patched = true;
                    ESP_LOGW(TAG, "  EP 0x%02x: Paketgröße auf 64 Byte begrenzt (Full-Speed)", ep);
                }
                if ((ep & 0x80) && !g_dev.in_ep) { g_dev.in_ep = ep; g_dev.in_mps = mps; }
                if (!(ep & 0x80) && !g_dev.out_ep) {
                    g_dev.out_ep = ep; g_dev.out_mps = mps;
                    if (g_dev.speed != 3 && g_bulk_pref) {
                        // Schneller Bildaufbau: Endpoint als Bulk betreiben (siehe oben)
                        ((usb_ep_desc_t *)ed)->bmAttributes = (ed->bmAttributes & ~0x03) | 0x02;
                        g_dev.out_bulk = true;
                        ESP_LOGI(TAG, "  EP 0x%02x: schneller Bildaufbau (Bulk statt Interrupt)", ep);
                    }
                }
            }
        }
        off += len;
    }

    if (!have_hid || !g_dev.in_ep) {
        ESP_LOGW(TAG, "Kein HID-Gerät mit Eingabe-Endpoint – wird nicht unterstützt");
        usb_host_device_close(g_client, g_dev.hdl);
        memset(&g_dev, 0, sizeof(g_dev));
        return;
    }

#ifdef CONFIG_BRIDGE_OUT_SET_REPORT
    g_dev.out_ctrl = !g_dev.out_ep || (g_dev.patched && !g_out_intr_forced && !g_dev.out_bulk);
#else
    g_dev.out_ctrl = !g_dev.out_ep;
#endif

    esp_err_t err = usb_host_interface_claim(g_client, g_dev.hdl, g_dev.hid_intf, 0);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "HID-Interface nicht beanspruchbar: %s", esp_err_to_name(err));
        usb_host_device_close(g_client, g_dev.hdl);
        memset(&g_dev, 0, sizeof(g_dev));
        return;
    }
    for (int i = 0; i < g_dev.num_intf; i++) g_dev.claimed[i] = g_dev.intf_num[i] == g_dev.hid_intf;

    g_in_len = round_up(IN_LEN, g_dev.in_mps);
    if (usb_host_transfer_alloc(g_in_len, 0, &g_in_xfer) != ESP_OK) {
        usb_host_interface_release(g_client, g_dev.hdl, g_dev.hid_intf);
        usb_host_device_close(g_client, g_dev.hdl);
        memset(&g_dev, 0, sizeof(g_dev));
        return;
    }
    g_in_xfer->device_handle = g_dev.hdl;
    g_in_xfer->bEndpointAddress = g_dev.in_ep;
    g_in_xfer->callback = in_cb;
    g_in_xfer->context = NULL;

    xSemaphoreTake(g_info_mutex, portMAX_DELAY);
    uint32_t errs = g_info.usb_errors;
    memset(&g_info, 0, sizeof(g_info));
    g_info.usb_errors = errs;
    g_info.vid = dd->idVendor;
    g_info.pid = dd->idProduct;
    g_info.bcd_device = dd->bcdDevice;
    g_info.speed = g_dev.speed;
    g_info.workaround = g_dev.patched;
    g_info.out_mode = g_dev.out_ctrl ? 0 : g_dev.out_bulk ? 2 : 1;
    g_info.bulk_pref = g_bulk_pref;
    g_bulk_errors = 0;
    str_desc_to_ascii(info.str_desc_manufacturer, g_info.manufacturer, sizeof(g_info.manufacturer));
    str_desc_to_ascii(info.str_desc_product, g_info.product, sizeof(g_info.product));
    str_desc_to_ascii(info.str_desc_serial_num, g_info.serial, sizeof(g_info.serial));
    g_info.ready = true;
    xSemaphoreGive(g_info_mutex);

    ESP_LOGI(TAG, "Stream Deck bereit: %s %s (VID=%04x PID=%04x, SN %s), Bilder per %s",
             g_info.manufacturer, g_info.product, dd->idVendor, dd->idProduct, g_info.serial,
             g_dev.out_ctrl ? "SET_REPORT" : g_dev.out_bulk ? "Bulk-OUT (schnell)" : "Interrupt-OUT");

    g_suspend = false;
    g_ready = true;
    in_submit();
    cora_on_usb_change();
}

static void close_device(void)
{
    if (g_in_xfer) {
        usb_host_transfer_free(g_in_xfer);
        g_in_xfer = NULL;
    }
    usb_host_interface_release(g_client, g_dev.hdl, g_dev.hid_intf);
    usb_host_device_close(g_client, g_dev.hdl);
    memset(&g_dev, 0, sizeof(g_dev));
    ESP_LOGI(TAG, "Stream Deck geschlossen");
}

static void client_event_cb(const usb_host_client_event_msg_t *msg, void *arg)
{
    if (msg->event == USB_HOST_CLIENT_EVENT_NEW_DEV) g_new_addr = msg->new_dev.address;
    else if (msg->event == USB_HOST_CLIENT_EVENT_DEV_GONE) g_gone = true;
}

static void usb_lib_task(void *arg)
{
    TaskHandle_t parent = (TaskHandle_t)arg;
    usb_host_config_t cfg = { .skip_phy_setup = false, .intr_flags = ESP_INTR_FLAG_LEVEL1 };
    ESP_ERROR_CHECK(usb_host_install(&cfg));
    xTaskNotifyGive(parent);
    while (1) {
        uint32_t flags;
        usb_host_lib_handle_events(portMAX_DELAY, &flags);
        if (flags & USB_HOST_LIB_EVENT_FLAGS_NO_CLIENTS) usb_host_device_free_all();
    }
}

static void usb_client_task(void *arg)
{
    bool gone_flushed = false;
    while (1) {
        usb_host_client_handle_events(g_client, pdMS_TO_TICKS(20));

        // USB-Port aus- und wieder einschalten (Gerät meldet sich neu an)
        if (g_power_cycle == 1) {
            ESP_LOGW(TAG, "USB-Port wird aus- und wieder eingeschaltet");
            usb_host_lib_set_root_port_power(false);
            g_power_cycle = 2;
        } else if (g_power_cycle == 2 && !g_dev.hdl) {
            vTaskDelay(pdMS_TO_TICKS(300));
            usb_host_lib_set_root_port_power(true);
            g_power_cycle = 0;
        }

        if (g_new_addr) {
            uint8_t a = g_new_addr;
            g_new_addr = 0;
            if (!g_dev.hdl) {
                ESP_LOGI(TAG, "Neues USB-Gerät an Adresse %u", a);
                open_device(a);
            }
        }

        if (g_dev.hdl && g_gone) {
            if (g_ready) {
                ESP_LOGW(TAG, "Stream Deck abgezogen");
                g_ready = false;
                xSemaphoreTake(g_info_mutex, portMAX_DELAY);
                g_info.ready = false;
                xSemaphoreGive(g_info_mutex);
                cora_on_usb_change();
            }
            if (!gone_flushed) {
                usb_host_endpoint_halt(g_dev.hdl, g_dev.in_ep);
                usb_host_endpoint_flush(g_dev.hdl, g_dev.in_ep);
                if (g_dev.out_ep) {
                    usb_host_endpoint_halt(g_dev.hdl, g_dev.out_ep);
                    usb_host_endpoint_flush(g_dev.hdl, g_dev.out_ep);
                }
                gone_flushed = true;
            }
            if (!g_in_pending && !g_worker_busy && g_out_inflight == 0) {
                close_device();
                g_gone = false;
                gone_flushed = false;
            }
            continue;
        } else if (g_gone && !g_dev.hdl) {
            g_gone = false;
        }

        if (g_ready && g_in_reset) {
            g_in_reset = false;
            ep_reset(g_dev.in_ep);
            clear_halt_on_device(g_dev.in_ep);
            ESP_LOGI(TAG, "Eingabe-Endpoint zurückgesetzt");
        }
        if (g_ready && g_out_reset && g_dev.out_ep) {
            g_out_reset = false;
            ep_reset(g_dev.out_ep);
            clear_halt_on_device(g_dev.out_ep);
            ESP_LOGI(TAG, "Ausgabe-Endpoint zurückgesetzt");
        }
        if (g_ready && !g_in_pending) in_submit();
    }
}

void deck_usb_start(void)
{
    g_info_mutex = xSemaphoreCreateMutex();
    g_req_q = xQueueCreate(REQ_QUEUE_LEN, sizeof(deck_req_t));
    nvs_handle_t h;
    if (nvs_open("cfg", NVS_READONLY, &h) == ESP_OK) {
        uint8_t v = 0;
        if (nvs_get_u8(h, "outintr", &v) == ESP_OK) g_out_intr_forced = v != 0;
        if (nvs_get_u8(h, "outbulk", &v) == ESP_OK) g_bulk_pref = v != 0;
        if (nvs_get_u8(h, "outpipe", &v) == ESP_OK) g_pipe_pref = v != 0;
        nvs_close(h);
    }
    if (g_out_intr_forced) ESP_LOGI(TAG, "Bilder werden per Interrupt-OUT gesendet (gespeicherte Einstellung)");
    g_info.bulk_pref = g_bulk_pref;
    ESP_LOGI(TAG, "Schneller Bildaufbau (Bulk-OUT): %s", g_bulk_pref ? "ein" : "aus");

    xTaskCreatePinnedToCore(usb_lib_task, "usb_lib", 4096, xTaskGetCurrentTaskHandle(), 20, NULL, 0);
    ulTaskNotifyTake(pdTRUE, portMAX_DELAY);

    usb_host_client_config_t ccfg = {
        .is_synchronous = false,
        .max_num_event_msg = 8,
        .async = { .client_event_callback = client_event_cb, .callback_arg = NULL },
    };
    ESP_ERROR_CHECK(usb_host_client_register(&ccfg, &g_client));
    out_pool_init();
    ESP_LOGI(TAG, "Überlappende USB-Übertragung: %s", g_pipe_pref ? "ein (3 Pakete)" : "aus");

    xTaskCreatePinnedToCore(usb_client_task, "usb_client", 6144, NULL, 19, NULL, 0);
    xTaskCreatePinnedToCore(worker_task, "deck_worker", 4096, NULL, 15, NULL, 1);
}
