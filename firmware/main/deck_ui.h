#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>

// Statusanzeige auf dem Stream Deck, bevor ScoreIn übernimmt:
//   Taste 1 WLAN, Taste 2 ScoreIn, Taste 3 Dock-IP, Taste 4 Signal,
//   Tasten 9..13 PC-Lautstärke (Mute, -, Anzeige, +, 100 %) über den PC-Helper,
//   Taste 8 "ScoreIn starten" -> Deck wird an ScoreIn übergeben.
//   Taste 32 fünf Sekunden halten -> zurück zur Statusanzeige (auch aus ScoreIn, abschaltbar).
// Bis dahin meldet das Dock ScoreIn kein Stream Deck.

void deck_ui_start(void);

// true = Deck gehört ScoreIn (Dock meldet das Stream Deck, Port 5344 offen)
bool deck_ui_handed_over(void);

// Tastendrücke vom USB-Teil (Input-Report, beginnt mit 0x01)
void deck_ui_on_input(const uint8_t *data, size_t len);

// Aus dem Webinterface: an ScoreIn übergeben / Statusanzeige zurückholen
void deck_ui_request_start(void);
void deck_ui_request_release(void);

// Zustand als Text fürs Webinterface
const char *deck_ui_state_text(void);

// Option: Taste 32 fünf Sekunden halten -> Statusanzeige (gespeichert in NVS)
void deck_ui_set_back_key(bool on);
bool deck_ui_get_back_key(void);
