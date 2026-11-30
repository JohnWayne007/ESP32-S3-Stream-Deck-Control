#pragma once
#include <stdbool.h>
#include <stddef.h>

// Sicherung aller Einstellungen (NVS-Bereiche "wifi", "cfg", "helper") als JSON.
// Enthält WLAN-Passwörter im Klartext!

// Liefert malloc-Puffer mit JSON (Aufrufer gibt frei) oder NULL
char *backup_export(const char *fw_version, size_t *len);

// Spielt eine Sicherung ein (ersetzt die enthaltenen Bereiche komplett).
// Wirksam nach Neustart. false + err bei ungültiger Datei.
bool backup_import(const char *js, size_t len, char *err, size_t errlen);
