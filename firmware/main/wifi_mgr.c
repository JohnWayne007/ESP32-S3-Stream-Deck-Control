// WLAN-Verwaltung:
//  - Bis zu WIFI_MAX_NETS gespeicherte WLANs im NVS (Namespace "wifi")
//  - Verbindet automatisch mit dem stärksten bekannten WLAN
//  - Einzelne WLANs gezielt löschen (Webinterface)
//  - Ohne Zugangsdaten oder wenn kein WLAN > 20 s erreichbar ist:
//    Setup-Hotspot "StreamDeck-Bridge-XXXX" (192.168.4.1) + Captive-DNS
//  - Nach erfolgreicher Verbindung schaltet sich der Hotspot nach 60 s ab
//    (sobald kein Gerät mehr mit ihm verbunden ist)
//  - BOOT-Taste (GPIO0) 5 s halten: ALLE WLAN-Daten löschen + Neustart

#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/semphr.h"
#include "esp_log.h"
#include "esp_wifi.h"
#include "esp_event.h"
#include "esp_netif.h"
#include "esp_mac.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "nvs_flash.h"
#include "nvs.h"
#include "driver/gpio.h"
#include "lwip/sockets.h"
#include "sdkconfig.h"
#include "wifi_mgr.h"

static const char *TAG = "wifi";

#define NVS_NS              "wifi"
#define AP_FALLBACK_MS      20000
#define AP_OFF_AFTER_MS     60000
#define RECONNECT_DELAY_MS  2000
#define BOOT_BUTTON_GPIO    GPIO_NUM_0
#define BOOT_HOLD_MS        5000
#define SCAN_MAX            24

typedef struct {
    char ssid[33];
    char pass[65];
} net_t;

static esp_netif_t *s_sta_netif;
static esp_netif_t *s_ap_netif;

static net_t   s_nets[WIFI_MAX_NETS];
static int     s_count = 0;
static int     s_cur = -1;          // Index des aktuell verwendeten WLANs
static int     s_prefer = -1;       // beim nächsten Versuch zuerst dieses WLAN
static int     s_rr = 0;            // Round-Robin, falls kein WLAN sichtbar
static char    s_host[33];
static char    s_ap_ssid[33];
static SemaphoreHandle_t s_lock;

static volatile bool s_connected = false;
static volatile bool s_ap_active = false;
static volatile bool s_scanning = false;
static volatile bool s_want_connect = false;
static esp_ip4_addr_t s_ip;

#define LOCK()   xSemaphoreTake(s_lock, portMAX_DELAY)
#define UNLOCK() xSemaphoreGive(s_lock)

// ---------------------------------------------------------------------------
// Speicherung
// ---------------------------------------------------------------------------

static void save_all(void)
{
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_u8(h, "n", (uint8_t)s_count);
    char k[4];
    for (int i = 0; i < WIFI_MAX_NETS; i++) {
        snprintf(k, sizeof(k), "s%d", i);
        if (i < s_count) nvs_set_str(h, k, s_nets[i].ssid); else nvs_erase_key(h, k);
        snprintf(k, sizeof(k), "p%d", i);
        if (i < s_count) nvs_set_str(h, k, s_nets[i].pass); else nvs_erase_key(h, k);
    }
    nvs_commit(h);
    nvs_close(h);
}

static void load_all(void)
{
    s_count = 0;
    memset(s_nets, 0, sizeof(s_nets));
    snprintf(s_host, sizeof(s_host), "%s", CONFIG_BRIDGE_HOSTNAME);

    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READONLY, &h) == ESP_OK) {
        uint8_t n = 0;
        char k[4];
        size_t len;
        if (nvs_get_u8(h, "n", &n) == ESP_OK) {
            for (int i = 0; i < n && i < WIFI_MAX_NETS; i++) {
                net_t *e = &s_nets[s_count];
                snprintf(k, sizeof(k), "s%d", i);
                len = sizeof(e->ssid);
                if (nvs_get_str(h, k, e->ssid, &len) != ESP_OK || !e->ssid[0]) continue;
                snprintf(k, sizeof(k), "p%d", i);
                len = sizeof(e->pass);
                if (nvs_get_str(h, k, e->pass, &len) != ESP_OK) e->pass[0] = 0;
                s_count++;
            }
        } else {
            // Übernahme aus älterer Firmware (nur ein WLAN gespeichert)
            len = sizeof(s_nets[0].ssid);
            if (nvs_get_str(h, "ssid", s_nets[0].ssid, &len) == ESP_OK && s_nets[0].ssid[0]) {
                len = sizeof(s_nets[0].pass);
                if (nvs_get_str(h, "pass", s_nets[0].pass, &len) != ESP_OK) s_nets[0].pass[0] = 0;
                s_count = 1;
            }
        }
        char host[33];
        len = sizeof(host);
        if (nvs_get_str(h, "host", host, &len) == ESP_OK && host[0]) {
            snprintf(s_host, sizeof(s_host), "%s", host);
        }
        nvs_close(h);
    }
    // Optionale Vorbelegung aus menuconfig, wenn nichts gespeichert ist
    if (s_count == 0 && strlen(CONFIG_BRIDGE_WIFI_SSID) > 0) {
        snprintf(s_nets[0].ssid, sizeof(s_nets[0].ssid), "%s", CONFIG_BRIDGE_WIFI_SSID);
        snprintf(s_nets[0].pass, sizeof(s_nets[0].pass), "%s", CONFIG_BRIDGE_WIFI_PASSWORD);
        s_count = 1;
    }
    ESP_LOGI(TAG, "%d WLAN(s) gespeichert", s_count);
    for (int i = 0; i < s_count; i++) ESP_LOGI(TAG, "  - %s", s_nets[i].ssid);
}

static int find_net(const char *ssid)
{
    for (int i = 0; i < s_count; i++) {
        if (strcmp(s_nets[i].ssid, ssid) == 0) return i;
    }
    return -1;
}

wifi_add_result_t wifi_mgr_add(const char *ssid, const char *pass, const char *host)
{
    wifi_add_result_t res = { .ok = false, .restart = false };
    LOCK();
    int i = find_net(ssid);
    if (i < 0) {
        if (s_count >= WIFI_MAX_NETS) {
            UNLOCK();
            return res;           // voll
        }
        i = s_count++;
    }
    snprintf(s_nets[i].ssid, sizeof(s_nets[i].ssid), "%s", ssid);
    snprintf(s_nets[i].pass, sizeof(s_nets[i].pass), "%s", pass ? pass : "");
    save_all();

    if (host && host[0] && strcmp(host, s_host) != 0) {
        nvs_handle_t h;
        if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
            nvs_set_str(h, "host", host);
            nvs_commit(h);
            nvs_close(h);
        }
        res.restart = true;       // Hostname wird nur beim Start gesetzt
    }
    // Mit dem neuen WLAN verbinden (falls nicht schon damit verbunden)
    bool switch_now = !(s_connected && s_cur == i);
    s_prefer = i;
    UNLOCK();

    ESP_LOGI(TAG, "WLAN '%s' gespeichert", ssid);
    res.ok = true;
    if (!res.restart && switch_now) {
        if (s_connected) esp_wifi_disconnect();   // -> watch_task verbindet neu
        s_want_connect = true;
    }
    return res;
}

bool wifi_mgr_remove(const char *ssid)
{
    LOCK();
    int i = find_net(ssid);
    if (i < 0) {
        UNLOCK();
        return false;
    }
    bool was_active = (i == s_cur);
    for (int k = i; k < s_count - 1; k++) s_nets[k] = s_nets[k + 1];
    s_count--;
    memset(&s_nets[s_count], 0, sizeof(net_t));
    if (s_cur == i) s_cur = -1; else if (s_cur > i) s_cur--;
    if (s_prefer == i) s_prefer = -1; else if (s_prefer > i) s_prefer--;
    save_all();
    UNLOCK();

    ESP_LOGW(TAG, "WLAN '%s' gelöscht", ssid);
    if (was_active) {
        // Verbindung trennen; watch_task sucht ein anderes bekanntes WLAN
        // bzw. startet den Setup-Hotspot, wenn keins mehr übrig ist
        esp_wifi_disconnect();
    }
    return true;
}

void wifi_mgr_forget(void)
{
    nvs_handle_t h;
    if (nvs_open(NVS_NS, NVS_READWRITE, &h) == ESP_OK) {
        nvs_erase_all(h);
        nvs_commit(h);
        nvs_close(h);
    }
    ESP_LOGW(TAG, "Alle WLAN-Zugangsdaten gelöscht");
}

int wifi_mgr_list(char ssids[][33], int max, int *active)
{
    LOCK();
    int n = s_count < max ? s_count : max;
    for (int i = 0; i < n; i++) memcpy(ssids[i], s_nets[i].ssid, sizeof(s_nets[i].ssid));
    if (active) *active = s_connected ? s_cur : -1;
    UNLOCK();
    return n;
}

static void restart_cb(void *arg)
{
    esp_restart();
}

void wifi_mgr_restart_later(int delay_ms)
{
    static esp_timer_handle_t t = NULL;
    if (!t) {
        esp_timer_create_args_t a = { .callback = restart_cb, .name = "restart" };
        if (esp_timer_create(&a, &t) != ESP_OK) { esp_restart(); return; }
    }
    esp_timer_stop(t);
    esp_timer_start_once(t, (uint64_t)delay_ms * 1000);
}

// ---------------------------------------------------------------------------
// Verbindung
// ---------------------------------------------------------------------------

static void ap_enable(bool on)
{
    if (on == s_ap_active) return;
    if (on) {
        ESP_LOGI(TAG, "Setup-Hotspot '%s' aktiv (http://192.168.4.1)", s_ap_ssid);
        esp_wifi_set_mode(WIFI_MODE_APSTA);
        wifi_config_t ap = { 0 };
        size_t sl = strnlen(s_ap_ssid, sizeof(ap.ap.ssid));
        memcpy(ap.ap.ssid, s_ap_ssid, sl);
        ap.ap.ssid_len = sl;
        snprintf((char *)ap.ap.password, sizeof(ap.ap.password), "%s", CONFIG_BRIDGE_AP_PASSWORD);
        ap.ap.authmode = strlen(CONFIG_BRIDGE_AP_PASSWORD) >= 8 ? WIFI_AUTH_WPA2_PSK : WIFI_AUTH_OPEN;
        ap.ap.max_connection = 4;
        ap.ap.channel = 1;
        esp_wifi_set_config(WIFI_IF_AP, &ap);
    } else {
        ESP_LOGI(TAG, "Setup-Hotspot aus");
        esp_wifi_set_mode(WIFI_MODE_STA);
    }
    s_ap_active = on;
}

static int ap_station_count(void)
{
    if (!s_ap_active) return 0;
    wifi_sta_list_t list;
    if (esp_wifi_ap_get_sta_list(&list) != ESP_OK) return 0;
    return list.num;
}

// Wählt das stärkste sichtbare bekannte WLAN und verbindet
static void connect_best(void)
{
    LOCK();
    int count = s_count;
    int idx = -1;
    if (s_prefer >= 0 && s_prefer < count) {
        idx = s_prefer;
        s_prefer = -1;
    }
    UNLOCK();
    if (count == 0) return;

    if (idx < 0 && count > 1) {
        wifi_ap_record_t *recs = calloc(SCAN_MAX, sizeof(wifi_ap_record_t));
        if (recs) {
            s_scanning = true;
            wifi_scan_config_t sc = { .show_hidden = false };
            uint16_t n = SCAN_MAX;
            if (esp_wifi_scan_start(&sc, true) == ESP_OK &&
                esp_wifi_scan_get_ap_records(&n, recs) == ESP_OK) {
                int best = -128;
                LOCK();
                for (int r = 0; r < n; r++) {
                    int k = find_net((const char *)recs[r].ssid);
                    if (k >= 0 && recs[r].rssi > best) { best = recs[r].rssi; idx = k; }
                }
                UNLOCK();
            }
            s_scanning = false;
            free(recs);
        }
        if (idx < 0) idx = s_rr++ % count;   // nichts gefunden (evtl. verstecktes WLAN)
    }
    if (idx < 0) idx = 0;

    LOCK();
    if (idx >= s_count) { UNLOCK(); return; }
    wifi_config_t c = { 0 };
    memcpy(c.sta.ssid, s_nets[idx].ssid, strnlen(s_nets[idx].ssid, sizeof(c.sta.ssid)));
    memcpy(c.sta.password, s_nets[idx].pass, strnlen(s_nets[idx].pass, sizeof(c.sta.password)));
    c.sta.threshold.authmode = s_nets[idx].pass[0] ? WIFI_AUTH_WPA2_PSK : WIFI_AUTH_OPEN;
    c.sta.scan_method = WIFI_ALL_CHANNEL_SCAN;
    c.sta.sort_method = WIFI_CONNECT_AP_BY_SIGNAL;
    c.sta.pmf_cfg.capable = true;
    s_cur = idx;
    ESP_LOGI(TAG, "Verbinde mit WLAN '%s' ...", s_nets[idx].ssid);
    UNLOCK();

    esp_wifi_set_config(WIFI_IF_STA, &c);
    esp_wifi_connect();
}

static void wifi_event(void *arg, esp_event_base_t base, int32_t id, void *data)
{
    if (base == WIFI_EVENT) {
        switch (id) {
        case WIFI_EVENT_STA_START:
            s_want_connect = s_count > 0;
            break;
        case WIFI_EVENT_STA_DISCONNECTED: {
            wifi_event_sta_disconnected_t *e = data;
            if (s_connected) ESP_LOGW(TAG, "WLAN getrennt (Grund %d)", e->reason);
            else if (!s_scanning) ESP_LOGW(TAG, "WLAN-Verbindung fehlgeschlagen (Grund %d)", e->reason);
            s_connected = false;
            s_ip.addr = 0;
            s_want_connect = s_count > 0;
            break;
        }
        case WIFI_EVENT_AP_STACONNECTED:
            ESP_LOGI(TAG, "Gerät mit Setup-Hotspot verbunden");
            break;
        default:
            break;
        }
    } else if (base == IP_EVENT && id == IP_EVENT_STA_GOT_IP) {
        ip_event_got_ip_t *e = data;
        s_ip = e->ip_info.ip;
        s_connected = true;
        ESP_LOGI(TAG, "WLAN verbunden, IP " IPSTR, IP2STR(&s_ip));
    }
}

static void watch_task(void *arg)
{
    gpio_config_t io = {
        .pin_bit_mask = 1ULL << BOOT_BUTTON_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
    };
    gpio_config(&io);

    int disc_ms = 0, conn_ms = 0, btn_ms = 0, retry_ms = 0;
    while (1) {
        vTaskDelay(pdMS_TO_TICKS(100));

        // BOOT-Taste lange gedrückt -> alle WLAN-Daten löschen
        if (gpio_get_level(BOOT_BUTTON_GPIO) == 0) {
            btn_ms += 100;
            if (btn_ms == BOOT_HOLD_MS) {
                wifi_mgr_forget();
                wifi_mgr_restart_later(200);
            }
        } else {
            btn_ms = 0;
        }

        bool has = s_count > 0;
        if (s_connected) { conn_ms += 100; disc_ms = 0; }
        else             { disc_ms += 100; conn_ms = 0; }

        // (Wieder-)Verbinden, nicht im Event-Handler blockieren
        if (has && !s_connected && s_want_connect && !s_scanning) {
            retry_ms += 100;
            // Ist jemand im Setup-Hotspot, seltener versuchen: Verbindungsversuche
            // wechseln den Funkkanal und stören die Einrichtungsseite
            int delay = ap_station_count() > 0 ? 15000 : RECONNECT_DELAY_MS;
            if (s_prefer >= 0) delay = 300;   // neu hinzugefügtes WLAN sofort
            if (retry_ms >= delay) {
                retry_ms = 0;
                s_want_connect = false;
                connect_best();
            }
        } else {
            retry_ms = 0;
        }

        // Hotspot an/aus
        if (!has) {
            ap_enable(true);
        } else if (!s_connected && disc_ms >= AP_FALLBACK_MS) {
            ap_enable(true);
        } else if (s_connected && s_ap_active && conn_ms >= AP_OFF_AFTER_MS &&
                   ap_station_count() == 0) {
            ap_enable(false);
        }
    }
}

// Minimaler DNS-Server: beantwortet im Setup-Hotspot alle Anfragen mit
// 192.168.4.1, damit Handys die Einrichtungsseite automatisch öffnen.
static void dns_task(void *arg)
{
    int s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    struct sockaddr_in a = {
        .sin_family = AF_INET,
        .sin_port = htons(53),
        .sin_addr.s_addr = htonl(INADDR_ANY),
    };
    if (s < 0 || bind(s, (struct sockaddr *)&a, sizeof(a)) != 0) {
        ESP_LOGE(TAG, "DNS-Server konnte nicht starten");
        vTaskDelete(NULL);
        return;
    }
    uint8_t buf[512];
    while (1) {
        struct sockaddr_in from;
        socklen_t fl = sizeof(from);
        int n = recvfrom(s, buf, sizeof(buf), 0, (struct sockaddr *)&from, &fl);
        if (n < 12 || !s_ap_active) continue;
        uint32_t ip = ntohl(from.sin_addr.s_addr);
        if ((ip & 0xFFFFFF00) != 0xC0A80400) continue;   // nur 192.168.4.x
        if ((buf[2] & 0x80) || ((buf[4] << 8) | buf[5]) < 1) continue;

        int p = 12;
        while (p < n && buf[p] != 0) p += buf[p] + 1;
        p += 1 + 4;   // Null-Label + QTYPE + QCLASS
        if (p > n) continue;
        uint16_t qtype = (buf[p - 4] << 8) | buf[p - 3];

        buf[2] = 0x81; buf[3] = 0x80;       // Antwort, keine Fehler
        buf[4] = 0;    buf[5] = 1;          // 1 Frage
        buf[6] = 0;    buf[7] = (qtype == 1) ? 1 : 0;
        buf[8] = buf[9] = buf[10] = buf[11] = 0;
        int len = p;
        if (qtype == 1 && len + 16 <= (int)sizeof(buf)) {
            static const uint8_t ans[16] = {
                0xC0, 0x0C, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x3C,
                0x00, 0x04, 192, 168, 4, 1
            };
            memcpy(buf + len, ans, sizeof(ans));
            len += sizeof(ans);
        }
        sendto(s, buf, len, 0, (struct sockaddr *)&from, fl);
    }
}

// ---------------------------------------------------------------------------

void wifi_mgr_get_status(wifi_status_t *o)
{
    memset(o, 0, sizeof(*o));
    LOCK();
    o->has_credentials = s_count > 0;
    o->saved_count = s_count;
    if (s_cur >= 0 && s_cur < s_count) snprintf(o->sta_ssid, sizeof(o->sta_ssid), "%s", s_nets[s_cur].ssid);
    UNLOCK();
    o->sta_connected = s_connected;
    o->ap_active = s_ap_active;
    snprintf(o->ap_ssid, sizeof(o->ap_ssid), "%s", s_ap_ssid);
    snprintf(o->hostname, sizeof(o->hostname), "%s", s_host);
    snprintf(o->ap_ip, sizeof(o->ap_ip), "192.168.4.1");
    if (s_connected) {
        esp_ip4_addr_t ip = s_ip;
        snprintf(o->sta_ip, sizeof(o->sta_ip), IPSTR, IP2STR(&ip));
        wifi_ap_record_t ap;
        if (esp_wifi_sta_get_ap_info(&ap) == ESP_OK) o->sta_rssi = ap.rssi;
    }
}

int wifi_mgr_scan(wifi_ap_record_t *out, int max)
{
    s_scanning = true;
    // Während eines laufenden Verbindungsversuchs ist kein Scan möglich
    if (!s_connected && s_count > 0) {
        esp_wifi_disconnect();
        vTaskDelay(pdMS_TO_TICKS(200));
    }
    wifi_scan_config_t sc = { .show_hidden = false };
    esp_err_t err = esp_wifi_scan_start(&sc, true);
    uint16_t n = max;
    if (err == ESP_OK) {
        err = esp_wifi_scan_get_ap_records(&n, out);
    } else {
        ESP_LOGW(TAG, "Scan fehlgeschlagen: %s", esp_err_to_name(err));
    }
    s_scanning = false;
    s_want_connect = s_count > 0 && !s_connected;
    return err == ESP_OK ? n : -1;
}

void wifi_mgr_start(void)
{
    s_lock = xSemaphoreCreateMutex();
    load_all();

    ESP_ERROR_CHECK(esp_netif_init());
    ESP_ERROR_CHECK(esp_event_loop_create_default());
    s_sta_netif = esp_netif_create_default_wifi_sta();
    s_ap_netif = esp_netif_create_default_wifi_ap();
    esp_netif_set_hostname(s_sta_netif, s_host);

    wifi_init_config_t icfg = WIFI_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_wifi_init(&icfg));
    ESP_ERROR_CHECK(esp_wifi_set_storage(WIFI_STORAGE_RAM));
    ESP_ERROR_CHECK(esp_event_handler_register(WIFI_EVENT, ESP_EVENT_ANY_ID, wifi_event, NULL));
    ESP_ERROR_CHECK(esp_event_handler_register(IP_EVENT, IP_EVENT_STA_GOT_IP, wifi_event, NULL));

    uint8_t mac[6];
    esp_read_mac(mac, ESP_MAC_WIFI_SOFTAP);
    snprintf(s_ap_ssid, sizeof(s_ap_ssid), "StreamDeck-Bridge-%02X%02X", mac[4], mac[5]);

    ESP_ERROR_CHECK(esp_wifi_set_mode(WIFI_MODE_STA));
    ESP_ERROR_CHECK(esp_wifi_start());
    // Kein WLAN-Stromsparen: sonst 100+ ms Latenz pro Tastendruck
    esp_wifi_set_ps(WIFI_PS_NONE);

    if (s_count == 0) {
        ESP_LOGW(TAG, "Keine WLAN-Zugangsdaten gespeichert");
        ap_enable(true);
    }

    xTaskCreate(watch_task, "wifi_watch", 4096, NULL, 5, NULL);
    xTaskCreate(dns_task, "dns", 3072, NULL, 4, NULL);
}
