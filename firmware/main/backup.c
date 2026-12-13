// Sicherung/Wiederherstellung der Einstellungen
//
// Format:
// {"type":"streamdeck-dock-backup","format":1,"firmware":"2.2.0",
//  "nvs":{"wifi":{"n":{"u8":2},"s0":{"str":"MeinWLAN"},…},"cfg":{…},"helper":{…}}}

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <inttypes.h>
#include "esp_log.h"
#include "nvs.h"
#include "nvs_flash.h"
#include "json_lite.h"
#include "backup.h"

static const char *TAG = "backup";

static const char *const NAMESPACES[] = { "wifi", "cfg", "helper", "nova", NULL };

typedef struct { char *buf; size_t len, cap; bool fail; } sb_t;

static void sb_put(sb_t *b, const char *s, size_t n)
{
    if (b->fail) return;
    if (b->len + n + 1 > b->cap) {
        size_t nc = b->cap * 2 + n + 256;
        char *nb = realloc(b->buf, nc);
        if (!nb) { b->fail = true; return; }
        b->buf = nb; b->cap = nc;
    }
    memcpy(b->buf + b->len, s, n);
    b->len += n;
    b->buf[b->len] = 0;
}

static void sb_str(sb_t *b, const char *s) { sb_put(b, s, strlen(s)); }

static void sb_json(sb_t *b, const char *s)
{
    size_t n = strlen(s) * 6 + 3;
    char *t = malloc(n);
    if (!t) { b->fail = true; return; }
    size_t l = json_escape(s, t, n);
    sb_put(b, t, l);
    free(t);
}

char *backup_export(const char *fw_version, size_t *len)
{
    sb_t b = { 0 };
    sb_str(&b, "{\"type\":\"streamdeck-dock-backup\",\"format\":1,\"firmware\":");
    sb_json(&b, fw_version ? fw_version : "");
    sb_str(&b, ",\"hinweis\":\"Enthaelt WLAN-Passwoerter und den Helper-Schluessel im Klartext\",\"nvs\":{");
    for (int ns = 0; NAMESPACES[ns]; ns++) {
        if (ns) sb_str(&b, ",");
        sb_json(&b, NAMESPACES[ns]);
        sb_str(&b, ":{");
        nvs_handle_t h;
        bool open = nvs_open(NAMESPACES[ns], NVS_READONLY, &h) == ESP_OK;
        nvs_iterator_t it = NULL;
        esp_err_t e = nvs_entry_find(NVS_DEFAULT_PART_NAME, NAMESPACES[ns], NVS_TYPE_ANY, &it);
        int count = 0;
        while (open && e == ESP_OK) {
            nvs_entry_info_t info;
            nvs_entry_info(it, &info);
            char val[160];
            val[0] = 0;
            switch (info.type) {
            case NVS_TYPE_U8:  { uint8_t v;  if (nvs_get_u8(h, info.key, &v) == ESP_OK)  snprintf(val, sizeof(val), "{\"u8\":%u}", v); break; }
            case NVS_TYPE_I8:  { int8_t v;   if (nvs_get_i8(h, info.key, &v) == ESP_OK)  snprintf(val, sizeof(val), "{\"i8\":%d}", v); break; }
            case NVS_TYPE_U16: { uint16_t v; if (nvs_get_u16(h, info.key, &v) == ESP_OK) snprintf(val, sizeof(val), "{\"u16\":%u}", v); break; }
            case NVS_TYPE_I16: { int16_t v;  if (nvs_get_i16(h, info.key, &v) == ESP_OK) snprintf(val, sizeof(val), "{\"i16\":%d}", v); break; }
            case NVS_TYPE_U32: { uint32_t v; if (nvs_get_u32(h, info.key, &v) == ESP_OK) snprintf(val, sizeof(val), "{\"u32\":%" PRIu32 "}", v); break; }
            case NVS_TYPE_I32: { int32_t v;  if (nvs_get_i32(h, info.key, &v) == ESP_OK) snprintf(val, sizeof(val), "{\"i32\":%" PRId32 "}", v); break; }
            case NVS_TYPE_STR: {
                size_t l = 0;
                if (nvs_get_str(h, info.key, NULL, &l) == ESP_OK && l > 0 && l < 4096) {
                    char *s = malloc(l);
                    if (s && nvs_get_str(h, info.key, s, &l) == ESP_OK) {
                        if (count++) sb_str(&b, ",");
                        sb_json(&b, info.key);
                        sb_str(&b, ":{\"str\":");
                        sb_json(&b, s);
                        sb_str(&b, "}");
                    }
                    free(s);
                }
                break;
            }
            default:
                ESP_LOGW(TAG, "%s/%s: Typ %d wird nicht gesichert", NAMESPACES[ns], info.key, info.type);
                break;
            }
            if (val[0]) {
                if (count++) sb_str(&b, ",");
                sb_json(&b, info.key);
                sb_str(&b, ":");
                sb_str(&b, val);
            }
            e = nvs_entry_next(&it);
        }
        nvs_release_iterator(it);
        if (open) nvs_close(h);
        sb_str(&b, "}");
    }
    sb_str(&b, "}}\n");
    if (b.fail) { free(b.buf); return NULL; }
    *len = b.len;
    return b.buf;
}

static bool known_ns(const char *js, const jtok_t *t, int k)
{
    for (int i = 0; NAMESPACES[i]; i++) if (json_eq(js, t, k, NAMESPACES[i])) return true;
    return false;
}

bool backup_import(const char *js, size_t len, char *err, size_t errlen)
{
    int max_tok = 512;
    jtok_t *t = malloc(sizeof(jtok_t) * max_tok);
    if (!t) { snprintf(err, errlen, "kein Speicher"); return false; }
    int n = json_parse(js, len, t, max_tok);
    if (n < 1 || t[0].type != JT_OBJECT) { free(t); snprintf(err, errlen, "Datei ist kein gültiges JSON"); return false; }
    if (!json_eq(js, t, json_obj_get(js, t, 0, "type"), "streamdeck-dock-backup")) {
        free(t); snprintf(err, errlen, "keine Sicherungsdatei des Stream-Deck-Docks"); return false;
    }
    int nv = json_obj_get(js, t, 0, "nvs");
    if (nv < 0 || t[nv].type != JT_OBJECT) { free(t); snprintf(err, errlen, "Sicherung enthält keine Einstellungen"); return false; }

    // Erst prüfen, dann schreiben
    int i = nv + 1;
    for (int k = 0; k < t[nv].size; k++, i = t[i + 1].next) {
        if (!known_ns(js, t, i)) continue;
        int obj = i + 1;
        if (t[obj].type != JT_OBJECT) { free(t); snprintf(err, errlen, "Bereich ungültig"); return false; }
        int e = obj + 1;
        for (int m = 0; m < t[obj].size; m++, e = t[e + 1].next) {
            if (t[e].type != JT_STRING || t[e].end - t[e].start > 15 || t[e + 1].type != JT_OBJECT || t[e + 1].size != 1) {
                free(t); snprintf(err, errlen, "Eintrag ungültig"); return false;
            }
        }
    }

    int written = 0;
    i = nv + 1;
    for (int k = 0; k < t[nv].size; k++, i = t[i + 1].next) {
        if (!known_ns(js, t, i)) continue;
        char ns[16];
        json_str(js, t, i, ns, sizeof(ns));
        nvs_handle_t h;
        if (nvs_open(ns, NVS_READWRITE, &h) != ESP_OK) continue;
        nvs_erase_all(h);
        int obj = i + 1, e = obj + 1;
        for (int m = 0; m < t[obj].size; m++, e = t[e + 1].next) {
            char key[16], type[8];
            json_str(js, t, e, key, sizeof(key));
            int ty = e + 2, val = e + 3;
            json_str(js, t, ty, type, sizeof(type));
            long v = json_int(js, t, val, 0);
            esp_err_t r = ESP_FAIL;
            if      (!strcmp(type, "u8"))  r = nvs_set_u8(h, key, (uint8_t)v);
            else if (!strcmp(type, "i8"))  r = nvs_set_i8(h, key, (int8_t)v);
            else if (!strcmp(type, "u16")) r = nvs_set_u16(h, key, (uint16_t)v);
            else if (!strcmp(type, "i16")) r = nvs_set_i16(h, key, (int16_t)v);
            else if (!strcmp(type, "u32")) r = nvs_set_u32(h, key, (uint32_t)strtoul(js + t[val].start, NULL, 10));
            else if (!strcmp(type, "i32")) r = nvs_set_i32(h, key, (int32_t)v);
            else if (!strcmp(type, "str") && t[val].type == JT_STRING) {
                size_t sl = t[val].end - t[val].start + 1;
                char *s = malloc(sl);
                if (s) { json_str(js, t, val, s, sl); r = nvs_set_str(h, key, s); free(s); }
            }
            if (r == ESP_OK) written++;
            else ESP_LOGW(TAG, "%s/%s nicht übernommen", ns, key);
        }
        nvs_commit(h);
        nvs_close(h);
    }
    free(t);
    ESP_LOGI(TAG, "Sicherung eingespielt: %d Einträge", written);
    if (!written) { snprintf(err, errlen, "Sicherung enthält keine Einträge"); return false; }
    return true;
}
