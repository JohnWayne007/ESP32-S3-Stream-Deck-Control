#pragma once
// Verbindung zum PC-Helper (streamdeck-helper.ps1) auf dem ScoreIn-PC:
// Lautstärke abfragen und stellen. Die IP des PCs kommt aus der ScoreIn-
// Verbindung zum Dock (der PC, auf dem ScoreIn läuft).
#include <stdbool.h>
#include <stddef.h>

#define HELPER_DEFAULT_PORT 8765

typedef struct {
    bool configured;        // Schlüssel eingetragen
    bool ip_known;          // PC-IP bekannt (ScoreIn war verbunden)
    char ip[16];
    int  port;
    bool reachable;         // letzte Abfrage erfolgreich
    int  volume;            // 0..100
    bool muted;
    char state[96];         // Klartext für das Webinterface
} helper_status_t;

// ScoreIn über den Windows-Helper (ab 2.0) mit dem eingestellten Spiel starten
typedef enum { SI_IDLE, SI_SENDING, SI_RUNNING, SI_DONE, SI_ERROR } scorein_phase_t;
typedef struct {
    scorein_phase_t phase;
    int  minutes;           // angeforderte Halbzeitlänge
    int  elapsed_s;         // seit dem Tastendruck
    int  age_s;             // seit Ende (SI_DONE/SI_ERROR)
    char msg[160];          // Meldung des Helpers bzw. Fehler
} helper_scorein_t;

// Hallen-TV über den Windows-Helper (ab 2.4): Sprecher an/aus (XL: Taste 15)
// Schaltflächen der Seite /service (ab Helper 2.5), Reihenfolge wie auf der Webseite
#define HALL_BTN_COUNT 10
#define HALL_TOGGLES   4            // die ersten vier sind Umschalter mit Zustand
typedef struct {
    const char *id;         // für /halltv/press?id=…
    const char *l1, *l2;    // Beschriftung der Kachel (2 Zeilen)
    bool confirm;           // nur mit zweitem Druck
} hall_btn_t;
extern const hall_btn_t HALL_BTNS[HALL_BTN_COUNT];

typedef struct {
    bool setup;             // Helper kennt das Hallen-TV (Adresse + Token eingetragen, Helper ab 2.4)
    bool ok;                // letzte Abfrage erfolgreich
    bool busy;              // Schaltbefehl läuft
    int  speaker;           // 1 an, 0 aus, -1 unbekannt
    char err[80];           // letzter Fehler
    int  tog[HALL_TOGGLES]; // Umschalter: 1 grün (an), 0 rot (aus), -1 unbekannt
    int  press_idx;         // Schaltfläche, die gerade gesendet wird (-1 = keine)
    int  res_idx;           // zuletzt gesendete Schaltfläche (-1 = keine)
    bool res_ok;
    int  res_age_s;         // seit dem Ergebnis
    char res_msg[80];
} helper_hall_t;

void helper_get_hall(helper_hall_t *out);
void helper_hall_toggle(void);                       // Sprecher umschalten (an <-> aus)
void helper_hall_press(int idx);                     // Schaltfläche HALL_BTNS[idx] drücken (bestätigt)

void helper_start(void);
void helper_scorein_start(int minutes);              // false wenn schon einer läuft -> ignoriert
void helper_get_scorein(helper_scorein_t *out);
void helper_get_status(helper_status_t *out);

// Befehl an den Helper: "mute", "down", "up", "max" (wird im Hintergrund gesendet)
void helper_cmd(const char *cmd);

// Beliebige Anfrage an den Helper (GET /<cmd>&key=…); body zeigt in resp auf den JSON-Text.
// Blockiert bis tmo_s Sekunden – nur aus Hintergrund-Tasks aufrufen.
bool helper_request(const char *cmd, char *resp, size_t resplen, char **body, char *err, size_t errlen, int tmo_s);

// Einstellungen (NVS "helper"): Schlüssel und Port
bool helper_set_config(const char *key, int port, char *err, size_t errlen);
void helper_get_config(char *key, size_t keylen, int *port);
