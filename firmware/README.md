# Stream Deck über WLAN – ESP32-S3 als „Elgato Network Dock“

```
[Stream Deck] --USB--> [ESP32-S3] ~~WLAN, TCP 5343/5344~~ [PC mit ScoreIn]
```

Der ESP32-S3 betreibt das Stream Deck als USB-Host und gibt sich im Netzwerk als
**Elgato „Stream Deck Network Dock“** aus (CORA-Protokoll). ScoreIn (und andere
Programme mit Network-Dock-Unterstützung, z.B. Bitfocus Companion) verbinden sich
direkt per IP – **am PC muss nichts installiert werden**.

- Port **5343**: das „Dock“ (Geräteinfos, Keepalive, Ein-/Aussteck-Meldungen)
- Port **5344**: das angeschlossene Stream Deck (Tasten, Bilder, Helligkeit)
- mDNS-Dienst `_elg._tcp` (dt=215) → ScoreIn findet das Dock automatisch


## Neu in 3.1.0 (02.01.2027)

- Taste 24: LED-Taste mit drei Stufen: **An → Aus (schwarz) → Auto (N Min.) → An**. „Auto“ nur, wenn im PC-Helper „automatisch schwarz“ aktiviert ist; die Minuten aus dem Helper stehen in Klammern. Den Modus führt der Helper (`/nova/mode?set=on|off|auto|next`), „automatisch schwarz“ greift nur im Modus Auto. Anzeige: **AN** (grün), **AUS** (rot), **AUTO (15 Min.)** (orange, rot wenn schon schwarz). Webinterface-Knopf genauso. Braucht den PC-Helper 3.1.

## Neu in 3.0.0 (Release 3.0)
- Versionssprung zum Release 3.0; Inhalt wie 2.15.0 (siehe unten und [docs/Release-3.0.md](../docs/Release-3.0.md)).

## Neu in 2.15.0
- LED-Wand (Tasten 17–24) über den PC-Helper (ab 2.7): Der ESP spricht den VX400 nicht mehr selbst an; die Adresse steht im Helper.
- Eigene Spielzeit (Taste „2 × N“) wird im Helper gespeichert und mit der Tablet-App geteilt.
- Verbindung nur noch zum Helper (und ScoreIn verbindet sich wie bisher mit dem Dock).
- Weboberfläche: Download und Anleitung des alten PowerShell-Helper-Skripts entfernt (ersetzt durch `streamdeck-helper.exe`).

## 1. Hardware

- ESP32-S3-Board mit nativem USB (GPIO19 = D-, GPIO20 = D+).
  Bei Boards mit **zwei USB-C-Buchsen**:
  - **„COM“/„UART“** → zum Flashen und für die Log-Ausgabe (an den PC)
  - **„USB“/„OTG“** → hier kommt das Stream Deck dran
- **5 V für das Stream Deck:** Viele Boards geben im Host-Modus **keine** 5 V auf
  die USB-Buchse aus (dort sitzt eine Diode). Möglichkeiten:
  - Lötbrücke „USB-OTG“ bzw. „IN-OUT“ auf der Platine schließen, falls vorhanden
    (siehe Doku bzw. Schaltplan des Boards). Das Board dann über COM oder den 5V-Pin
    mit einem ausreichend starken Netzteil (≥ 1 A) versorgen.
  - oder einen USB-OTG-Adapter/Y-Kabel mit eigener 5-V-Einspeisung verwenden.
- Ohne 5 V auf VBUS meldet sich das Stream Deck nicht an.

## 2. Firmware bauen und flashen (ESP-IDF 5.3 – 6.x, Windows)

1. „ESP-IDF Tools Installer“ installieren (https://dl.espressif.com/dl/esp-idf/, Version 5.4/5.5).
2. Projekt entpacken, z.B. nach `C:\esp\streamdeck-usbip` (keine Leerzeichen/Umlaute im Pfad).
3. Board über die Buchse **„COM“** anschließen, COM-Port im Geräte-Manager nachsehen.
4. Startmenü → **„ESP-IDF 5.x CMD“**:

```bat
cd C:\esp\streamdeck-usbip
idf.py set-target esp32s3
idf.py build
idf.py -p COM5 flash monitor
```

Monitor beenden mit **Strg + ]**. Klappt das Flashen nicht: BOOT halten, RESET
kurz drücken, BOOT loslassen, erneut flashen.

Wichtig: Wurde schon einmal mit einer älteren Projektversion gebaut, vorher die Datei
**`sdkconfig`** im Projektordner löschen und `idf.py fullclean` ausführen – sonst
werden neue Einstellungen (z.B. die OTA-Partitionstabelle) nicht übernommen.

## 2a. WLAN einrichten (Webinterface)

1. Nach dem ersten Start (oder ohne erreichbares WLAN nach ~20 s) öffnet der ESP
   den Hotspot **„StreamDeck-Bridge-XXXX“**, Passwort **`streamdeck`**.
2. Mit Handy/Laptop verbinden – die Einrichtungsseite öffnet sich automatisch,
   sonst **http://192.168.4.1** aufrufen.
3. „Netzwerke suchen“ → WLAN antippen → Passwort eingeben → optional Hostname
   ändern → **Speichern & verbinden**.
4. Danach ist das Webinterface im normalen WLAN erreichbar:
   **http://streamdeck-bridge/** (falls der Router Hostnamen auflöst) bzw. über die
   IP-Adresse (steht im Router und im Monitor-Log). Der Hotspot schaltet sich
   60 s nach erfolgreicher Verbindung ab.

Das Webinterface zeigt außerdem:
- ob und welches **Stream Deck** angeschlossen ist (Modell, Hersteller, VID:PID,
  Seriennummer, USB-Geschwindigkeit),
- ob **ScoreIn** mit dem Dock und dem Stream Deck verbunden ist (IP, Nachrichten, „Trennen“-Knopf),
- die IP-Adresse, die in ScoreIn eingetragen werden kann,
- WLAN-Signal, Laufzeit, freien Speicher, Neustart.

**Mehrere WLANs:** Es lassen sich bis zu 8 WLANs speichern (z.B. Halle, Vereinsheim,
Zuhause). Der ESP verbindet sich automatisch mit dem stärksten bekannten WLAN.
Neue WLANs über „Netzwerke suchen“ → auswählen → Passwort → **Speichern & verbinden**
hinzufügen (ein Neustart ist nur bei geändertem Hostnamen nötig).

**WLAN löschen:**
- *Einzeln:* Webinterface → Netzwerk → „Gespeicherte WLANs“ → **Löschen** neben der
  SSID. Ist es das gerade verbundene WLAN, wechselt der ESP zu einem anderen
  gespeicherten WLAN bzw. öffnet den Setup-Hotspot, wenn keins mehr übrig ist.
- *Alle:* Webinterface → System → „Alle WLAN-Daten löschen“ oder **BOOT-Taste
  5 Sekunden** halten → Neustart in den Setup-Hotspot.

Das Hotspot-Passwort und den Standard-Hostnamen kannst du über
`idf.py menuconfig` → „StreamDeck Network Dock Bridge“ ändern.

Tipp: Im Router eine **feste IP (DHCP-Reservierung)** für den ESP einrichten.

> Läuft mit ESP-IDF 5.3 – 6.x. Bei 6.x wird der USB-Host-Stack (`espressif/usb`)
> beim ersten Build automatisch aus dem Component Registry geladen
> (Internet nötig, siehe `main/idf_component.yml`).

## 2b. Firmware-Update über das Webinterface (OTA)

Nach dem **ersten Flashen per USB** (das die OTA-Partitionstabelle anlegt) können
alle weiteren Versionen über das WLAN installiert werden:

1. Neue Version bauen: `idf.py build` (Version in der obersten `CMakeLists.txt`
   bei `PROJECT_VER` hochzählen).
2. Webinterface öffnen → **Firmware-Update** → Datei
   `build\streamdeck_usbip.bin` wählen → **Update installieren**.
3. Der ESP prüft die Datei (ESP32-S3-Firmware? dieses Projekt? Prüfsumme),
   schreibt sie in die freie Partition und startet neu.

Rückfallschutz: Die neue Firmware gilt erst als bestätigt, wenn sie sich nach dem
Start mit dem WLAN verbindet (ohne WLAN-Daten: nach 60 s). Stürzt sie vorher ab
oder wird der ESP vorher neu gestartet, startet automatisch wieder die alte Version.

Partitionen (4 MB Flash): `nvs` 20 KB, `otadata` 8 KB, `ota_0` und `ota_1` je 1,875 MB
(siehe `partitions.csv`).

## 3. ScoreIn verbinden

1. Elgato-Stream-Deck-Software am PC beenden (sie würde sich sonst ebenfalls mit
   dem Dock verbinden).
2. In ScoreIn die Network-Dock-/IP-Verbindung öffnen. Das Dock wird normalerweise
   automatisch gefunden (mDNS). Falls nicht: **IP-Adresse des ESP** eintragen
   (steht im Webinterface unter „ScoreIn-Verbindung“), **Port 5343**.
3. ScoreIn verbindet sich zuerst mit dem Dock (Port 5343) – auf dem Stream Deck wird
   Taste 2 „ScoreIn gefunden“ grün. Dann **Taste 8 „ScoreIn starten“** drücken: ScoreIn
   verbindet sich mit dem Stream Deck (Port 5344) und übernimmt das Display.

Wird das Stream Deck am ESP ab- und wieder angesteckt, meldet das Dock das an
ScoreIn, und ScoreIn verbindet sich selbstständig neu.


## 3a. Statusanzeige auf dem Stream Deck

Nach dem Einstecken zeigt das Stream Deck zuerst den Verbindungsstatus. ScoreIn
bekommt das Deck erst, wenn du es freigibst:

| Taste | Anzeige |
|---|---|
| 1 | **WLAN** + Name des WLANs – grün = verbunden, rot = nicht verbunden / Setup-Modus |
| 2 | **ScoreIn gefunden** + IP des PCs – grün, sobald ScoreIn mit dem Dock verbunden ist, sonst rot „wartet …“ |
| 3 | **Dock-IP** + Port – die Adresse, die man in ScoreIn eintragen kann |
| 4 | **Signal** – WLAN-Empfang in dBm (grün gut, gelb mittel, orange schwach) |
| 8 | **ScoreIn starten** – grün, sobald ScoreIn gefunden wurde; drücken = Deck an ScoreIn übergeben |

Ablauf: ScoreIn verbindet sich zunächst nur mit dem Dock (Taste 2 wird grün). Erst
nach Druck auf Taste 8 meldet das Dock das Stream Deck, ScoreIn verbindet sich und
übernimmt das Display. Verliert ScoreIn die Verbindung zum Dock länger als 3 s oder
wird das Deck neu angesteckt, erscheint wieder die Statusanzeige.

Im Webinterface (Bereich „ScoreIn-Verbindung“) gibt es dafür zusätzlich die Knöpfe
**„Stream Deck an ScoreIn übergeben“** und **„Statusanzeige zurückholen“**.

Unterstützt: Stream Deck XL, XL (2022), MK.2, Original V2. Andere Modelle werden
ohne Statusanzeige direkt an ScoreIn übergeben.

Die Tastenbilder erzeugt der ESP selbst (eingebettete Schrift aus
`tools/gen_font.py`, eigener JPEG-Encoder in `main/jpeg_enc.c`).

## 3b. PC-Lautstärke (Tasten 9–13) und Rückkehr zur Statusanzeige (Taste 32)

In der Statusanzeige steuern die Tasten 9–13 die Lautstärke des PCs, auf dem ScoreIn läuft:

| Taste | Funktion |
|---|---|
| 9 | **Mute** – Stummschaltung ein/aus (rot = stumm) |
| 10 | **–** leiser (−5 %) |
| 11 | **Lautstärke** in % (Anzeige, alle 2 s aktualisiert) |
| 12 | **+** lauter (+5 %, hebt Stumm auf) |
| 13 | **100 %** (hebt Stumm auf) |
| 16 | **Hallen-TV erweitert**: eigene Seite mit allen Schaltflächen der Service-Seite, Zurück auf Taste 5 (ab 2.14.0, nur XL; Helper ab 2.5) |
| 15 | **Sprecher** am Hallen-TV: grün AN / rot AUS, drücken = umschalten (ab 2.13.0, nur XL; braucht streamdeck-helper.exe ab 2.4 mit Hallen-TV-Token) |

Dafür läuft auf dem PC das PowerShell-Skript `streamdeck-helper.ps1`. Herunterladen
im Webinterface unter „PC-Lautstärke“ → **Helper-Skript herunterladen**: Schlüssel,
Port und die IP des ESP sind darin schon eingetragen (ohne gespeicherten Schlüssel
erzeugt der ESP dabei einen), die Anleitung zum Einrichten (Speicherort, Firewall,
Test, Autostart) steht als Kommentar oben im Skript. Der Helper nimmt nur Befehle vom
ESP und vom PC selbst an – ändert sich die IP des ESP, das Skript neu herunterladen
(oder dem ESP im Router eine feste IP geben).

Die IP-Adresse des PCs übernimmt der ESP aus der ScoreIn-Verbindung zum Dock (nach
einem Neustart des ESP also erst, wenn sich ScoreIn wieder verbunden hat).

**Taste 32 fünf Sekunden halten** holt die Statusanzeige zurück – auch wenn ScoreIn das
Deck gerade steuert (nur Stream Deck XL). Ein-/ausschaltbar im Webinterface unter
„ScoreIn-Verbindung“ (Standard: ein). ScoreIn bekommt den Druck auf Taste 32 einmal mit.
Erst wenn die Taste losgelassen ist, reagiert die Statusanzeige wieder; mit Taste 8
geht das Deck wie gewohnt zurück an ScoreIn.

## 3c. Einstellungen sichern

Webinterface → „Einstellungen sichern“ → **Sicherung herunterladen** speichert alle
Einstellungen als JSON-Datei: gespeicherte WLANs **mit Passwörtern**, Hostname,
Helper-Schlüssel und die USB-Einstellung. Mit **Wiederherstellen** wird die
Datei wieder eingespielt (ersetzt die bisherigen Einstellungen, danach Neustart) –
z.B. nach dem Flashen eines neuen ESP.

## 3d. Schneller Bildaufbau (ab 2.8.0)

Der ESP32-S3 kann USB nur mit Full-Speed. Das Stream Deck XL hat für die Tastenbilder
einen *Interrupt*-Endpoint – den bedient ein Full-Speed-Host nur **einmal pro
Millisekunde mit 64 Byte** (≈ 64 KB/s). Ein Tastenbild (4–8 KB) braucht so 60–130 ms,
alle 32 Tasten mehrere Sekunden.

Ab 2.8.0 spricht der ESP diesen Endpoint als **Bulk**-Endpoint an: Die Pakete gehen
direkt hintereinander, ohne Wartezeit pro Millisekunde (bis etwa 10× schneller). Auf der
Leitung sind beide Transaktionsarten identisch, das Stream Deck merkt keinen Unterschied.

- Webinterface → **Stream Deck (USB)** → „Schneller Bildaufbau“ (Standard: ein). Die Zeile
  „Bildübertragung“ zeigt, was gerade benutzt wird.
- Treten mit Bulk wiederholt Fehler auf, schaltet der ESP automatisch und dauerhaft auf
  Interrupt zurück (Haken ist dann aus) und verbindet das Deck neu.

## 3e. Überlappende Übertragung, größerer Empfangspuffer, Messwerte (ab 2.9.0)

- **Überlappende Übertragung** (Webinterface → Stream Deck (USB), Standard: ein): Der ESP
  gibt bis zu 3 Bildpakete gleichzeitig an den USB-Controller. Damit entsteht zwischen
  zwei Paketen keine Pause mehr, in der der ESP erst die Bestätigung abwartet. Die
  Reihenfolge bleibt erhalten; ScoreIn bekommt jede Bestätigung wie bisher. Umschalten
  wirkt sofort, ohne Neuverbinden.
- **Größerer TCP-Empfangspuffer** (32 KB statt 11 KB, mehr WLAN-Empfangspuffer): ScoreIn
  kann mehr Bilddaten am Stück senden, ohne auf den ESP zu warten.
  **Wichtig:** Diese Einstellung steht in `sdkconfig.defaults` und wirkt nur bei einer
  frischen Konfiguration. Vor dem ersten Bauen von 2.9.0 die Datei `sdkconfig` im
  Projektordner löschen und `idf.py fullclean` ausführen, danach normal `idf.py build`.
- **Messwerte Bildaufbau** (Webinterface, unter den Schaltern): Für den letzten Aufbau
  Anzahl Tastenbilder, Datenmenge und Gesamtdauer, davon die Zeit, in der USB beschäftigt
  war (mit KB/s und Anzahl gleichzeitiger Pakete), und die Zeit „Warten auf ScoreIn“.
  Ist die Wartezeit der größte Teil, bestimmt der PC (ScoreIn erzeugt die Bilder
  nacheinander) das Tempo – schnellere Firmware hilft dann nicht mehr.

## 3f. ScoreIn mit Spiel starten – Tasten 25–28 (ab 2.10.0, nur Stream Deck XL)

In der untersten Reihe der Statusanzeige: **2 × 15**, **2 × 20**, **2 × 25**, **2 × 30** Minuten.
Ein Druck schickt den Auftrag an `streamdeck-helper.exe` (ab Version 2.0) am ScoreIn-PC: Läuft ScoreIn,
wird es beendet, dann neu gestartet, die Spielzeit des eingestellten Spiels (Standard „Heim gegen Gast“)
gesetzt und das Spiel geöffnet. Danach wie gewohnt **Taste 8** zum Übergeben drücken.

- Die Taste zeigt den Fortschritt: gelb „startet … s“, grün „✓ gestartet – Taste 8“, rot „✗ Fehler“
  mit Kurzgrund (z.B. „Helper 2.0 nötig“, „Spiel fehlt“); die genaue Meldung steht im Webinterface.
- Dieselben vier Knöpfe gibt es im Webinterface (Bereich PC-Lautstärke & ScoreIn), `POST /api/scorein min=20`.
- Die PC-Adresse merkt sich der ESP jetzt dauerhaft (NVS `helper/ip`), damit der Start auch funktioniert,
  wenn ScoreIn seit dem Einschalten des ESP noch nicht verbunden war.
- Helper-Befehle: `GET /scorein/start?min=20&key=…`, danach Abfrage `GET /scorein/status?key=…`.

## 3g. LED-Wand – Presets und „Schwarz“ am Novastar VX400 (Tasten 17–24, ab 2.11.0, nur Stream Deck XL)

In der dritten Reihe der Statusanzeige stehen die Presets, die auf dem VX400 gespeichert sind – mit ihren
Namen vom Gerät (Tasten 17–23, bis zu 7, sortiert wie am Gerät). Ein Druck lädt das Preset auf die LED-Wand.
**Taste 24 „Schwarz“** blendet die LED-Wand ab (FTB, Fade to Black), ein zweiter Druck macht sie wieder hell.

- Preset-Tasten: **orange** „● läuft“ = gerade auf der LED-Wand, **blau** „laden ▶“, **gelb** „lädt …“,
  **rot** „✗ Fehler“ (Grund im Webinterface), **grau** „nicht erreichbar“.
- Taste 24: **dunkel** „Schwarz – abblenden“, **rot** „SCHWARZ – drücken: hell“ solange die Wand schwarz ist,
  **gelb** „schaltet …“. Nach jedem Druck prüft der ESP, ob die Wand wirklich umgeschaltet hat.
- Neue, umbenannte oder gelöschte Presets erscheinen nach spätestens 5 Sekunden.
- Webinterface: Bereich **LED-Wand – Novastar VX400** mit denselben Knöpfen, ein/aus und Adresse
  (Standard `http://10.20.10.76:19999/web/unico/unicos/index.html`, die IP allein genügt). NVS `nova/on`, `nova/url`.
- Der ESP spricht den VX400 über die Schnittstelle seiner Weboberfläche an (Port 19999), wie die Tablet-App:
  Kopfzeilen `ip`, `port: 8088`, `protocol: http`; Schlüssel = JWT (HS256) aus Seriennummer und Startzeit
  (`GET /unico/v1/node/open-detail`), Liste `GET /unico/v1/preset`, Laden `POST /unico/v1/preset/apply`,
  Zustand „Schwarz“ aus `GET /unico/v1/screen/list-detail` (`ftb.enable`), Schalten mit
  `{"screenGuidList":[…],"ftb":{"enable":1,"time":…}}` an `POST /unico/v1/ucenter/screen/ftb`
  (sonst `PUT /unico/v1/screen/ftb`). Geschaltet werden die Bildschirme, die in den Presets vorkommen
  (die LED-Wand, nicht der Monitorausgang). Kein Passwort nötig; nach einem Neustart des VX400 wird der
  Schlüssel neu berechnet.
- API des ESP: `GET /api/novastar`, `POST /api/novastar` (`on=1&url=…`), `POST /api/novastar/apply` (`i=0…7`),
  `POST /api/novastar/black` (umschalten).

## 3h. Mehr Rechenleistung: 240 MHz und Compiler-Optimierung „Leistung“ (ab 2.12.0)

In `sdkconfig.defaults` stehen zwei neue Einstellungen:

```
CONFIG_ESP_DEFAULT_CPU_FREQ_MHZ_240=y   # Prozessor 240 statt 160 MHz
CONFIG_COMPILER_OPTIMIZATION_PERF=y     # Compiler optimiert auf Geschwindigkeit (-O2) statt Größe
```

Der ESP rechnet damit schneller, vor allem beim Zeichnen und Verkleinern der Tastenbilder (JPEG)
und beim Datenverkehr; er braucht etwas mehr Strom und wird etwas wärmer, die Firmware wird etwas
größer (passt weiterhin in die OTA-Partition). Beides sind **Einstellungen beim Bauen**: Sie wirken
nur, wenn vor dem Bauen die Datei `sdkconfig` gelöscht wird (siehe Kapitel 2). Im Webinterface unter
**Firmware** stehen zur Kontrolle **Prozessor** (MHz) und **Optimierung**.
**Zurückschalten:** die beiden Zeilen aus `sdkconfig.defaults` entfernen, `sdkconfig` löschen, neu bauen.

## 4. Grenzen & Hinweise

- **Full-Speed (12 Mbit/s):** Der ESP32-S3 kann USB nur mit Full-Speed. Geräte wie
  das Stream Deck XL melden trotzdem High-Speed-Paketgrößen; die Firmware begrenzt
  diese auf 64 Byte und schickt Tastenbilder als HID SET_REPORT über den
  Control-Kanal (abschaltbar in `menuconfig`). Das Neuzeichnen aller Tasten dauert
  dadurch etwas länger als direkt am PC.
- Nur **ein** Stream Deck pro ESP, nur **ein** Client (ScoreIn) gleichzeitig –
  eine neue Verbindung ersetzt die alte.
- Kein Passwortschutz: Jeder im selben Netz kann sich mit den Ports 5343/5344 und
  dem Webinterface verbinden. Am besten in einem eigenen WLAN betreiben.
- Das Network-Dock-Protokoll ist nicht offiziell dokumentiert; die Umsetzung folgt
  der Open-Source-Bibliothek `@elgato-stream-deck/tcp` (MIT-Lizenz) und wurde gegen
  deren Originalcode getestet.


## 5. Fehlersuche

| Symptom | Ursache / Lösung |
|---|---|
| Kein „Neues USB-Gerät“ im Log | Keine 5 V am OTG-Port, falsche Buchse, Kabel ohne Datenleitungen; Stream Deck ab- und wieder anstecken |
| ScoreIn findet das Dock nicht automatisch | mDNS im Netz blockiert → IP-Adresse des ESP und Port 5343 manuell eintragen |
| „Dock verbunden – kein Stream Deck“ | Stream Deck am ESP nicht erkannt (siehe erste Zeile) |
| Tasten gehen, Bilder fehlen | Log auf Zeilen „Bild/Output … STALL“ prüfen; ggf. in `menuconfig` „Tastenbilder … per SET_REPORT“ umschalten |
| Verbindung bricht ab | WLAN-Signal prüfen (Webinterface), Elgato-Software am PC beenden |
| Update: „Keine OTA-Partition vorhanden“ | Einmal per USB flashen (`sdkconfig` vorher löschen) |
| Update: „Keine App-Firmware“ | Falsche Datei – `streamdeck_usbip.bin` nehmen, nicht bootloader/merged |
| Hotspot-Seite öffnet sich nicht | Manuell http://192.168.4.1 aufrufen; mobile Daten am Handy kurz aus |


## Dateien

- `main/deck_usb.c`     – USB-Host: Stream Deck als HID-Gerät, Full-Speed-Workaround
- `main/cora_server.c`  – Network-Dock-Nachbildung (CORA-Protokoll, Ports 5343/5344)
- `main/deck_backend.h` – Schnittstelle zwischen beiden
- `main/deck_ui.c`      – Statusanzeige auf dem Deck + Übergabe an ScoreIn (Taste 8)
- `main/json_lite.c`    – kleiner JSON-Parser (für die Sicherung)
- `main/helper.c`       – Verbindung zum PC-Helper (Lautstärke)
- `main/streamdeck-helper.ps1` – Vorlage des Helper-Skripts (Platzhalter @@KEY@@ usw. füllt der ESP beim Download)
- `main/backup.c`       – Sicherung/Wiederherstellung der Einstellungen
- `main/tile_render.c`  – Kacheln zeichnen (Farbe + Text)
- `main/jpeg_enc.c`     – kleiner JPEG-Encoder für die Tastenbilder
- `main/font_data.c`    – eingebettete Schrift (erzeugt von `tools/gen_font.py`)
- `main/wifi_mgr.c`     – WLAN (mehrere Netze), Setup-Hotspot, Captive-DNS, BOOT-Reset
- `main/web_ui.c`       – Webserver + JSON-API
- `main/ota.c`          – Firmware-Update + Rückfallschutz
- `main/index.html`     – Weboberfläche (wird in die Firmware eingebettet)
- `main/main.c`         – Start, mDNS
- `partitions.csv`      – Partitionstabelle mit zwei App-Partitionen
