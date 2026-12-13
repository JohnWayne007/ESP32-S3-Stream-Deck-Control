#pragma once
// LED-Wand (Novastar VX400): Presets mit Namen lesen und laden – über die Schnittstelle der
// VX400-Weboberfläche (Port 19999), wie die Tablet-App „ScoreIn Helper“ ab 4.8.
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
} nova_status_t;

void novastar_start(void);
void novastar_get(nova_status_t *out);
// Preset mit Index idx (0..count-1) laden; false wenn gerade eines lädt oder idx ungültig
bool novastar_apply(int idx);
// LED-Wand schwarz schalten bzw. wieder hell (FTB); false wenn nicht möglich
bool novastar_black_toggle(void);
// Einstellungen (NVS "nova"): ein/aus und Adresse (Weboberfläche oder IP)
bool novastar_set_config(bool enabled, const char *url, char *err, size_t errlen);
void novastar_get_config(bool *enabled, char *url, size_t urllen);
