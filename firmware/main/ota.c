// Firmware-Update über das Webinterface (OTA)
//  - POST /api/ota mit der App-Datei (build/streamdeck_usbip.bin) als Body
//  - Prüft Image-Header (ESP32-S3) und Projektname, schreibt in die freie
//    OTA-Partition, prüft die Prüfsumme und startet neu
//  - Rückfallschutz: Die neue Firmware muss sich nach dem Start bestätigen
//    (ota_mark_valid). Stürzt sie vorher ab, startet der Bootloader die alte.

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include "esp_log.h"
#include "esp_ota_ops.h"
#include "esp_app_desc.h"
#include "esp_app_format.h"
#include "esp_partition.h"
#include "wifi_mgr.h"
#include "ota.h"

static const char *TAG = "ota";

#define CHUNK 4096

static volatile bool s_busy = false;

static esp_err_t reply(httpd_req_t *r, bool ok, const char *msg)
{
    char buf[256];
    // msg enthält nur eigene Texte/Projektnamen ohne Anführungszeichen
    snprintf(buf, sizeof(buf), "{\"ok\":%s,\"%s\":\"%s\"}",
             ok ? "true" : "false", ok ? "version" : "error", msg);
    if (!ok) httpd_resp_set_status(r, "400 Bad Request");
    httpd_resp_set_type(r, "application/json");
    httpd_resp_set_hdr(r, "Connection", "close");
    return httpd_resp_sendstr(r, buf);
}

// Liest genau 'want' Bytes (mit Wiederholung bei Timeout). <0 bei Fehler.
static int recv_full(httpd_req_t *r, char *buf, size_t want)
{
    size_t got = 0;
    int timeouts = 0;
    while (got < want) {
        int n = httpd_req_recv(r, buf + got, want - got);
        if (n == HTTPD_SOCK_ERR_TIMEOUT && ++timeouts < 5) continue;
        if (n <= 0) return -1;
        got += n;
    }
    return got;
}

static void drain(httpd_req_t *r, char *buf, size_t remaining)
{
    while (remaining > 0) {
        size_t want = remaining > CHUNK ? CHUNK : remaining;
        if (recv_full(r, buf, want) < 0) return;
        remaining -= want;
    }
}

static void sanitize(char *s)
{
    for (; *s; s++) if (*s == '"' || *s == '\\' || (unsigned char)*s < 0x20) *s = '?';
}

static esp_err_t h_ota(httpd_req_t *r)
{
    if (s_busy) return reply(r, false, "Es läuft bereits ein Update");

    char q[32] = { 0 }, val[8] = { 0 };
    bool force = httpd_req_get_url_query_str(r, q, sizeof(q)) == ESP_OK &&
                 httpd_query_key_value(q, "force", val, sizeof(val)) == ESP_OK &&
                 val[0] == '1';

    const esp_partition_t *part = esp_ota_get_next_update_partition(NULL);
    if (!part) {
        return reply(r, false, "Keine OTA-Partition vorhanden - Firmware einmal per USB mit neuer Partitionstabelle flashen");
    }
    size_t total = r->content_len;
    if (total < 1024) return reply(r, false, "Datei zu klein - ist das die richtige .bin?");
    if (total > part->size) return reply(r, false, "Datei zu groß für die OTA-Partition");

    char *buf = malloc(CHUNK);
    if (!buf) return reply(r, false, "Zu wenig Speicher");

    s_busy = true;
    esp_ota_handle_t h = 0;
    bool begun = false;
    size_t done = 0;     // geschrieben
    size_t rcvd = 0;     // empfangen
    char msg[160] = { 0 };
    char newver[33] = { 0 };

    ESP_LOGI(TAG, "Update gestartet: %u Bytes -> Partition '%s'", (unsigned)total, part->label);

    while (done < total) {
        size_t want = total - done > CHUNK ? CHUNK : total - done;
        if (recv_full(r, buf, want) < 0) {
            snprintf(msg, sizeof(msg), "Übertragung abgebrochen");
            rcvd = total;   // Verbindung kaputt, nichts mehr lesen
            break;
        }
        rcvd += want;

        if (!begun) {
            const size_t desc_off = sizeof(esp_image_header_t) + sizeof(esp_image_segment_header_t);
            if (want < desc_off + sizeof(esp_app_desc_t)) {
                snprintf(msg, sizeof(msg), "Datei ungültig");
                break;
            }
            const esp_image_header_t *ih = (const esp_image_header_t *)buf;
            if (ih->magic != ESP_IMAGE_HEADER_MAGIC) {
                snprintf(msg, sizeof(msg), "Keine ESP-Firmware. Bitte build/streamdeck_usbip.bin verwenden");
                break;
            }
            if (ih->chip_id != ESP_CHIP_ID_ESP32S3) {
                snprintf(msg, sizeof(msg), "Firmware ist nicht für ESP32-S3 gebaut");
                break;
            }
            const esp_app_desc_t *nd = (const esp_app_desc_t *)(buf + desc_off);
            if (nd->magic_word != ESP_APP_DESC_MAGIC_WORD) {
                snprintf(msg, sizeof(msg), "Keine App-Firmware (bootloader.bin oder merged.bin?)");
                break;
            }
            const esp_app_desc_t *cur = esp_app_get_description();
            char proj[33] = { 0 };
            memcpy(proj, nd->project_name, sizeof(nd->project_name) < 32 ? sizeof(nd->project_name) : 32);
            sanitize(proj);
            if (!force && strncmp(nd->project_name, cur->project_name, sizeof(nd->project_name)) != 0) {
                snprintf(msg, sizeof(msg), "Firmware gehört zu einem anderen Projekt (%.40s)", proj);
                break;
            }
            memcpy(newver, nd->version, sizeof(newver) - 1);
            sanitize(newver);
            ESP_LOGI(TAG, "Neue Firmware: %s %s (aktuell %s)", proj, newver, cur->version);

            esp_err_t err = esp_ota_begin(part, OTA_WITH_SEQUENTIAL_WRITES, &h);
            if (err != ESP_OK) {
                snprintf(msg, sizeof(msg), "esp_ota_begin: %s", esp_err_to_name(err));
                break;
            }
            begun = true;
        }

        esp_err_t err = esp_ota_write(h, buf, want);
        if (err != ESP_OK) {
            snprintf(msg, sizeof(msg), "Schreiben fehlgeschlagen: %s", esp_err_to_name(err));
            break;
        }
        done += want;
    }

    if (!msg[0]) {
        esp_err_t err = esp_ota_end(h);
        begun = false;
        if (err == ESP_ERR_OTA_VALIDATE_FAILED) {
            snprintf(msg, sizeof(msg), "Prüfung fehlgeschlagen - Datei beschädigt oder unvollständig");
        } else if (err != ESP_OK) {
            snprintf(msg, sizeof(msg), "esp_ota_end: %s", esp_err_to_name(err));
        } else if ((err = esp_ota_set_boot_partition(part)) != ESP_OK) {
            snprintf(msg, sizeof(msg), "Boot-Partition setzen: %s", esp_err_to_name(err));
        }
    }

    if (msg[0]) {
        if (begun) esp_ota_abort(h);
        // Restliche Daten lesen, damit der Browser die Fehlermeldung sicher erhält
        if (rcvd < total) drain(r, buf, total - rcvd);
        free(buf);
        s_busy = false;
        ESP_LOGE(TAG, "Update fehlgeschlagen: %s", msg);
        return reply(r, false, msg);
    }

    free(buf);
    ESP_LOGI(TAG, "Update erfolgreich, Neustart ...");
    reply(r, true, newver);
    wifi_mgr_restart_later(1500);
    return ESP_OK;
}

void ota_register(httpd_handle_t srv)
{
    const httpd_uri_t u = { .uri = "/api/ota", .method = HTTP_POST, .handler = h_ota };
    httpd_register_uri_handler(srv, &u);
}

void ota_get_info(ota_info_t *o)
{
    memset(o, 0, sizeof(*o));
    const esp_app_desc_t *d = esp_app_get_description();
    snprintf(o->version, sizeof(o->version), "%.31s", d->version);
    snprintf(o->project, sizeof(o->project), "%.31s", d->project_name);
    snprintf(o->build_date, sizeof(o->build_date), "%.15s", d->date);
    snprintf(o->build_time, sizeof(o->build_time), "%.15s", d->time);
    snprintf(o->idf_version, sizeof(o->idf_version), "%.31s", d->idf_ver);
    const esp_partition_t *run = esp_ota_get_running_partition();
    if (run) {
        snprintf(o->partition, sizeof(o->partition), "%.16s", run->label);
        esp_ota_img_states_t st;
        o->pending_verify = esp_ota_get_state_partition(run, &st) == ESP_OK &&
                            st == ESP_OTA_IMG_PENDING_VERIFY;
    }
}

void ota_mark_valid(void)
{
    const esp_partition_t *run = esp_ota_get_running_partition();
    esp_ota_img_states_t st;
    if (run && esp_ota_get_state_partition(run, &st) == ESP_OK && st == ESP_OTA_IMG_PENDING_VERIFY) {
        if (esp_ota_mark_app_valid_cancel_rollback() == ESP_OK) {
            ESP_LOGI(TAG, "Neue Firmware als funktionsfähig bestätigt");
        }
    }
}
