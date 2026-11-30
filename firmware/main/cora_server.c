// Nachbildung eines Elgato "Stream Deck Network Dock" (CORA-Protokoll über TCP)
//
// Protokoll (abgeleitet aus @elgato-stream-deck/tcp, MIT-Lizenz):
//   Jede Nachricht: 16-Byte-Header + Nutzdaten
//     0..3   Magic 43 93 8A 41
//     4..5   Flags (LE): 0x8000 VERBATIM (für das Stream Deck), 0x4000 REQ_ACK,
//                        0x0200 ACK_NAK, 0x0100 RESULT
//     6      HID-Op: 0 = write (Output-Report), 1 = send feature, 2 = get feature
//     7      reserviert
//     8..11  Message-ID (LE)
//     12..15 Länge der Nutzdaten (LE)
//
//   Primärer Port (5343) = das Dock selbst:
//     GET [03 80] -> Dock-Info (VID 0x0FD9, PID 0xFFFF an Offset 12/14)
//     GET [03 1C] -> Info zum angeschlossenen Stream Deck (Antwort beginnt 01 0B,
//                    Byte 4 = 02 wenn verbunden, VID@26, PID@28, Serien-Nr.@94,
//                    TCP-Port des Stream Decks @126)
//     GET [03 83] Firmware, [03 84] Seriennummer, [03 85] MAC
//     Ein-/Ausstecken wird unaufgefordert mit einer 01-0B-Nachricht gemeldet.
//   Sekundärer Port (5344) = das angeschlossene Stream Deck:
//     VERBATIM-Nachrichten = unveränderte HID-Reports (wie über USB)
//     Tastendrücke: Input-Report (beginnt mit 01) als Nutzdaten
//   Keepalive: Gerät sendet regelmäßig Nutzdaten 01 0A ..., Byte 5 =
//   Verbindungsnummer; der Client antwortet mit ACK_NAK [03 1A nr].
//   Der Client gilt erst nach dem ersten Keepalive als verbunden und trennt nach
//   5 s ohne Daten.

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/semphr.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "lwip/sockets.h"
#include "cora_server.h"
#include "deck_backend.h"
#include "deck_ui.h"

static const char *TAG = "dock";

#define CORA_HDR_LEN        16
#define CORA_MAX_PAYLOAD    8192
#define KEEPALIVE_US        (1500 * 1000)

#define F_VERBATIM  0x8000
#define F_REQ_ACK   0x4000
#define F_ACK_NAK   0x0200
#define F_RESULT    0x0100

#define OP_WRITE        0x00
#define OP_SEND_REPORT  0x01
#define OP_GET_REPORT   0x02

#define ELGATO_VID          0x0FD9
#define DOCK_TCP_PID        0xFFFF
#define FEATURE_LEN         32

static const uint8_t CORA_MAGIC[4] = { 0x43, 0x93, 0x8A, 0x41 };

enum { PRI = 0, SEC = 1 };

typedef struct {
    int      sock;
    uint8_t *rx;
    size_t   rx_len;
    uint32_t gen;
    uint8_t  conn_no;
    int64_t  last_ka;
    char     ip[16];
} conn_t;

static conn_t   s_conn[2] = { { .sock = -1 }, { .sock = -1 } };
static int      s_listen[2] = { -1, -1 };
static uint16_t s_port;
static char     s_serial[32];
static uint8_t  s_mac[6];
static uint32_t s_gen_counter = 0;
static uint32_t s_msg_id = 1;
static uint32_t s_messages = 0;
static volatile bool s_usb_changed = false;
static volatile bool s_kick = false;
static SemaphoreHandle_t s_tx;
static uint8_t  s_txbuf[CORA_HDR_LEN + 1100];

static inline void put16(uint8_t *p, uint16_t v) { p[0] = v & 0xFF; p[1] = v >> 8; }
static inline void put32(uint8_t *p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
static inline uint16_t get16(const uint8_t *p) { return p[0] | (p[1] << 8); }
static inline uint32_t get32(const uint8_t *p) { return p[0] | (p[1] << 8) | (p[2] << 16) | ((uint32_t)p[3] << 24); }

// ---------------------------------------------------------------------------
// Senden

static bool send_all(int s, const uint8_t *p, size_t n)
{
    while (n) {
        int r = send(s, p, n, 0);
        if (r <= 0) return false;
        p += r;
        n -= r;
    }
    return true;
}

// Sendet eine CORA-Nachricht auf Verbindung idx. gen != 0: nur wenn die
// Verbindung noch dieselbe ist.
static void cora_send(int idx, uint32_t gen, uint16_t flags, uint8_t op, uint32_t msg_id,
                      const uint8_t *payload, size_t len)
{
    xSemaphoreTake(s_tx, portMAX_DELAY);
    conn_t *c = &s_conn[idx];
    if (c->sock >= 0 && (gen == 0 || gen == c->gen)) {
        uint8_t *h = s_txbuf;
        memcpy(h, CORA_MAGIC, 4);
        put16(h + 4, flags);
        h[6] = op;
        h[7] = 0;
        put32(h + 8, msg_id);
        put32(h + 12, len);
        bool ok;
        if (len <= sizeof(s_txbuf) - CORA_HDR_LEN) {
            if (len) memcpy(h + CORA_HDR_LEN, payload, len);
            ok = send_all(c->sock, h, CORA_HDR_LEN + len);
        } else {
            ok = send_all(c->sock, h, CORA_HDR_LEN) && send_all(c->sock, payload, len);
        }
        if (!ok) {
            ESP_LOGW(TAG, "Senden an %s fehlgeschlagen", c->ip);
            shutdown(c->sock, SHUT_RDWR);
        }
    }
    xSemaphoreGive(s_tx);
}

static void send_keepalive(int idx)
{
    uint8_t p[32] = { 0 };
    p[0] = 0x01;
    p[1] = 0x0A;
    p[2] = 0x03;                // Datenlänge (neuere Firmware: inkl. Endpoint-Typ)
    p[5] = s_conn[idx].conn_no; // Verbindungsnummer
    p[6] = idx == PRI ? 0x00 : 0x01;
    cora_send(idx, 0, F_REQ_ACK, OP_WRITE, s_msg_id++, p, sizeof(p));
}

static void build_child_info(uint8_t *b /* 128 Byte */)
{
    deck_usb_info_t i;
    deck_usb_get_info(&i);
    memset(b, 0, 128);
    b[0] = 0x01;
    b[1] = 0x0B;
    // Das Stream Deck wird ScoreIn erst gemeldet, wenn es übergeben wurde
    // (Taste 8 "ScoreIn starten"); bis dahin zeigt der ESP den Status an.
    if (i.ready && deck_ui_handed_over()) {
        b[4] = 0x02;            // Gerät verbunden
        put16(b + 26, i.vid);
        put16(b + 28, i.pid);
        size_t n = strnlen(i.serial, 31);
        memcpy(b + 94, i.serial, n);
        put16(b + 126, s_port + CORA_SECONDARY_OFFSET);
    }
}

// Antwort auf eine "Host"-Abfrage [03 xx] (nicht VERBATIM)
static void handle_host_query(int idx, uint32_t msg_id, uint8_t q)
{
    if (q == 0x1C) {
        uint8_t b[128];
        build_child_info(b);
        cora_send(idx, 0, F_RESULT, OP_GET_REPORT, msg_id, b, sizeof(b));
        return;
    }
    if (idx != PRI) return;     // Folgende Abfragen beantwortet nur das Dock

    uint8_t r[FEATURE_LEN] = { 0x03, q };
    switch (q) {
    case 0x80:                  // Geräteinfo des Docks
        put16(r + 12, ELGATO_VID);
        put16(r + 14, DOCK_TCP_PID);
        break;
    case 0x83:                  // Firmware-Version (ASCII ab Byte 8)
        memcpy(r + 8, "1.00.000", 8);
        break;
    case 0x84: {                // Seriennummer
        size_t n = strnlen(s_serial, FEATURE_LEN - 4);
        r[3] = n;
        memcpy(r + 4, s_serial, n);
        break;
    }
    case 0x85:                  // MAC-Adresse ab Byte 4
        memcpy(r + 4, s_mac, 6);
        break;
    default:
        return;                 // unbekannt -> keine Antwort
    }
    cora_send(idx, 0, F_RESULT, OP_GET_REPORT, msg_id, r, sizeof(r));
}

static void handle_message(int idx, uint16_t flags, uint8_t op, uint32_t msg_id,
                           const uint8_t *p, size_t n)
{
    s_messages++;
    if (flags & F_ACK_NAK) return;          // z.B. Keepalive-Bestätigung
    bool verbatim = flags & F_VERBATIM;

    if (op == OP_GET_REPORT) {
        if (!verbatim) {
            if (n >= 2 && p[0] == 0x03) handle_host_query(idx, msg_id, p[1]);
            return;
        }
        // Feature-Report des Stream Decks lesen – nur auf dem Stream-Deck-Port.
        // Auf dem Dock-Port darf hier NICHT geantwortet werden, sonst hält der
        // Client das Dock für ein Stream Deck.
        if (idx != SEC || n < 1) return;
        uint8_t id = p[0];
        if (id == 0xA1) return;             // nur Stream Deck Mini
        deck_usb_info_t i;
        deck_usb_get_info(&i);
        if (!i.ready || !deck_ui_handed_over()) return;
        if (id == 0x08) {
            // Nur zur Typ-Erkennung (Dock oder Stream Deck) – sofort antworten
            uint8_t r[FEATURE_LEN] = { 0x08 };
            cora_send(SEC, 0, F_VERBATIM | F_RESULT, OP_GET_REPORT, msg_id, r, sizeof(r));
            return;
        }
        deck_req_t req = {
            .type = DECK_REQ_FEAT_GET, .conn_gen = s_conn[SEC].gen, .msg_id = msg_id,
            .hid_op = op, .report_id = id,
        };
        deck_usb_request(&req);
        return;
    }

    if ((op == OP_SEND_REPORT || op == OP_WRITE) && verbatim && idx == SEC && n > 0 && deck_ui_handed_over()) {
        size_t len = n;
        if (op == OP_SEND_REPORT && len < FEATURE_LEN) len = FEATURE_LEN;  // Feature-Reports auffüllen
        uint8_t *d = calloc(1, len);
        if (!d) return;
        memcpy(d, p, n);
        deck_req_t req = {
            .type = op == OP_WRITE ? DECK_REQ_OUT : DECK_REQ_FEAT_SET,
            .conn_gen = s_conn[SEC].gen, .msg_id = msg_id, .hid_op = op,
            .req_ack = (flags & F_REQ_ACK) != 0, .len = len, .data = d,
        };
        deck_usb_request(&req);
        return;
    }
    // Alles andere (z.B. Befehle an das Dock selbst) ignorieren
}

// ---------------------------------------------------------------------------
// Rückmeldungen aus dem USB-Teil

void cora_on_input(const uint8_t *data, size_t len)
{
    if (s_conn[SEC].sock < 0) return;
    cora_send(SEC, 0, F_VERBATIM, OP_WRITE, 0, data, len);
}

void cora_on_feature_result(uint32_t gen, uint32_t msg_id, uint8_t report_id,
                            const uint8_t *data, size_t len, bool ok)
{
    uint8_t r[64] = { report_id };
    size_t n = FEATURE_LEN;
    if (ok && len > 0) {
        if (data[0] == report_id) {
            n = len > sizeof(r) ? sizeof(r) : len;
            memcpy(r, data, n);
        } else {                            // Report ohne ID geliefert -> ID voranstellen
            n = len + 1 > sizeof(r) ? sizeof(r) : len + 1;
            memcpy(r + 1, data, n - 1);
        }
    }
    cora_send(SEC, gen, F_VERBATIM | F_RESULT, OP_GET_REPORT, msg_id, r, n);
}

void cora_on_write_done(uint32_t gen, uint32_t msg_id, uint8_t hid_op, bool req_ack, bool ok)
{
    if (!req_ack) return;
    cora_send(SEC, gen, F_VERBATIM | F_ACK_NAK, hid_op, msg_id, NULL, 0);
}

void cora_on_usb_change(void)
{
    s_usb_changed = true;
}

// ---------------------------------------------------------------------------
// Verbindungen

static void conn_close(int idx)
{
    xSemaphoreTake(s_tx, portMAX_DELAY);
    conn_t *c = &s_conn[idx];
    if (c->sock >= 0) {
        close(c->sock);
        ESP_LOGI(TAG, "%s: %s getrennt", idx == PRI ? "Dock-Port" : "Stream-Deck-Port", c->ip);
    }
    c->sock = -1;
    c->rx_len = 0;
    c->ip[0] = 0;
    xSemaphoreGive(s_tx);
}

static void conn_accept(int idx)
{
    struct sockaddr_in peer;
    socklen_t pl = sizeof(peer);
    int s = accept(s_listen[idx], (struct sockaddr *)&peer, &pl);
    if (s < 0) return;

    char ip[16];
    inet_ntoa_r(peer.sin_addr, ip, sizeof(ip));

    if (idx == SEC) {
        deck_usb_info_t i;
        deck_usb_get_info(&i);
        if (!i.ready || !deck_ui_handed_over()) {
            ESP_LOGW(TAG, "Stream-Deck-Port: %s abgewiesen (%s)", ip,
                     i.ready ? "Statusanzeige aktiv, Taste 8 startet ScoreIn" : "kein Stream Deck angeschlossen");
            close(s);
            return;
        }
    }

    int one = 1;
    setsockopt(s, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
    setsockopt(s, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
    struct timeval tv = { .tv_sec = 2, .tv_usec = 0 };
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    if (s_conn[idx].sock >= 0) {
        ESP_LOGI(TAG, "Neue Verbindung ersetzt die bisherige");
        conn_close(idx);
    }

    xSemaphoreTake(s_tx, portMAX_DELAY);
    conn_t *c = &s_conn[idx];
    c->sock = s;
    c->rx_len = 0;
    c->gen = ++s_gen_counter;
    c->conn_no = (uint8_t)(c->gen & 0xFF);
    c->last_ka = esp_timer_get_time();
    snprintf(c->ip, sizeof(c->ip), "%s", ip);
    xSemaphoreGive(s_tx);

    ESP_LOGI(TAG, "%s: Verbindung von %s", idx == PRI ? "Dock-Port" : "Stream-Deck-Port", ip);
    send_keepalive(idx);        // Client meldet sich erst nach dem ersten Keepalive als verbunden
}

static bool conn_receive(int idx)
{
    conn_t *c = &s_conn[idx];
    size_t cap = CORA_HDR_LEN + CORA_MAX_PAYLOAD;
    if (c->rx_len >= cap) return false;
    int r = recv(c->sock, c->rx + c->rx_len, cap - c->rx_len, 0);
    if (r <= 0) return false;
    c->rx_len += r;

    while (c->rx_len >= 4) {
        // Magic suchen
        size_t m = 0;
        while (m + 4 <= c->rx_len && memcmp(c->rx + m, CORA_MAGIC, 4) != 0) m++;
        if (m + 4 > c->rx_len) {
            // keine Magic: die letzten 3 Bytes behalten
            size_t keep = c->rx_len < 3 ? c->rx_len : 3;
            memmove(c->rx, c->rx + c->rx_len - keep, keep);
            c->rx_len = keep;
            return true;
        }
        if (m > 0) {
            memmove(c->rx, c->rx + m, c->rx_len - m);
            c->rx_len -= m;
        }
        if (c->rx_len < CORA_HDR_LEN) return true;
        uint32_t plen = get32(c->rx + 12);
        if (plen > CORA_MAX_PAYLOAD) {
            ESP_LOGW(TAG, "Nachricht zu groß (%lu Bytes)", (unsigned long)plen);
            return false;
        }
        if (c->rx_len < CORA_HDR_LEN + plen) return true;

        handle_message(idx, get16(c->rx + 4), c->rx[6], get32(c->rx + 8), c->rx + CORA_HDR_LEN, plen);

        size_t used = CORA_HDR_LEN + plen;
        memmove(c->rx, c->rx + used, c->rx_len - used);
        c->rx_len -= used;
    }
    return true;
}

static int make_listener(uint16_t port)
{
    int s = socket(AF_INET, SOCK_STREAM, IPPROTO_IP);
    if (s < 0) return -1;
    int one = 1;
    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    struct sockaddr_in a = {
        .sin_family = AF_INET,
        .sin_port = htons(port),
        .sin_addr.s_addr = htonl(INADDR_ANY),
    };
    if (bind(s, (struct sockaddr *)&a, sizeof(a)) != 0 || listen(s, 2) != 0) {
        close(s);
        return -1;
    }
    return s;
}

static void server_task(void *arg)
{
    s_listen[PRI] = make_listener(s_port);
    s_listen[SEC] = make_listener(s_port + CORA_SECONDARY_OFFSET);
    if (s_listen[PRI] < 0 || s_listen[SEC] < 0) {
        ESP_LOGE(TAG, "Ports %u/%u konnten nicht geöffnet werden", s_port, s_port + CORA_SECONDARY_OFFSET);
        vTaskDelete(NULL);
        return;
    }
    ESP_LOGI(TAG, "Network Dock bereit: Port %u (Dock) und %u (Stream Deck)",
             s_port, s_port + CORA_SECONDARY_OFFSET);

    while (1) {
        fd_set rf;
        FD_ZERO(&rf);
        int maxfd = -1;
        for (int i = 0; i < 2; i++) {
            FD_SET(s_listen[i], &rf);
            if (s_listen[i] > maxfd) maxfd = s_listen[i];
            if (s_conn[i].sock >= 0) {
                FD_SET(s_conn[i].sock, &rf);
                if (s_conn[i].sock > maxfd) maxfd = s_conn[i].sock;
            }
        }
        struct timeval tv = { .tv_sec = 0, .tv_usec = 100000 };
        int n = select(maxfd + 1, &rf, NULL, NULL, &tv);

        if (n > 0) {
            for (int i = 0; i < 2; i++) {
                if (s_conn[i].sock >= 0 && FD_ISSET(s_conn[i].sock, &rf)) {
                    if (!conn_receive(i)) conn_close(i);
                }
                if (FD_ISSET(s_listen[i], &rf)) conn_accept(i);
            }
        }

        if (s_kick) {
            s_kick = false;
            conn_close(SEC);
            conn_close(PRI);
        }

        if (s_usb_changed) {
            s_usb_changed = false;
            deck_usb_info_t i;
            deck_usb_get_info(&i);
            if (!i.ready || !deck_ui_handed_over()) conn_close(SEC);
            // Ein-/Ausstecken an den Client melden
            uint8_t b[128];
            build_child_info(b);
            cora_send(PRI, 0, 0, OP_GET_REPORT, 0, b, sizeof(b));
        }

        int64_t now = esp_timer_get_time();
        for (int i = 0; i < 2; i++) {
            if (s_conn[i].sock >= 0 && now - s_conn[i].last_ka >= KEEPALIVE_US) {
                s_conn[i].last_ka = now;
                send_keepalive(i);
            }
        }
    }
}

// ---------------------------------------------------------------------------

void cora_server_start(uint16_t port, const char *dock_serial, const uint8_t mac[6])
{
    s_port = port;
    snprintf(s_serial, sizeof(s_serial), "%s", dock_serial);
    memcpy(s_mac, mac, 6);
    s_tx = xSemaphoreCreateMutex();
    for (int i = 0; i < 2; i++) {
        s_conn[i].rx = malloc(CORA_HDR_LEN + CORA_MAX_PAYLOAD);
    }
    xTaskCreate(server_task, "dock_srv", 6144, NULL, 10, NULL);
}

void cora_server_get_status(cora_status_t *o)
{
    memset(o, 0, sizeof(*o));
    xSemaphoreTake(s_tx, portMAX_DELAY);
    o->port = s_port;
    o->primary_connected = s_conn[PRI].sock >= 0;
    o->secondary_connected = s_conn[SEC].sock >= 0;
    snprintf(o->primary_ip, sizeof(o->primary_ip), "%s", s_conn[PRI].ip);
    snprintf(o->secondary_ip, sizeof(o->secondary_ip), "%s", s_conn[SEC].ip);
    o->messages = s_messages;
    xSemaphoreGive(s_tx);
}

void cora_server_disconnect_all(void)
{
    s_kick = true;
}
