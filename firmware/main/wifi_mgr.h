#pragma once
#include <stdbool.h>
#include "esp_err.h"
#include "esp_wifi.h"

#define WIFI_MAX_NETS 8

typedef struct {
    bool has_credentials;
    int  saved_count;
    bool sta_connected;
    bool ap_active;
    char sta_ssid[33];      // aktuell verwendetes WLAN
    char sta_ip[16];
    int  sta_rssi;
    char ap_ssid[33];
    char ap_ip[16];
    char hostname[33];
} wifi_status_t;

typedef struct {
    bool ok;                // gespeichert
    bool restart;           // Neustart nötig (Hostname geändert)
} wifi_add_result_t;

// WLAN starten: gespeicherte WLANs aus NVS, sonst Setup-Hotspot
void wifi_mgr_start(void);

void wifi_mgr_get_status(wifi_status_t *out);

// Netzwerke suchen. Liefert Anzahl oder -1 bei Fehler.
int wifi_mgr_scan(wifi_ap_record_t *out, int max);

// WLAN hinzufügen bzw. Passwort aktualisieren und damit verbinden.
// ok=false, wenn bereits WIFI_MAX_NETS WLANs gespeichert sind.
wifi_add_result_t wifi_mgr_add(const char *ssid, const char *pass, const char *host);

// Ein gespeichertes WLAN löschen. false, wenn nicht gefunden.
bool wifi_mgr_remove(const char *ssid);

// Gespeicherte SSIDs auflisten; *active = Index des verbundenen WLANs oder -1
int wifi_mgr_list(char ssids[][33], int max, int *active);

// ALLE WLAN-Daten löschen (wirksam nach Neustart)
void wifi_mgr_forget(void);

// Neustart nach delay_ms (damit HTTP-Antwort noch rausgeht)
void wifi_mgr_restart_later(int delay_ms);
