#pragma once
// LED-Wand (Novastar VX400): Presets mit Namen lesen und laden – ab Firmware 2.15 über den PC-Helper
// (ab 2.7: /nova/status, /nova/preset, /nova/black). Der ESP spricht den VX400 nicht mehr selbst an.
// Dieselbe Task holt die Einstellungen aus dem Helper (/config), z. B. die eigene Spielzeit.
#include <stdbool.h>
#include <stddef.h>

#define NOVA_MAX         8                   // Tasten 17–24
#define NOVA_DEFAULT_URL "http://10.20.10.76:19999/web/unico/unicos/index.html"

typedef struct {
    char guid[40];
    int  serial;
    char name[40];
    bool active;                             // läuft gerade (Programm)
    int  eff_type, eff_time;
} nova_preset_t;

typedef struct {
    bool enabled;
    char host[64];
    int  port;
    bool reachable;                          // letzte Abfrage erfolgreich
    bool ever;                               // schon einmal gelesen (Liste ist gültig)
    int  count;                              // Presets auf dem Gerät (max. NOVA_MAX angezeigt)
    int  total;                              // tatsächliche Anzahl auf dem Gerät
    nova_preset_t p[NOVA_MAX];
    int  loading;                            // Index, der gerade geladen wird, sonst -1
    int  result;                             // letztes Laden: 1 ok, -1 Fehler, 0 nichts
    int  result_idx;
    int  result_age_s;
    char state[120];                         // Klartext
    int  black;                              // LED-Wand schwarz (FTB): 1 ja, 0 nein, -1 unbekannt
    bool black_busy;                         // Schwarz/Hell wird gerade geschaltet
    int  black_result;                       // letztes Schalten: 1 ok, -1 Fehler, 0 nichts
    int  black_age_s;
    char black_err[100];
    // ab Helper 3.1: Modus der LED-Taste (Taste 24) – "on", "off", "auto"; "" = älterer Helper (Taste „Schwarz“)
    char mode[8];
    bool auto_avail;                         // „automatisch schwarz“ im Helper aktiviert
    int  auto_min;                           // eingestellte Minuten, angezeigt als „Auto (15 Min.)“
} nova_status_t;

void novastar_start(void);
void novastar_get(nova_status_t *out);
// Preset mit Index idx (0..count-1) laden; false wenn gerade eines lädt oder idx ungültig
bool novastar_apply(int idx);
// Taste 24: mit Helper ab 3.1 An → Aus → Auto → An (/nova/mode?set=next), sonst Schwarz/Hell (FTB);
// false wenn nicht möglich
bool novastar_black_toggle(void);
// Einstellungen: ein/aus (NVS "nova"); die Adresse steht im PC-Helper (url wird nur angezeigt)
bool novastar_set_config(bool enabled, const char *url, char *err, size_t errlen);
void novastar_get_config(bool *enabled, char *url, size_t urllen);

// Eigene Spielzeit (Taste „2 × N“), gespeichert im PC-Helper: 0 = noch unbekannt
int  cfg_gamemin_remote(void);
// Neue eigene Spielzeit an den Helper schicken (im Hintergrund)
void cfg_gamemin_push(int m);
