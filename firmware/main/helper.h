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
typedef struct {
    bool setup;             // Helper kennt das Hallen-TV (Adresse + Token eingetragen, Helper ab 2.4)
    bool ok;                // letzte Abfrage erfolgreich
    bool busy;              // Schaltbefehl läuft
    int  speaker;           // 1 an, 0 aus, -1 unbekannt
    char err[80];           // letzter Fehler
} helper_hall_t;

void helper_get_hall(helper_hall_t *out);
void helper_hall_toggle(void);                       // Sprecher umschalten (an <-> aus)

void helper_start(void);
void helper_scorein_start(int minutes);              // false wenn schon einer läuft -> ignoriert
void helper_get_scorein(helper_scorein_t *out);
void helper_get_status(helper_status_t *out);

// Befehl an den Helper: "mute", "down", "up", "max" (wird im Hintergrund gesendet)
void helper_cmd(const char *cmd);

// Einstellungen (NVS "helper"): Schlüssel und Port
bool helper_set_config(const char *key, int port, char *err, size_t errlen);
void helper_get_config(char *key, size_t keylen, int *port);
