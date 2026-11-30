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

void helper_start(void);
void helper_get_status(helper_status_t *out);

// Befehl an den Helper: "mute", "down", "up", "max" (wird im Hintergrund gesendet)
void helper_cmd(const char *cmd);

// Einstellungen (NVS "helper"): Schlüssel und Port
bool helper_set_config(const char *key, int port, char *err, size_t errlen);
void helper_get_config(char *key, size_t keylen, int *port);
