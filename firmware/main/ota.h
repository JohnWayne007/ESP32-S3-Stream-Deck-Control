#pragma once
#include <stdbool.h>
#include "esp_http_server.h"

typedef struct {
    char version[32];
    char project[32];
    char build_date[16];
    char build_time[16];
    char idf_version[32];
    char partition[17];
    bool pending_verify;   // neue Firmware läuft, aber noch nicht bestätigt
} ota_info_t;

// Registriert POST /api/ota (Rohdaten der .bin-Datei als Body)
void ota_register(httpd_handle_t srv);

void ota_get_info(ota_info_t *out);

// Neue Firmware als funktionsfähig bestätigen (verhindert Rückfall)
void ota_mark_valid(void);
