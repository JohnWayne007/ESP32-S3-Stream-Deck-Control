# Der USB-Host-Stack kommt bei ESP-IDF 6.x über main/idf_component.yml
# (espressif/usb), bei 5.x ist er als Komponente "usb" eingebaut.
set(reqs app_update esp_app_format esp_wifi esp_netif esp_event esp_http_server esp_timer nvs_flash lwip esp_driver_gpio)
if(IDF_VERSION_MAJOR LESS 6)
    list(APPEND reqs usb)
endif()

idf_component_register(
    SRCS "main.c" "deck_usb.c" "cora_server.c" "wifi_mgr.c" "web_ui.c" "ota.c" "deck_ui.c" "tile_render.c" "jpeg_enc.c" "font_data.c" "json_lite.c" "backup.c" "helper.c" "novastar.c"
    INCLUDE_DIRS "."
    EMBED_TXTFILES "index.html" "streamdeck-helper.ps1"
    REQUIRES ${reqs}
)
