// Stream Deck -> ESP32-S3 (USB-Host) -> WLAN -> "Elgato Network Dock" (TCP 5343) -> ScoreIn
#include <stdio.h>
#include <string.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_timer.h"
#include "nvs_flash.h"
#include "mdns.h"
#include "sdkconfig.h"
#include "wifi_mgr.h"
#include "deck_backend.h"
#include "cora_server.h"
#include "deck_ui.h"
#include "novastar.h"
#include "web_ui.h"
#include "ota.h"
#include "helper.h"

static const char *TAG = "main";

static char s_dock_serial[24];

// mDNS: ScoreIn findet Docks automatisch über den Dienst _elg._tcp (dt=215)
static void mdns_start(const char *hostname)
{
    if (mdns_init() != ESP_OK) {
        ESP_LOGW(TAG, "mDNS konnte nicht gestartet werden");
        return;
    }
    mdns_hostname_set(hostname);
    mdns_instance_name_set("Stream Deck Network Dock (ESP32)");
    mdns_txt_item_t txt[] = {
        { "dt", "215" },            // 215 = Network Dock
        { "sn", s_dock_serial },
    };
    mdns_service_add("Stream Deck Network Dock (ESP32)", "_elg", "_tcp",
                     CONFIG_BRIDGE_DOCK_PORT, txt, sizeof(txt) / sizeof(txt[0]));
    mdns_service_add(NULL, "_http", "_tcp", 80, NULL, 0);
    ESP_LOGI(TAG, "mDNS: %s.local, Dienst _elg._tcp Port %d", hostname, CONFIG_BRIDGE_DOCK_PORT);
}

void app_main(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        err = nvs_flash_init();
    }
    ESP_ERROR_CHECK(err);

    uint8_t mac[6];
    esp_read_mac(mac, ESP_MAC_WIFI_STA);
    snprintf(s_dock_serial, sizeof(s_dock_serial), "ESPDOCK%02X%02X%02X", mac[3], mac[4], mac[5]);

    wifi_mgr_start();
    deck_usb_start();
    cora_server_start(CONFIG_BRIDGE_DOCK_PORT, s_dock_serial, mac);
    helper_start();
    novastar_start();
    deck_ui_start();
    web_ui_start();

    wifi_status_t w;
    wifi_mgr_get_status(&w);
    mdns_start(w.hostname);

    ESP_LOGI(TAG, "Bereit. Stream Deck an den USB-OTG-Port anschließen, in ScoreIn die IP des ESP "
                  "(Port %d) als Network Dock eintragen.", CONFIG_BRIDGE_DOCK_PORT);

    // Nach einem Firmware-Update: neue Version erst bestätigen, wenn sie
    // nachweislich läuft (WLAN verbunden, bzw. ohne WLAN-Daten nach 60 s im
    // Setup-Hotspot). Startet der ESP vorher neu, kehrt er zur alten Firmware zurück.
    ota_info_t oi;
    ota_get_info(&oi);
    if (oi.pending_verify) {
        ESP_LOGW(TAG, "Neue Firmware %s wird geprüft ...", oi.version);
        while (1) {
            wifi_mgr_get_status(&w);
            int64_t up_s = esp_timer_get_time() / 1000000;
            if ((w.sta_connected && up_s >= 10) || (!w.has_credentials && up_s >= 60)) {
                ota_mark_valid();
                break;
            }
            vTaskDelay(pdMS_TO_TICKS(1000));
        }
    }
}
