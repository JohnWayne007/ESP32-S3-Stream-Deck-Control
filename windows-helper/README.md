# Stream-Deck-Helper für Windows (streamdeck-helper.exe)

Windows-Programm statt des PowerShell-Skripts `streamdeck-helper.ps1`: regelt die
Windows-Lautstärke auf Befehl des ESP32-Stream-Deck-Docks (Tasten 9–13) und der
Tablet-App „Stream-Deck Lautstärke“. Gleiche Befehle, gleicher Port (Standard 8765).

## Version 3.1.0 (02.01.2027)

- LED-Taste mit drei Stufen: **An → Aus (schwarz) → Auto (N Min.) → An**. „Auto“ nur, wenn im PC-Helper „automatisch schwarz“ aktiviert ist; die Minuten aus dem Helper stehen in Klammern. Den Modus führt der Helper (`/nova/mode?set=on|off|auto|next`), „automatisch schwarz“ greift nur im Modus Auto. Menü „LED-Wand“: An / Aus / Auto. Spielstart stellt Auto ein (wenn aktiviert), sonst An. Ältere App/Firmware: `/nova/black` wirkt weiter (hell = Auto bzw. An).

## Version 3.0.0 (Release 3.0)

- Menü: Restzeit bis „LED-Wand automatisch schwarz“ unter der Lautstärke-Zeile; Untermenü **Meldungen neben der Uhr** (alle / nur Warnungen und Fehler / keine; INI `notify=all|warn|off`). `/config` meldet `autoBlack`, `autoBlackMin`, `autoBlackLeft`; `/config/set` nimmt `autoBlack=0|1` und `autoBlackMin=1–240` an.
Zentrale Stelle für Tablet-App und ESP – siehe [docs/Release-3.0.md](../docs/Release-3.0.md).

## Bedienung
- Doppelklick auf `streamdeck-helper.exe` – keine Installation, kein PowerShell, kein .NET.
- Symbol neben der Uhr: blau = bereit, rot = stumm, grau = Problem (Port belegt, kein Schlüssel,
  kein Audiogerät). Klick aufs Symbol: Lautstärke, Stumm, leiser/lauter/100 %, Einstellungen,
  „Mit Windows starten“, „Windows-Firewall freigeben …“, Protokoll, Beenden.
- Beim ersten Start fragt das Programm nach Autostart und Firewall-Freigabe (einmal UAC).
- Erneuter Start derselben .exe öffnet die Einstellungen; Start einer anderen Kopie
  (z.B. neue Version) beendet die laufende und übernimmt.

## ScoreIn steuern (ab Version 2.0)
Menü am Symbol → **ScoreIn**:
- **ScoreIn mit Spiel „Heim gegen Gast“ starten ▸ 2 × 15 / 20 / 25 / 30 Min.** – läuft ScoreIn, wird es
  **ohne Rückfrage beendet** (erst wie über das X, nach 8 s hart; auch übrig gebliebene Prozesse ohne
  Fenster). Dann startet ScoreIn neu mit Fernsteuer-Zugang (`--remote-debugging-port=9222`, nur auf
  diesem PC erreichbar), die Spielzeit des Spiels wird gesetzt und das Spiel wie mit dem Knopf
  „Spiel streamen“ geöffnet. Stand und Uhr des Spiels bleiben, wie sie sind (kein Zurücksetzen).
- **ScoreIn starten (fernsteuerbar, ohne Spiel)** – ebenfalls: läuft ScoreIn, wird es erst beendet.
- **ScoreIn beenden** – wie das X am Fenster (ScoreIn fragt ggf. selbst nach, wenn ein Spiel läuft);
  reagiert ScoreIn 20 s nicht, bietet der Helper „hart beenden“ an.

Technik: ScoreIn wird **nicht verändert**. Die Spielzeit setzt der Helper über ScoreIns eigene
Speicherfunktion (`studioDb.games.update`) – in der Datenbank ist das `games.game_meta` →
`rules.halfMinutes` (z.B. `"20"`), was die Einstellung der Mannschaft/Altersklasse für dieses Spiel
überschreibt. Gesucht wird das nicht beendete Handballspiel, dessen Heim-/Gastmannschaft wie in den
Einstellungen heißt (Standard „Heim“ / „Gast“); bei mehreren das zeitlich nächste.


## ScoreIn-Steuerung: Fernsteuer-Port oder Studio-API (ab Version 2.1)
Im Einstellungsfenster rechts, Bereich **ScoreIn-Steuerung** (ab 2.2; in 2.1 war es eine Seite im
Browser). „Spiele und Hotkeys laden“ füllt die Auswahllisten aus ScoreIn:

- **Art der Steuerung**
  - *Fernsteuer-Port (bisher)*: ab 2.6 entfernt – es gibt nur noch die Studio-API.
  - *Studio-API* (ScoreIn ab 3.1 mit Add-on „Studio-API“): Spielzeit setzen, Spiel prüfen und Hotkey
    auslösen über die offizielle Schnittstelle (`http://127.0.0.1:7710/api/v1`). **Kein Neustart**, wenn
    ScoreIn schon mit Fernsteuer-Port läuft (z. B. vom letzten Spielstart oder „ScoreIn starten“).
    Öffnen kann die API ein Spiel nicht – das macht weiterhin der Fernsteuer-Port; läuft ScoreIn
    ohne ihn, wird es einmal neu gestartet. Ist das Spiel gerade in der Spielsteuerung offen und die
    Spielzeit soll sich ändern, verlässt der Helper die Spielsteuerung kurz (sonst lehnt die API ab).
- **API-Schlüssel**: in ScoreIn unter Einstellungen → Studio-API anlegen (Rechte read, write, control).
  Wird mit Windows-DPAPI verschlüsselt in der INI gespeichert (`scorein_api_key=dpapi:…`, nur unter
  diesem Windows-Benutzer lesbar) und nie wieder angezeigt.
- **ScoreIn-Spiel**: Auswahlliste aller nicht beendeten Spiele (über die API bzw. über den
  Fernsteuer-Port). Ohne Auswahl wird wie bisher nach den Mannschaftsnamen gesucht.
- **Ablauf beim Spielstart** (ab 2.3, Haken = wird gemacht, in dieser Reihenfolge):
  1. Spielzeit vom Stream Deck ins Spiel übernehmen
  2. Spiel in der Spielsteuerung öffnen (immer)
  3. Spiel zurücksetzen – Stand, Uhr, Abschnitt, Ereignisse und Zähler auf Anfang, wie der Knopf
     „Reset“ neben der Uhr samt Bestätigung. Geht nur bei angehaltener Uhr (sonst Meldung, Taste rot).
  4. Black-Out der ScoreIn-Ausgaben aufheben
  5. „Schwarz“ (FTB) der LED-Wand am Novastar VX400 ausschalten (Adresse daneben). Ist der VX400 nicht
     erreichbar, startet das Spiel ohne Meldung.
  6. Hotkey auslösen (nur Studio-API, Auswahlliste daneben), z. B. das Begrüßungs-Template.

Dieselben Funktionen gibt es per HTTP (Schlüssel und erlaubte Geräte wie bei der Lautstärke):
`/scorein/start?min=20`, `/scorein/quit`, `/scorein/status`.

## Bevorzugtes Ausgabegerät
Im Einstellungsfenster („Bevorzugte Ausgabe“) oder im Menü unter „Ausgabegerät“ ein Gerät wählen,
z.B. den HDMI-Ausgang zur Videowand. Stellt jemand in Windows ein anderes Ausgabegerät ein, schaltet
der Helper nach spätestens 2 Sekunden zurück (für alle Rollen: Standard, Multimedia, Kommunikation)
und meldet das neben der Uhr. Ist das Gerät nicht angeschlossen, wartet der Helper, bis es wieder da ist.
Technisch: Umschalten über die von Windows nicht offiziell dokumentierte Schnittstelle IPolicyConfig
(seit Windows 7 unverändert, z.B. auch von SoundSwitch genutzt).

## Einstellungen
`streamdeck-helper.ini` neben der .exe (oder `%APPDATA%\StreamDeck-Helper`, falls der Ordner
nicht beschreibbar ist):

```
port=8765
key=<Schlüssel wie im ESP>
step=5
allowed=192.168.178.61        ; erlaubte Geräte, dieser PC ist immer erlaubt
allow_all=0                   ; 1 = alle im Netz (nur der Schlüssel schützt)
esp=192.168.178.61            ; für „Vom ESP importieren“
output=Lautsprecher (Realtek(R) Audio)   ; bevorzugte Ausgabe (leer = keine Vorgabe)
output_id={0.0.0.00000000}.{…}           ; Windows-Geräte-ID dazu
game_home=Heim                ; Spiel für „ScoreIn mit Spiel starten“ (wenn kein Spiel gewählt)
game_away=Gast
game_id=                      ; gewähltes Spiel (Seite „ScoreIn-Steuerung“)
game_label=
scorein_mode=cdp              ; cdp = Fernsteuer-Port, api = Studio-API
scorein_api_url=http://127.0.0.1:7710
scorein_api_key=dpapi:…       ; verschlüsselt, nur im Programm eintragen
set_half=1                    ; Ablauf 1: Spielzeit übernehmen
game_reset=1                  ; Ablauf 3: Spiel zurücksetzen
start_hotkey_on=1             ; Ablauf 6: Hotkey auslösen
start_hotkey_id=              ; Hotkey nach dem Spielstart (Studio-API)
start_hotkey=
clear_blackout=1              ; Black-Out der ScoreIn-Ausgaben aufheben
led_unblack=1                 ; „Schwarz“ der LED-Wand ausschalten
novastar=http://10.20.10.76:19999
scorein_path=                 ; leer = automatisch (C:\Program Files\ScoreIn Studio\ScoreIn Studio.exe)
scorein_port=9222             ; Fernsteuer-Port von ScoreIn (nur 127.0.0.1)
```

**Import statt Abtippen** (Menü am Symbol oder Einstellungsfenster):
- „Einstellungen vom ESP importieren“ – lädt das Helper-Skript `/helper.ps1` aus dem Webinterface
  des ESP (jede Firmware ab 2.7) und übernimmt Schlüssel, Port, Schrittweite und die IP des ESP.
  Beim ersten Start ohne Schlüssel versucht das Programm das automatisch (Adresse `streamdeck-bridge`).
- „Einstellungen aus Skript-Datei importieren …“ – ein schon heruntergeladenes `streamdeck-helper.ps1`
  (vom ESP oder aus der Tablet-App) oder eine `.ini` auswählen.
Erlaubte Geräte werden beim Import ergänzt, nicht ersetzt (ein eingetragenes Tablet bleibt erlaubt).

## Befehle (HTTP GET, immer mit `?key=…`)
`/status`, `/mute` (umschalten), `/down`, `/up` (hebt Stumm auf), `/max`, `/set?v=0..100`
→ `{"ok":true,"volume":45,"muted":false}`

## Bauen (Linux oder Windows, Go ≥ 1.22, keine Zusatzpakete)
```
# Ressourcen (Symbol, Versionsinfo, Manifest) - nur nach Änderung in res/ nötig:
llvm-rc /C 65001 /FO res/app.res res/app.rc
llvm-cvtres /MACHINE:X64 /OUT:rsrc_windows_amd64.syso res/app.res
# Programm:
GOOS=windows GOARCH=amd64 go build -trimpath -ldflags "-s -w -H windowsgui" -o streamdeck-helper.exe .
go test ./...
```
