// Schnittstelle zwischen dem Netzwerk-Teil (cora_server.c) und dem
// USB-Teil (deck_usb.c). Der USB-Teil spricht das Stream Deck als HID-Gerät an,
// der Netzwerk-Teil gibt sich gegenüber ScoreIn als Elgato Network Dock aus.
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>

// ---- vom USB-Teil bereitgestellt ------------------------------------------

typedef struct {
    bool     ready;             // Stream Deck angeschlossen und betriebsbereit
    uint16_t vid;
    uint16_t pid;
    uint16_t bcd_device;
    uint8_t  speed;             // 1=Low, 2=Full, 3=High
    bool     workaround;        // Full-Speed-Paketgrößen-Workaround aktiv
    uint8_t  out_mode;          // Bildübertragung: 0 SET_REPORT, 1 Interrupt-OUT, 2 Bulk-OUT (schnell)
    bool     bulk_pref;         // Option "schneller Bildaufbau" eingeschaltet
    char     manufacturer[64];
    char     product[64];
    char     serial[64];
    uint32_t usb_errors;
} deck_usb_info_t;

typedef enum {
    DECK_REQ_OUT,               // Output-Report (z.B. Tastenbild), data[0] = Report-ID
    DECK_REQ_FEAT_SET,          // Feature-Report setzen, data[0] = Report-ID
    DECK_REQ_FEAT_GET,          // Feature-Report lesen (report_id)
} deck_req_type_t;

typedef struct {
    deck_req_type_t type;
    uint32_t conn_gen;          // Verbindungs-Generation (für Antworten)
    uint32_t msg_id;            // CORA message id (für Antworten)
    uint8_t  hid_op;
    bool     req_ack;           // Client möchte ein ACK
    uint8_t  report_id;         // für FEAT_GET
    uint16_t len;
    uint8_t *data;              // malloc; gehört nach deck_usb_request() dem USB-Teil
} deck_req_t;

void deck_usb_start(void);
void deck_usb_get_info(deck_usb_info_t *out);
// Übergibt eine Anfrage an den USB-Teil (Reihenfolge bleibt erhalten).
// false = verworfen (data wurde freigegeben).
bool deck_usb_request(deck_req_t *req);

// Messwerte zum Bildaufbau (für das Webinterface)
typedef struct {
    uint32_t images;            // Tastenbilder seit Start
    uint32_t kbytes;            // KB über USB seit Start
    uint16_t last_keys;         // letzter Bildaufbau: Anzahl Tastenbilder
    uint32_t last_ms;           // letzter Bildaufbau: Dauer gesamt (erstes Paket von ScoreIn bis letzte USB-Bestätigung)
    uint32_t last_usb_ms;       // davon USB beschäftigt
    uint32_t last_kb;           // übertragene KB
    uint32_t usb_kbs;           // USB-Durchsatz während des letzten Aufbaus (KB/s)
    uint8_t  depth;             // gleichzeitige USB-Übertragungen (1 = nacheinander)
    bool     pipe_pref;         // Option "überlappende Übertragung"
} deck_usb_stats_t;
void deck_usb_get_stats(deck_usb_stats_t *out);

// Option "überlappende USB-Übertragung": bis zu 3 Bild-Pakete gleichzeitig unterwegs
void deck_usb_set_pipelining(bool on);

// Option "schneller Bildaufbau": Ausgabe-Endpoint als Bulk statt Interrupt betreiben
// (bei Full-Speed bis ~10x schneller). Speichert in NVS und verbindet das Deck neu.
void deck_usb_set_fast(bool on);
const char *deck_usb_model_name(uint16_t vid, uint16_t pid);

// ---- vom Netzwerk-Teil bereitgestellt (Aufrufe aus dem USB-Teil) -----------

void cora_on_input(const uint8_t *data, size_t len);
void cora_on_feature_result(uint32_t conn_gen, uint32_t msg_id, uint8_t report_id,
                            const uint8_t *data, size_t len, bool ok);
void cora_on_write_done(uint32_t conn_gen, uint32_t msg_id, uint8_t hid_op, bool req_ack, bool ok);
void cora_on_usb_change(void);
