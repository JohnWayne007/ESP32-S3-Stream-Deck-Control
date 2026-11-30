#pragma once
#include <stdbool.h>
#include <stdint.h>

#define CORA_SECONDARY_OFFSET 1   // Stream-Deck-Port = Dock-Port + 1 (5344)

typedef struct {
    uint16_t port;              // Dock-Port (5343)
    bool     primary_connected; // ScoreIn mit dem Dock verbunden
    char     primary_ip[16];
    bool     secondary_connected; // ScoreIn mit dem Stream Deck verbunden
    char     secondary_ip[16];
    uint32_t messages;          // empfangene Nachrichten seit Start
} cora_status_t;

// Startet den Network-Dock-Server (Ports 5343 und 5344).
// dock_serial: Seriennummer, die das "Dock" meldet; mac: 6 Byte
void cora_server_start(uint16_t port, const char *dock_serial, const uint8_t mac[6]);
void cora_server_get_status(cora_status_t *out);
void cora_server_disconnect_all(void);
