# Handbuch: Stream Deck über WLAN (ESP32-S3 „Network Dock“)

> **Stand:** 02.01.2027 – Firmware 3.1.0 (fertige .bin: 3.0.0) · Windows-Helper 3.1.0 · Tablet-App „ScoreIn Helper“ 7.1 · nuLiga-Import 1.9 · ScoreIn Studio 3.1 mit Studio-API · Stream Deck XL. Überblick: [Release-3.0.md](Release-3.0.md)

---

### Inhalt

 1. Was ist das?
 2. Hardware
 3. Firmware bauen und flashen
 4. Ersteinrichtung (WLAN)
 5. ScoreIn verbinden
 6. Bedienung am Stream Deck
 7. Das Webinterface
 8. PC-Helper: Lautstärke, Ausgabegerät, ScoreIn starten
 9. Tablet-App „ScoreIn Helper“ (Lautstärke, Spielstart, ScoreIn-Fernbedienung)
10. Firmware-Update über WLAN
11. Sicherung und Wiederherstellung
12. Fehlersuche
13. Technische Daten
14. Downloads: Quellcode, Firmware, Android-App, nuLiga-Import
15. nuLiga-Import am PC
16. Lizenz und Hinweise

---

### 1. Was ist das?

Ein ESP32-S3 macht aus einem per USB angeschlossenen **Elgato Stream Deck** ein
**WLAN-Stream-Deck**. Der ESP gibt sich im Netzwerk als offizielles
**„Stream Deck Network Dock“** von Elgato aus. ScoreIn Studio findet dieses Dock
automatisch und steuert das Stream Deck darüber, als wäre es direkt am PC angesteckt.

```
[Stream Deck XL] --USB--> [ESP32-S3] ~~~ WLAN ~~~ [PC mit ScoreIn Studio]
```

**Für ScoreIn selbst muss am PC nichts installiert werden.** Für Lautstärke, Spielstart, LED-Wand und Hallen-TV
läuft am PC der **PC-Helper** `streamdeck-helper.exe` (Kapitel 8) – die zentrale Stelle, mit der sich ESP und Tablet-App verbinden.

Zusätzlich bietet der ESP:

- eine **Statusanzeige auf dem Stream Deck** (WLAN, ScoreIn, IP, Signal), bevor ScoreIn das Deck übernimmt,
- **Lautstärke-Tasten** für den ScoreIn-PC (Mute, leiser, Anzeige, lauter, 100 %),
- **Spielstart-Tasten**: ScoreIn mit dem Spiel „Heim gegen Gast“ und 2 × 15 / 20 / 25 / 30 Minuten (neu) starten,
- **LED-Wand-Tasten**: Presets des Novastar VX400 mit ihren Namen laden und die Wand schwarz schalten (ab 2.11.0),
- ein **Webinterface** für alle Einstellungen (WLAN, Firmware-Update, Sicherung …).

Dazu gehören die **Tablet-App „ScoreIn Helper“** (Kapitel 9: Lautstärke, Spielstart, ScoreIn-Fernbedienung, Presets und „Schwarz“ der LED-Wand) und der **nuLiga-Import** am ScoreIn-PC (Kapitel 15: Spiele aus nuLiga in ScoreIn anlegen).

---

### 2. Hardware

| Teil                           | Hinweis                                                                        |
|--------------------------------|--------------------------------------------------------------------------------|
| ESP32-S3-Board mit nativem USB | z.B. ESP32-S3-DevKit mit 16 MB Flash und **zwei USB-C-Buchsen**                |
| Stream Deck                    | getestet: **Stream Deck XL**; Statusanzeige auch für MK.2 und Original V2      |
| Netzteil                       | 5 V, mind. 1 A (das Stream Deck XL braucht deutlich mehr als ein Board allein) |

**Anschlüsse bei Boards mit zwei USB-C-Buchsen:**

- **„COM“ / „UART“** → zum Flashen und für die Log-Ausgabe (an den PC)
- **„USB“ / „OTG“** → hier wird das **Stream Deck** angeschlossen

**5 V für das Stream Deck:** Viele Boards geben im Host-Betrieb keine 5 V auf die
OTG-Buchse aus. Dann entweder die Lötbrücke „USB-OTG“ bzw. „IN-OUT“ auf dem Board
schließen (falls vorhanden) oder einen USB-OTG-Adapter mit eigener 5-V-Einspeisung
verwenden. Ohne 5 V meldet sich das Stream Deck nicht.

![ESP32 Montage und Anschluss.png](images/ESP32-Montage-und-Anschluss.png)

---

### 3. Firmware bauen und flashen

Voraussetzung: **ESP-IDF 5.3 bis 6.x** (getestet mit 6.1.1) unter Windows.

1. ESP-IDF installieren (ESP-IDF Tools Installer von Espressif).
2. Projekt entpacken, z.B. nach `C:\esp\streamdeck-usbip` (Pfad ohne Leerzeichen und Umlaute).
3. Board über die Buchse **„COM“** am PC anschließen, COM-Port im Geräte-Manager nachsehen.
4. Startmenü → **„ESP-IDF … CMD“ / „ESP-IDF … PowerShell“**:

```bat
cd C:\esp\streamdeck-usbip
idf.py set-target esp32s3
idf.py build
idf.py -p COM5 flash monitor
```

- Monitor beenden mit **Strg + ]**.
- Klappt das Flashen nicht: **BOOT** halten, **RESET** kurz drücken, BOOT loslassen, erneut flashen.
- Wurde vorher schon eine ältere Projektversion gebaut: die Datei `sdkconfig` im  
  Projektordner löschen und `idf.py fullclean` ausführen.  
  **Beim Wechsel auf 2.9.0 ist das Pflicht**, sonst fehlt der größere WLAN-/TCP-Empfangspuffer (Kapitel 7.1).
- Beim ersten Build mit ESP-IDF 6.x lädt `idf.py` den USB-Host-Baustein  
  (`espressif/usb`) und mDNS automatisch nach – dafür ist Internet nötig.

Das Flashen per USB ist nur **einmal** nötig. Alle weiteren Versionen lassen sich über
das Webinterface aufspielen (Kapitel 10).

---

### 4. Ersteinrichtung (WLAN)

1. ESP mit Strom versorgen. Ohne gespeichertes WLAN öffnet er den **Setup-Hotspot**  
   `StreamDeck-Bridge-XXXX` (XXXX = Teil der Seriennummer), Passwort `streamdeck`.
2. Mit Handy oder Laptop mit diesem Hotspot verbinden. Die Einrichtungsseite öffnet  
   sich meist von selbst, sonst [**http://192.168.4.1**](http://192.168.4.1) aufrufen.
3. Im Bereich **Netzwerk** auf **„Netzwerke suchen“** tippen, das WLAN antippen,  
   Passwort eingeben, optional den Hostnamen ändern → **„Speichern & verbinden“**.

![Netzwerk-Bereich im Setup-Hotspot](images/09-setup-hotspot-netzwerk.png)

4. Der ESP verbindet sich mit dem WLAN. Das Webinterface ist danach im normalen WLAN  
   erreichbar unter [**http://streamdeck-bridge/**](http://streamdeck-bridge/) (wenn der Router Hostnamen auflöst)  
   oder über die **IP-Adresse** des ESP (steht im Router, auf Taste 3 des Stream Decks  
   und im Webinterface).

> **Tipp:** Im Router (z.B. FRITZ!Box) dem ESP eine **feste IP-Adresse** geben
> (DHCP-Reservierung). Das erleichtert ScoreIn und den PC-Helper (erlaubte Geräte).

**Mehrere WLANs:** Bis zu **8 WLANs** lassen sich speichern (z.B. Halle, Vereinsheim,
Zuhause). Der ESP verbindet sich automatisch mit dem stärksten bekannten WLAN. Ist keins
erreichbar, öffnet er nach ca. 20 Sekunden wieder den Setup-Hotspot.

---

### 5. ScoreIn verbinden

1. **Elgato-Stream-Deck-Software am PC beenden** – sie würde sich sonst ebenfalls mit dem Dock verbinden.
2. Stream Deck am ESP anstecken. Es zeigt die **Statusanzeige** (Kapitel 6).
3. In ScoreIn Studio die Stream-Deck-Verbindung über IP / Network Dock öffnen. Das Dock  
   wird normalerweise **automatisch gefunden** (mDNS). Falls nicht: **IP-Adresse des ESP**  
   und **Port 5343** eintragen.
4. Sobald ScoreIn mit dem Dock verbunden ist, wird **Taste 2 „ScoreIn gefunden“** grün.
5. **Taste 8 „ScoreIn starten“** drücken → ScoreIn übernimmt das Stream Deck.

> **Hinweis zur Lizenz:** ScoreIn verlangt für Stream Deck XL / Network Dock ggf. das
> Add-on „Streamdeck +“.

**Zurück zur Statusanzeige:**

- **Taste 32 fünf Sekunden gedrückt halten** (nur Stream Deck XL, im Webinterface abschaltbar), oder
- im Webinterface **„Statusanzeige zurückholen“**, oder
- automatisch, wenn ScoreIn die Verbindung länger als 3 Sekunden verliert.

Danach mit Taste 8 wieder an ScoreIn übergeben.

---

### 6. Bedienung am Stream Deck

Nach dem Einstecken (und immer, bevor ScoreIn übernimmt) zeigt das Stream Deck die
**Statusanzeige**:

![Statusanzeige auf dem Stream Deck XL (Firmware 3.0, Darstellung)](images/11-stream-deck-statusanzeige-3.0.png)

Die Tasten sind in vier Reihen zu je acht angeordnet (Taste 1 oben links, Taste 32 unten rechts):

| Reihe | Tasten | Inhalt |
|---|---|---|
| 1 | 1–8 | Status: WLAN (1), ScoreIn (2), Dock-IP (3), Signal (4), **ScoreIn starten** (8) |
| 2 | 9–16 | PC-Lautstärke (9–13), frei (14), **Sprecher** am Hallen-TV (15), **Hallen-TV erweitert** (16) |
| 3 | 17–24 | LED-Wand: Presets (17–23) und **An / Aus / Auto** (24) |
| 4 | 25–32 | Spiel starten (25–28), frei (29), **eigene Spielzeit** starten (30) und festlegen (31); Taste 32 **5 s halten** = zurück zur Statusanzeige |

| Taste | Anzeige             | Bedeutung / Funktion                                                                    |
|-------|---------------------|-----------------------------------------------------------------------------------------|
| 1     | **WLAN** + Name     | grün = verbunden, rot = nicht verbunden bzw. Setup-Modus                                |
| 2     | **ScoreIn**         | grün „gefunden“ + IP des PCs, sobald ScoreIn mit dem Dock verbunden ist; rot „wartet …“ |
| 3     | **Dock-IP** + Port  | IP-Adresse des ESP – zum Eintragen in ScoreIn                                           |
| 4     | **Signal**          | WLAN-Empfang in dBm: grün gut, gelb mittel, orange schwach                              |
| 8     | **ScoreIn starten** | grün, sobald ScoreIn gefunden wurde – **drücken = Stream Deck an ScoreIn übergeben**    |
| 9     | **Mute**            | Ton am ScoreIn-PC aus/an (rot „STUMM“ = stumm)                                          |
| 10    | **–**               | leiser (Standard −5 %)                                                                  |
| 11    | **Lautstärke**      | aktuelle Lautstärke des PCs in % (rot = stumm)                                          |
| 12    | **+**               | lauter (Standard +5 %), hebt Stumm auf                                                  |
| 13    | **100 %**           | volle Lautstärke, hebt Stumm auf                                                        |
| 15    | **Sprecher**        | Sprecher am Hallen-TV: grün „AN“ / rot „AUS“, **drücken = umschalten** (ab Firmware 2.13.0, Helper 2.4 mit Token) |
| 16    | **Hallen-TV erweitert** | öffnet die Seite mit allen Schaltflächen des Hallen-TV (ab Firmware 2.14.0, Helper 2.5) – siehe unten |
| 17–23 | **Presets** der LED-Wand | Presets des Novastar VX400 mit ihren Namen vom Gerät (bis zu 7) – **drücken = Preset laden**; orange „● läuft“ = gerade auf der LED-Wand |
| 24    | **LED-Wand An / Aus / Auto** | jeder Druck schaltet weiter: **AN** (grün, Wand hell) → **AUS** (rot, Wand schwarz) → **AUTO (15 Min.)** (orange, hell – schwarz nach der im PC-Helper eingestellten Zeit ohne Tablet/ESP) → AN. „Auto“ gibt es nur, wenn im Helper „automatisch schwarz“ aktiviert ist; die Minuten stehen in Klammern. Ab Firmware 3.1 mit Helper 3.1 – ältere: Taste „Schwarz“ (abblenden / wieder hell) |
| 25    | **2 × 15** Minuten  | das im Helper gewählte Spiel mit 2 × 15 Min. starten – siehe unten                      |
| 26    | **2 × 20** Minuten  | wie 25, mit 2 × 20 Min.                                                                 |
| 27    | **2 × 25** Minuten  | wie 25, mit 2 × 25 Min.                                                                 |
| 28    | **2 × 30** Minuten  | wie 25, mit 2 × 30 Min.                                                                 |
| 30    | **2 × N** Minuten   | wie 25, mit der eigenen Spielzeit (orange; ab Firmware 2.14.0, Helper 2.5) |
| 31    | **Eigene Spielzeit festlegen** | öffnet den Ziffernblock – siehe unten |
| 32    | –                   | **5 Sekunden halten** = zurück zur Statusanzeige, auch wenn ScoreIn das Deck steuert    |

**Spiel starten (Tasten 25–28 und 30, nur Stream Deck XL):** Ein Druck schickt den Auftrag an den PC-Helper (Kapitel 8). Er startet das im Helper gewählte Spiel über die Studio-API – Ablauf siehe Kapitel 8.4 (laufende Uhr anhalten, Spielzeit setzen, Spiel öffnen, zurücksetzen, Black-Out aus, LED-Wand hell, Preset, Hotkey). Die Taste zeigt den Fortschritt: **gelb** „startet … s“, dann **grün** „✓ gestartet“ oder **rot** „✗ Fehler“ mit Kurzgrund. Während ein Start läuft, sind die anderen Spielstart-Tasten gesperrt; sie sind **grau**, solange der Helper nicht erreichbar ist. Danach wie gewohnt **Taste 8** drücken, sobald Taste 2 „ScoreIn gefunden“ zeigt.

**LED-Wand (Tasten 17–24, ab Firmware 2.11.0, nur Stream Deck XL):** Die Tasten 17–23 zeigen die Presets, die auf dem Novastar VX400 gespeichert sind – mit ihren Namen vom Gerät, sortiert wie am Gerät. Ein Druck lädt das Preset auf die LED-Wand. Farben: **orange** „● läuft“ = gerade auf der LED-Wand, **blau** „laden ▶“, **gelb** „lädt …“, **rot** „✗ Fehler“ (Grund im Webinterface), **grau** „nicht erreichbar“. **Taste 24 „Schwarz“** blendet die LED-Wand ab (FTB, Fade to Black), ein zweiter Druck macht sie wieder hell; solange sie schwarz ist, ist die Taste **rot**. Geschaltet wird nur die LED-Wand, nicht der Monitorausgang. Neue, umbenannte oder gelöschte Presets erscheinen nach spätestens 5 Sekunden. Der ESP fragt die LED-Wand über den PC-Helper ab (Firmware 3.0, Helper 3.0); die Adresse des VX400 steht im Helper (Kapitel 8.3).

Die Tasten 9–13 sind **grau**, solange der PC-Helper nicht eingerichtet oder
nicht erreichbar ist (Kapitel 8).

**Sprecher (Taste 15, ab Firmware 2.13.0, nur Stream Deck XL):** Zeigt, ob der Sprecher am Hallen-TV („Handball Display System“) an ist – **grün „AN“** oder **rot „AUS“**, alle 5 Sekunden neu. Ein Druck schaltet um; währenddessen ist die Taste **gelb** „schaltet …“. Der ESP fragt über den Windows-Helper (ab 2.4), dort stehen Adresse und Token (Kapitel 8.3). **Grau** „Hallen-TV einrichten“ = im Helper kein Token oder Helper älter als 2.4; grau „PC-Helper fehlt“ = Helper nicht erreichbar. Taste 14 bleibt als Abstand frei.

**Seite „Hallen-TV“ (Taste 16, ab Firmware 2.14.0, Helper 2.5):** Alle Schaltflächen der Service-Seite des Hallen-TV, angeordnet wie auf der Webseite: Reihe 1 die Umschalter **Auto Off, Auto Off 60 s, Sprecher, Musik** – Hintergrund in der Farbe der Webseite (grün = an, rot = aus), dazu in Worten der Zustand (**AN/AUS** bzw. **AKTIV/INAKTIV**) und was ein Druck tut („drücken: aus“, „→ aktivieren“), Reihe 2 **Caches löschen, Restart Videodj, Restart Desktop, Reboot**, Reihe 3 **TV On, TV Off**. Die vier Befehle der Reihe 2 brauchen zur Sicherheit einen **zweiten Druck innerhalb von 3 Sekunden** (die Taste zeigt orange „nochmal drücken“). Während gesendet wird, ist die Taste gelb, danach kurz grün „✓ gesendet“ oder rot „✗ Fehler“. **Taste 5 „◀ Zurück“** führt zurück zur Statusanzeige.

![Seite „Hallen-TV“ auf dem Stream Deck XL (Darstellung)](images/13-stream-deck-hallen-tv.png)

**Eigene Spielzeit (Tasten 30/31, ab Firmware 2.14.0, Helper 2.5):** Taste 30 startet das Spiel wie die Tasten 25–28, aber mit der eigenen Spielzeit (Standard 2 × 25). Taste 31 öffnet den Ziffernblock: Ziffern 1–9 links, 0 unter der Anzeige, die Anzeige zeigt „2 × … Minuten“. Erlaubt sind **1 bis 99 Minuten je Halbzeit** – höchstens zwei Ziffern, keine führende Null (gesperrte Ziffern sind grau). **OK** ist nur grün, wenn der Wert gültig ist, und speichert ihn im PC-Helper (gilt damit auch für das Drehrad in der App); **Löschen** nimmt die letzte Ziffer weg; **Abbruch** geht ohne Änderung zurück. 

![Ziffernblock „Eigene Spielzeit festlegen“ (Darstellung)](images/14-stream-deck-eigene-spielzeit.png)

Hat ScoreIn das Deck übernommen, gehören **alle Tasten ScoreIn** – Lautstärke-, LED-Wand- und Spielstart-Tasten
gibt es dann nicht. Ausnahme: Taste 32 (5 s halten) wird immer erkannt; ScoreIn bekommt den
Druck auf Taste 32 dabei aber einmal mit.

---

### 7. Das Webinterface

Aufruf im Browser: [**http://streamdeck-bridge/**](http://streamdeck-bridge/) oder **http://<IP des ESP>/**
(im Setup-Hotspot: [**http://192.168.4.1**](http://192.168.4.1)). Die Seite aktualisiert sich alle 2 Sekunden
von selbst. Es gibt kein Passwort – das Webinterface ist für jeden im selben WLAN erreichbar.

![Gesamtansicht des Webinterfaces (Firmware 3.0)](images/00-uebersicht-3.0.png)

#### 7.1 Stream Deck (USB)

![Bereich Stream Deck](images/01-stream-deck-3.0.png)

Zeigt, ob und welches Stream Deck am ESP angeschlossen ist:

| Feld                 | Bedeutung                                                                                                                                                                                                                      |
|----------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Überschrift + Punkt  | Modellname mit grünem Punkt = Stream Deck erkannt; „Kein Gerät angeschlossen“ = keins erkannt                                                                                                                                  |
| Hersteller / Produkt | wie vom Gerät gemeldet (z.B. Elgato / Stream Deck XL)                                                                                                                                                                          |
| VID:PID              | USB-Kennung (Stream Deck XL: `0fd9:006c`)                                                                                                                                                                                      |
| Seriennummer         | Seriennummer des Stream Decks                                                                                                                                                                                                  |
| Geräteversion        | Firmware-Stand des Stream Decks                                                                                                                                                                                                |
| USB                  | Geschwindigkeit. Der ESP32-S3 kann nur **Full-Speed (12 Mbit/s)**. „Paketgrößen-Workaround aktiv“ ist beim XL normal (das XL meldet High-Speed-Paketgrößen, die der ESP anpasst).                                              |
| Bildübertragung      | Wie die Tastenbilder zum Stream Deck gehen: **Bulk-OUT (schnell)** = normal ab 2.8.0; **Interrupt-OUT (langsam)** = schneller Bildaufbau aus oder automatisch abgeschaltet; SET_REPORT (Control) = Notlösung für andere Geräte |

**Schalter (ab 2.8.0 / 2.9.0):**

- **☑ Schneller Bildaufbau** (Standard: ein) – Tastenbilder per USB-**Bulk** statt Interrupt senden. Über Interrupt schafft ein Full-Speed-Host nur 64 Byte pro Millisekunde, ein Tastenbild braucht dann 60–130 ms. Mit Bulk gehen die Pakete direkt hintereinander (bis etwa 10× schneller). Beim Umschalten wird das Stream Deck kurz neu verbunden. Treten mit Bulk wiederholt Fehler auf, schaltet der ESP selbst dauerhaft auf Interrupt zurück (Haken ist dann aus).
- **☑ Überlappende Übertragung** (Standard: ein, ab 2.9.0) – der ESP gibt bis zu **3 Bildpakete gleichzeitig** an den USB-Controller, damit zwischen zwei Paketen keine Pause entsteht. Reihenfolge und Bestätigungen an ScoreIn bleiben gleich. Wirkt sofort, ohne Neuverbinden.

**Messwerte Bildaufbau (ab 2.9.0):**

Ein „Aufbau“ ist alles, was ScoreIn ohne Pause von mehr als 0,3 s an Tastenbildern schickt (z.B. ein Seitenwechsel).

| Zeile              | Bedeutung                                                                                                                               |
|--------------------|-----------------------------------------------------------------------------------------------------------------------------------------|
| Letzter Aufbau     | Anzahl Tastenbilder, Datenmenge und Gesamtdauer – vom ersten Bild von ScoreIn bis zur letzten Bestätigung des Stream Decks              |
| davon USB          | Zeit, in der die USB-Strecke beschäftigt war, mit Durchsatz (KB/s) und Anzahl gleichzeitiger Pakete (3 = überlappend, 1 = nacheinander) |
| Warten auf ScoreIn | Rest der Gesamtdauer: der ESP hatte nichts zu tun und wartete auf das nächste Bild vom PC                                               |
| Seit Start         | Summe aller Tastenbilder und Daten seit dem letzten Neustart des ESP                                                                    |

Der Hinweis darunter sagt, welcher Teil bremst. **Beispiel (Bild oben):** 128 Tastenbilder in 3,2 s, davon nur 0,3 s USB, 2,9 s (91 %) Warten auf ScoreIn. Dann bestimmt der **PC** das Tempo: ScoreIn erzeugt jedes Tastenbild einzeln als JPEG, nacheinander. Eine schnellere Firmware bringt dann nichts mehr. Hilfreich am PC: Netzteil anstecken, Windows-Energiemodus **„Beste Leistung“**, andere rechenintensive Programme schließen.

**Größerer Empfangspuffer (ab 2.9.0):** Der ESP nimmt von ScoreIn bis zu 32 KB am Stück an (vorher 11 KB). Das ist kein Schalter, sondern eine Einstellung beim Bauen – sie wirkt nur, wenn vor dem Bauen `sdkconfig` gelöscht und `idf.py fullclean` ausgeführt wurde (Kapitel 3).

Ohne Stream Deck:

![Kein Stream Deck angeschlossen](images/10-kein-stream-deck.png)

→ Kabel und 5-V-Versorgung prüfen (Kapitel 2).

#### 7.2 ScoreIn-Verbindung (Network Dock)

![Bereich ScoreIn-Verbindung – ScoreIn gefunden](images/02-scorein-verbindung.png)

| Element                 | Bedeutung                                                                                                                                                                                                  |
|-------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Überschrift             | **„Bereit – wartet auf ScoreIn“** → **„ScoreIn gefunden – Taste 8 drücken“** (gelb) → **„ScoreIn verbunden (IP)“** (grün). Ohne Stream Deck: „Nicht verbunden“ bzw. „ScoreIn gefunden – kein Stream Deck“. |
| Dock (Port 5343)        | IP des PCs, der mit dem Dock verbunden ist (= ScoreIn-PC)                                                                                                                                                  |
| Stream Deck (Port 5344) | IP des PCs, der das Stream Deck gerade steuert                                                                                                                                                             |
| Stream-Deck-Anzeige     | „Statusanzeige …“ oder „an ScoreIn übergeben“                                                                                                                                                              |
| Nachrichten             | Anzahl ausgetauschter Nachrichten (zählt hoch, solange ScoreIn arbeitet)                                                                                                                                   |
| USB-Fehler              | vom ESP automatisch behobene USB-Fehler – gelegentliche Fehler sind unkritisch                                                                                                                             |
| IP-Feld + „IP kopieren“ | IP-Adresse des ESP zum Eintragen in ScoreIn (Port 5343)                                                                                                                                                    |

**Knöpfe:**

- **Stream Deck an ScoreIn übergeben** – wie Taste 8 am Stream Deck.
- **Statusanzeige zurückholen** – ScoreIn gibt das Deck ab, die Statusanzeige erscheint.
- **Verbindung trennen** – trennt ScoreIn vom Dock. ScoreIn verbindet sich danach meist von selbst neu.
- **☑ Taste 32 fünf Sekunden halten** – schaltet die Rückkehr zur Statusanzeige über Taste 32 ein/aus  
  (Standard: ein). Ausschalten, wenn Taste 32 in ScoreIn belegt ist und versehentlich lange gedrückt werden könnte.

So sieht es aus, wenn ScoreIn das Stream Deck übernommen hat:

![ScoreIn hat das Stream Deck übernommen](images/03-scorein-uebergeben.png)

#### 7.3 PC-Lautstärke & ScoreIn (Tasten 9–13, 25–28)

![Bereich PC-Lautstärke & ScoreIn (Firmware 3.0)](images/04-pc-lautstaerke-3.0.png)

| Element                            | Bedeutung                                                                                                                                                 |
|------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------|
| Überschrift                        | aktuelle Lautstärke des ScoreIn-PCs, „Stumm“ oder „Helper nicht erreichbar“                                                                               |
| Statuszeile                        | Verbindung zum Helper und IP des PCs. Die PC-IP übernimmt der ESP **automatisch** aus der ScoreIn-Verbindung.                                             |
| Mute / Leiser – / Lauter + / 100 % | dieselben Funktionen wie die Tasten 9, 10, 12, 13 – praktisch zum Testen                                                                                  |
| Schlüssel                          | gemeinsames Geheimnis mit dem PC-Helper (Buchstaben, Ziffern, `- _ .`)                                                                                    |
| Port                               | Port des Helpers am PC (Standard **8765**)                                                                                                                |
| **Speichern**                      | Schlüssel und Port speichern                                                                                                                              |

**ScoreIn mit Spiel starten (ab 2.10.0):** Die vier Knöpfe **2 × 15 / 20 / 25 / 30 Min.** machen dasselbe wie die Tasten 25–28 am Stream Deck. Darunter steht der Fortschritt bzw. die Meldung des Helpers (z.B. „✓ Heim gegen Gast geöffnet, Spielzeit 2 × 20 Min.“ oder der Fehlergrund). Den Ablauf steuert der PC-Helper (Kapitel 8.4).

**PC-Adresse:** Der ESP übernimmt die IP des PCs aus der ScoreIn-Verbindung und merkt sie sich ab 2.10.0 **dauerhaft** – so funktionieren Lautstärke- und Spielstart-Tasten auch direkt nach dem Einschalten, wenn ScoreIn noch nicht läuft.

Einrichtung des Helpers am PC: Kapitel 8. Schlüssel und Port müssen im Helper gleich sein, und die IP des ESP muss dort erlaubt sein.

#### 7.4 LED-Wand – Novastar VX400 (Tasten 17–24)

![Bereich LED-Wand (Firmware 3.0)](images/12-led-wand-3.0.png)

| Element                         | Bedeutung                                                                                                   |
|---------------------------------|-------------------------------------------------------------------------------------------------------------|
| Überschrift                     | „Aktiv: <Preset>“, „LED-Wand ist SCHWARZ“, „Lädt …“ oder „VX400 nicht erreichbar“                          |
| Statuszeile                     | Zustand und Adresse des VX400                                                                               |
| Preset-Knöpfe                   | ein Knopf je Preset auf dem VX400 (Namen vom Gerät); das laufende ist markiert – dieselbe Funktion wie die Tasten 17–23 |
| **LED-Wand: An / Aus / Auto**   | schaltet weiter wie Taste 24; zeigt den aktuellen Modus und den nächsten                                    |
| **LED-Wand anzeigen**           | ein/aus: aus = der ESP fragt den VX400 nicht ab, die Tasten 17–24 bleiben schwarz                           |
| Adresse des VX400               | nur Anzeige – eingestellt wird sie im PC-Helper (Kapitel 8.3)                                                |
| **Speichern** / **Novastar-Weboberfläche öffnen** | Einstellungen speichern / Weboberfläche des VX400 in neuem Fenster                     |

Ab Firmware 3.0 fragt der ESP die LED-Wand **über den PC-Helper** ab und steuert sie über ihn (der Helper spricht den VX400 über die Schnittstelle seiner Weboberfläche an, Port 19999). Nach jedem Druck auf „Schwarz“ prüft der Helper, ob die Wand wirklich umgeschaltet hat. Die Einstellung ist in der Sicherung (Kapitel 7.7) enthalten.

#### 7.5 Netzwerk

![Bereich Netzwerk](images/05-netzwerk-3.0.png)

| Element                         | Bedeutung                                                                                                   |
|---------------------------------|-------------------------------------------------------------------------------------------------------------|
| Überschrift                     | „Verbunden mit „…““, „Verbinde mit …“, „Suche bekanntes WLAN …“ oder „Kein WLAN eingerichtet“               |
| IP-Adresse                      | IP des ESP im WLAN                                                                                          |
| Signal                          | Empfangsstärke in dBm mit Bewertung (ab −55 sehr gut, ab −67 gut, ab −75 mäßig, darunter schwach)           |
| Hostname                        | Name im Netzwerk (Standard `streamdeck-bridge`)                                                             |
| Setup-Hotspot                   | „aus“ oder Name und IP des Hotspots, wenn er läuft                                                          |
| Gespeicherte WLANs              | bis zu 8; **„verbunden“** markiert das aktive. **Löschen** entfernt genau dieses WLAN.                      |
| Netzwerke suchen                | listet WLANs in Reichweite (stärkstes zuerst, Schloss = verschlüsselt). Antippen übernimmt den Namen.       |
| WLAN-Name / Passwort / Hostname | neues WLAN hinzufügen bzw. Passwort eines vorhandenen ändern. Passwort 8–64 Zeichen, leer bei offenem WLAN. |
| **Speichern & verbinden**       | speichert und verbindet. Neustart nur, wenn der Hostname geändert wurde.                                    |

Wird das gerade verbundene WLAN gelöscht, wechselt der ESP zu einem anderen gespeicherten
WLAN oder öffnet den Setup-Hotspot.

#### 7.6 Firmware-Update

![Bereich Firmware-Update](images/06-firmware-update-3.0.png)

| Element                 | Bedeutung                                                               |
|-------------------------|-------------------------------------------------------------------------|
| Installiert / Erstellt  | laufende Firmware-Version und Erstellungszeitpunkt                      |
| ESP-IDF                 | Version des Entwicklungs-Frameworks                                     |
| Prozessor / Optimierung | Taktfrequenz des ESP (ab 2.12.0: 240 MHz) und Compiler-Optimierung (ab 2.12.0: „Leistung (-O2)“) |
| Partition               | aktive App-Partition (`ota_0` oder `ota_1` – wechselt bei jedem Update) |
| Neue Firmware (.bin)    | Datei `build\streamdeck_usbip.bin` wählen                               |
| **Update installieren** | überträgt, prüft und installiert die Firmware, danach Neustart          |

Details: Kapitel 10.

#### 7.7 Einstellungen sichern

![Bereich Einstellungen sichern](images/07-sicherung-3.0.png)

- **Sicherung herunterladen** – speichert alle Einstellungen als JSON-Datei.
- **Sicherung wiederherstellen** – Datei wählen → **Wiederherstellen & Neustart**.

Details: Kapitel 11.

#### 7.8 System

![Bereich System](images/08-system-3.0.png)

| Element                     | Bedeutung                                                       |
|-----------------------------|-----------------------------------------------------------------|
| Firmware                    | laufende Version                                                |
| Laufzeit                    | Zeit seit dem letzten Start                                     |
| Freier Speicher             | freier Arbeitsspeicher des ESP (normal: über 100 KB)            |
| **Neustart**                | startet den ESP neu (ScoreIn wird kurz getrennt)                |
| **Alle WLAN-Daten löschen** | löscht alle gespeicherten WLANs → Neustart in den Setup-Hotspot |

Alle WLAN-Daten lassen sich auch ohne Webinterface löschen: **BOOT-Taste am ESP 5 Sekunden halten**.

---

### 8. PC-Helper (streamdeck-helper.exe) – die zentrale Stelle

Auf dem ScoreIn-PC läuft das Windows-Programm **`streamdeck-helper.exe`** (Version **3.0**). Ab Release 3.0 ist es die **zentrale Stelle**: Stream Deck (ESP) und Tablet-App verbinden sich **nur noch mit dem Helper**. Er

- stellt die **Lautstärke** des PCs und hält das **bevorzugte Ausgabegerät**,
- startet das **ScoreIn-Spiel** über die **Studio-API** von ScoreIn (Ablauf unten),
- steuert die **LED-Wand** (Novastar VX400): Presets laden, Schwarz schalten, **Preset beim Start**, **automatisch schwarz**,
- steuert das **Hallen-TV** (Handball Display System, Sprecher und alle Schaltflächen der Service-Seite),
- speichert die **gemeinsamen Einstellungen** für App und ESP: eigene Spielzeit „2 × N“, ScoreIn-Webseiten (Fernbedienung, Spielsteuerung, NuLiga), Adresse der LED-Wand.

#### 8.1 Einrichten

1. `streamdeck-helper-3.1.0.zip` (Kapitel 14) herunterladen, entpacken und `streamdeck-helper.exe` auf dem ScoreIn-PC in einen eigenen Ordner legen, z. B. `C:\StreamDeck\`.
2. Doppelklick. Beim ersten Start warnt Windows evtl. „Der Computer wurde durch Windows geschützt“ (das Programm ist nicht signiert) → **Weitere Informationen** → **Trotzdem ausführen**.
3. Einmalige Fragen: **Mit Windows starten?** → *Ja*; **Firewall freigeben?** → *Ja* (Windows fragt einmal nach Administratorrechten).
4. Ist noch kein Schlüssel gespeichert, öffnet sich das **Einstellungsfenster** (8.3): Schlüssel eintragen – derselbe wie im Webinterface des ESP (Kapitel 7.3) und in der Tablet-App –, bei *Erlaubte Geräte* die IPs von ESP und Tablets (oder „Alle Geräte im Netz erlauben“), Studio-API und Spiel wählen, **Speichern**.
5. Nach wenigen Sekunden zeigt **Taste 11** am Stream Deck die Lautstärke.

Eine **neue Version** einfach starten – sie beendet die alte automatisch und übernimmt die Einstellungen (`streamdeck-helper.ini` neben der .exe; Schlüssel und Tokens darin verschlüsselt). Nochmaliger Doppelklick auf die laufende Version öffnet die Einstellungen.

#### 8.2 Symbol und Menü

Das **Lautsprecher-Symbol** neben der Uhr (ggf. unter „ausgeblendete Symbole“): **blau** = bereit, **rot** = stumm, **grau** = Problem (Port belegt, kein Schlüssel, kein Audiogerät). **Klick** öffnet das Menü:

| Menüpunkt | Funktion |
|---|---|
| Kopfzeilen (grau) | Version, Port, Lautstärke und Zustand; ist „LED-Wand automatisch schwarz“ an, darunter die **Restzeit** (z. B. „LED-Wand schwarz in 12:30 Min.“) |
| **Ausgabegerät ▸** | bevorzugtes Ausgabegerät wählen (Haken) oder „Keine Vorgabe“ |
| **LED-Wand ▸** | Stand (wie alt), alle **Presets** des VX400 – das laufende mit ● „(läuft)“, Klick lädt das Preset; **An / Aus / Auto (N Min.)** wie Taste 24 (Auto ausgegraut, solange „automatisch schwarz“ nicht aktiviert ist); Einstellung „automatisch schwarz“ und welche Tablets/ESP zuletzt verbunden waren; *LED-Wand einstellen …* |
| **Hallen-TV ▸** | Stand (wie alt) und alle Schaltflächen der Service-Seite: Umschalter mit Zustand, z. B. „● Sprecher: AN (grün) → ausschalten“; Caches löschen, Restart, Reboot mit Rückfrage; TV On/Off |
| Einstellungen … | Einstellungsfenster (8.3) |
| **Meldungen neben der Uhr ▸** | *Alle Meldungen anzeigen* · *Nur Warnungen und Fehler* · *Keine Meldungen (nur Protokoll)* – das Protokoll schreibt immer alles mit |
| Mit Windows starten | Autostart ein/aus |
| Windows-Firewall freigeben … | Firewall-Regel „StreamDeck Helper (exe)“ |
| Protokoll öffnen | wer wann welchen Befehl geschickt hat (`streamdeck-helper.log`) |
| Beenden | Helper beenden |

Lautstärke und Spielstart gibt es im Menü nicht mehr – dafür sind Stream Deck und Tablet-App da. Die Stände von LED-Wand und Hallen-TV fragt der Helper alle 30 Sekunden im Hintergrund ab, damit das Menü sofort aufgeht.

#### 8.3 Einstellungsfenster

**Linke Spalte:**

| Feld | Inhalt |
|---|---|
| Schlüssel · Port · Schrittweite | gemeinsamer Schlüssel mit ESP und App, Port (Standard **8765**), Schrittweite für leiser/lauter |
| Erlaubte Geräte | IPs von ESP und Tablets (Komma getrennt); dieser PC ist immer erlaubt. „Alle Geräte im Netz erlauben“ = nur der Schlüssel schützt |
| Bevorzugte Ausgabe | Gerät, über das der Ton läuft; stellt jemand in Windows um, schaltet der Helper nach spätestens 2 s zurück |
| Hallen-TV | Adresse (Standard `https://handballtv.mbtec.de`) und **Token** (verschlüsselt, nie angezeigt; leer lassen = behalten), **Prüfen** |
| ScoreIn-Webseiten für die Tablet-App | **Fernbedienung** und **Spielsteuerung**: Link aus ScoreIn einfügen oder nur den Token (im Klartext; Feld leeren = löschen), **NuLiga-Adresse** (leer = `http://<dieser PC>:8777/`). Die App zeigt diese Werte nur an. |

**Rechte Spalte – ScoreIn-Steuerung über die Studio-API** (ScoreIn ab 3.1 mit Add-on „Studio-API“):

| Feld | Inhalt |
|---|---|
| API-Adresse · API-Schlüssel | Standard `http://127.0.0.1:7710`; Schlüssel in ScoreIn unter *Einstellungen → Studio-API* anlegen, Rechte **read, write, control** (verschlüsselt gespeichert) |
| Spiel | Auswahl aller nicht beendeten Spiele – „Spiele und Hotkeys laden“ füllt die Liste |
| Ablauf beim Spielstart | Haken = wird gemacht: **1.** Spielzeit übernehmen · **2.** Spiel öffnen (immer) · **3.** zurücksetzen · **4.** Black-Out der Ausgaben aufheben · **5.** LED-Wand „Schwarz“ aus (Adresse des VX400) · **6.** Hotkey auslösen (Auswahl) |
| Preset beim Start | dieses Preset des VX400 lädt der Helper beim Spielstart, falls es nicht schon läuft („– keins –“ = nicht ändern) |
| LED-Wand automatisch schwarz | „LED-Wand schwarz, wenn kein Tablet/ESP seit … Min.“ (1–240, Standard 15) – auch in der Tablet-App änderbar (Kapitel 9.4) |

#### 8.4 Spiel starten – der Ablauf

Die Spielstart-Tasten am Stream Deck (25–28, 30), die Tasten in der App und die Knöpfe im Webinterface lösen alle denselben Ablauf aus:

1. **ScoreIn prüfen** – läuft es ohne Fernsteuer-Zugang, startet der Helper es einmal im Hintergrund neu (für Öffnen, Zurücksetzen und Black-Out, die die Studio-API noch nicht kann).
2. **Studio-API** verbinden (Rechte prüfen).
3. **Laufende Spieluhr anhalten** (`clock.stop`). Die App fragt vorher nach („Die Spieluhr läuft!“).
4. **Spielzeit** des gewählten Spiels auf 2 × N Minuten setzen (ist das Spiel offen, verlässt der Helper kurz die Spielsteuerung).
5. **Spiel öffnen** in der Spielsteuerung.
6. **Zurücksetzen** – Stand, Uhr, Abschnitt, Ereignisse auf Anfang.
7. **Black-Out** der ScoreIn-Ausgaben aufheben.
8. **LED-Wand hell** (Schwarz aus) – ist der VX400 nicht erreichbar, gilt der Schritt als nicht erledigt, das Spiel startet trotzdem.
9. **Preset beim Start** laden, falls nicht aktiv.
10. **Hotkey** auslösen (z. B. „Spielstand“).

Jeder Schritt meldet ✓ oder ✗; die App zeigt das als Haken (Kapitel 9). Ergebnis und Fehler stehen außerdem als Meldung neben der Uhr und im Protokoll.

> ⚠️ Mit Haken bei „Spiel zurücksetzen“ löscht jeder Spielstart Stand und Ereignisse des gewählten Spiels – deshalb hält der Helper eine laufende Uhr an und die App fragt vorher nach.

#### 8.5 LED-Wand automatisch schwarz

**Nur im Modus „Auto“** der LED-Taste (App, Taste 24, Menü): „An“ hält die Wand hell, „Aus“ schaltet sie schwarz. Der Spielstart stellt „Auto“ ein, wenn die Funktion aktiviert ist, sonst „An“. Tablet-App und ESP fragen den Helper im Betrieb alle paar Sekunden ab. Kommt die eingestellte Zeit lang von **keinem** Tablet und nicht vom ESP eine Anfrage, schaltet der Helper die LED-Wand **einmal schwarz** (Meldung neben der Uhr, Protokoll). Meldet sich wieder ein Gerät, beginnt die Zeit neu; **hell** wird die Wand beim nächsten Spielstart oder mit „Schwarz“. Ist der VX400 nicht erreichbar, versucht der Helper es alle 30 Sekunden erneut.

#### 8.6 Befehle (für Tests im Browser, immer mit `?key=…`)

| Aufruf | Wirkung |
|---|---|
| `/status` · `/mute` · `/down` · `/up` · `/max` · `/set?v=60` | Lautstärke |
| `/scorein/start?min=20` · `/scorein/status` · `/scorein/focus` · `/scorein/quit` | Spiel starten, Stand (Ablauf, Schritte, `clockRunning`, `gameHalf`), ScoreIn nach vorne, beenden |
| `/nova/status` · `/nova/preset?serial=N` · `/nova/mode?set=on\|off\|auto\|next` · `/nova/black?on=1\|0` | LED-Wand (Modus ab 3.1; `/nova/status` meldet `mode`, `autoAvail`, `autoMin`) |
| `/halltv/status` · `/halltv/press?id=…` · `/halltv/sprecher-on` · `/halltv/sprecher-off` | Hallen-TV (folgenreiche Befehle nur mit `&confirm=1`) |
| `/config` · `/config/set?gameMin=…&autoBlack=1&autoBlackMin=15` | gemeinsame Einstellungen für App und ESP (`/config` meldet auch `autoBlackLeft` = Sekunden bis schwarz) |

**Kompatibilität:** Der Helper 3.1 arbeitet auch mit älteren Apps (5.x–7.0) und Firmware (2.12–3.0) – dort bleibt die LED-Taste „Schwarz“ (abblenden / wieder hell). App 7.x und Firmware 3.x brauchen ihn für LED-Wand und gemeinsame Einstellungen: **zuerst den Helper aktualisieren.** Das frühere PowerShell-Skript (`streamdeck-helper.ps1`) wird nicht mehr angeboten.

---

### 9. Tablet-App „ScoreIn Helper“

Die **Android-App** (Tablet oder Handy, ab Android 8), Version **7.1**, bündelt alles, was man am Kampfgericht braucht. Sie spricht **nur mit dem PC-Helper** (Kapitel 8) – LED-Wand, Hallen-TV und ScoreIn laufen über ihn. Die App läuft im **Querformat** und **Vollbild**; die Navigation ist **oben**:

| Tab | Inhalt |
|---|---|
| **Bild & Ton** | Lautstärke Hallen-PC, LED-Wand (Presets, Schwarz), Hallen-TV (Sprecher) |
| **Spiel einstellen** | Spiel mit 2 × 15 / 20 / 25 / 30 / N Minuten starten, Drehrad für N, Status am Hallen-PC |
| **Spielsteuerung** (erscheint beim Öffnen) | ScoreIn-Deck als Webseite (`http://PC:5174/#/deck?token=…`) |
| **ScoreIn Fernbedienung** ⚠ | ScoreIn-Fernsteuerung (`http://PC:5174/?studioToken=…#/`), fragt vor dem Öffnen nach |
| **NuLiga Import** 🔒 | Seite des nuLiga-Imports am PC (Kapitel 15) |
| **Einstellungen** 🔒 | Hallen-TV, Verbindung zum Hallen-PC, Anzeige der Werte aus dem Helper, Verbindungen prüfen, Tablet & Anzeige, App-Update |
| **Schließen** | beendet die App |

🔒 = öffnet erst nach der Rückfrage **„Achtung! Sensible Einstellungen“**.

#### 9.1 Bild & Ton

![Seite „Bild & Ton“](images/app-bild-und-ton.png)

- **Lautstärke Hallen-PC:** Mute · – · + · 100 % und daneben die tatsächliche Lautstärke in %.
- **LED-Wand:** die Presets des VX400 mit ihren Namen (das laufende orange) und die Taste **An / Aus / Auto (N Min.)** – jedes Antippen schaltet weiter: An (grün, hell) → Aus (rot, schwarz) → Auto (orange, Minuten aus dem Helper in Klammern) → An; „Auto“ nur, wenn im Helper „automatisch schwarz“ aktiviert ist. Alles über den Helper. Zu Hause steht dort „nicht erreichbar“ (der VX400 ist nur im Hallennetz).
- **Hallen-TV:** zeigt die Spielereignisse auf den beiden Bildschirmen in der Halle, begleitet von einem KI-Sprecher; Taste grün „Sprecher AN → ausschalten“ / rot „Sprecher AUS → einschalten“.

#### 9.2 Spiel einstellen

![Seite „Spiel einstellen“ mit Drehrad](images/app-spiel-einstellen.png)

- Sechs gleich große Tasten: links **2 × 15 / 20 / 25 / 30**, rechts oben **2 × N** (die Zahl orange umrandet), darunter das **Drehrad**: ein im Display versenktes Rändelrad wie die Leuchtweitenregelung im Auto – mit dem Finger **nach rechts = mehr, nach links = weniger** (1–99 Minuten, jede Raste tickt). Die Zahl ändert sich oben in „2 × N“ sofort; beim Loslassen wird sie im **Helper** gespeichert und gilt damit auch für das Stream Deck (Tasten 30/31). Kurz antippen öffnet eine Auswahlliste.
- Die Taste, die der **Spielzeit des eingestellten Spiels** entspricht, hat einen **hellgrünen Rahmen**; gibt es diese Zeit nicht als feste Taste, übernimmt „2 × N“ sie.
- Der Titel nennt das Spiel aus dem Helper („ScoreIn mit Spiel „…“ starten“).
- **Läuft die Spieluhr**, fragt die App vor dem Start nach: „Die Spieluhr läuft! … Wirklich starten?“ → *Uhr anhalten und starten* / *Abbrechen*.
- **Status am Hallen-PC:** oben die Verbindung, dann der laufende Schritt („▶ 5/9 Spiel wird zurückgesetzt …“) bzw. das Ergebnis, darunter alle Schritte des Ablaufs (Kapitel 8.4) in Spalten: **✓** erledigt, **✗** rot = nicht positiv (Fehler, nicht erreichbar, nicht ausgeführt), **▶** läuft, **○** kommt noch. Auch Starts vom Stream Deck erscheinen hier.

#### 9.3 ScoreIn Fernbedienung und Spielsteuerung

Die App zeigt die Webseiten, die ScoreIn Studio auf Port 5174 anbietet. Adresse und **Tokens** kommen aus dem Helper (Kapitel 8.3). Bequem: den Link aus ScoreIn im Browser des Tablets öffnen → **Teilen** → **ScoreIn Helper** – die App speichert ihn im Helper (gilt dann für alle Tablets).

> **Ab ScoreIn Studio 2.11** teilen sich echte und mobile Decks die Zahl an Decks, die das ScoreIn-Paket erlaubt. Ist kein Platz frei, lehnt ScoreIn das mobile Deck ab – dann in ScoreIn ein Gerät trennen.

#### 9.4 Einstellungen

![Einstellungen (Ausschnitt)](images/app-einstellungen.png)

- **Hallen-TV:** Bereich auf „Bild & Ton“ anzeigen, alle **Schaltflächen** der Service-Seite mit Zustand (grün/rot), „Stand abfragen“.
- **Verbindung zum Hallen-PC:** PC-IP (leer = automatisch suchen), **PC jetzt suchen**, Port, Schlüssel (wie im Helper).
- **LED-Wand automatisch schwarz:** Haken und Minuten (1–240) – die App zeigt die Werte aus dem Helper und speichert Änderungen dort („Zeit im PC-Helper speichern“); darunter die Restzeit. Solange ein Tablet oder der ESP verbunden ist, beginnt die Zeit immer wieder neu.
- **LED-Wand** und **ScoreIn-Webseiten:** zeigen die Werte aus dem Helper (Adresse des VX400, Fernbedienung, Spielsteuerung, NuLiga) – ändern im Helper. „Presets der LED-Wand anzeigen“ bleibt in der App.
- **Verbindungen prüfen:** PC-Helper, ScoreIn-Steuerung, Webseiten, LED-Wand – je ✓ oder ✗.
- **Tablet & Anzeige:** Bildschirm anlassen, Vollbild. **App-Update**, **Info & Lizenzen**.

Bisher in der App gespeicherte Werte (Tokens, NuLiga-Adresse, eigene Spielzeit) überträgt die App beim ersten Kontakt einmal in den Helper.

#### 9.5 Widget

![Widget „Hallenanzeige“](images/app-widget.png)

Lange auf eine freie Stelle des Startbildschirms drücken → **Widgets** → „ScoreIn Helper“. Das Widget zeigt das Bild der **Hallenanzeige** mit „Hier geht's zur Hallenanzeige!“ – **ein Tippen öffnet die App**. Lautstärke und Spielstart gibt es nur in der App, damit auf dem Startbildschirm nichts versehentlich ausgelöst wird.

#### 9.6 App-Update

Die App schaut beim Öffnen (höchstens alle 6 Stunden) im GitHub-Projekt [JohnWayne007/ESP32-S3-Stream-Deck-Control](https://github.com/JohnWayne007/ESP32-S3-Stream-Deck-Control) nach einer neueren Version (`downloads/android-app.json`). Gibt es eine, erscheint ein **orangefarbener Balken** → antippen → Android fragt nach der Installation. Die Einstellungen bleiben erhalten.

**Privates Repository:** In den Einstellungen → App-Update ein **GitHub-Zugriffstoken** (Fine-grained, nur dieses Repository, „Contents: Read-only“) einfügen → *Jetzt nach Update suchen*. Das Token wird **nicht gespeichert**.

> **Signatur:** Android installiert ein Update nur mit demselben Signaturschlüssel. Alle APKs werden auf dem ScoreIn-PC mit Android Studio gebaut (`C:\Users\akram\.android\debug.keystore` – **diese Datei sichern**).

**Installation von Hand:** APK (Kapitel 14) aufs Tablet kopieren und antippen. **Selbst bauen:** Quellcode in Android Studio öffnen → *Build → Generate App Bundles or APKs → Generate APKs* (Java, minSdk 26).

---

### 10. Firmware-Update über WLAN

1. Neue Version bauen: `idf.py build` (Versionsnummer in der obersten `CMakeLists.txt`  
   bei `PROJECT_VER` hochzählen).
2. Webinterface → **Firmware-Update** → Datei `build\streamdeck_usbip.bin` (oder die fertige Firmware-`.bin` aus Kapitel 14) wählen  
   (nicht `bootloader.bin` oder eine „merged“-Datei) → **Update installieren**.
3. Der ESP prüft die Datei (ESP32-S3? dieses Projekt? Prüfsumme), schreibt sie in die  
   freie Partition und startet neu. Die Seite lädt nach ca. 15 Sekunden neu.

**Rückfallschutz:** Die neue Firmware gilt erst als bestätigt, wenn sie sich nach dem Start
mit dem WLAN verbindet. Stürzt sie vorher ab oder wird der ESP vorher neu gestartet,
startet automatisch wieder die alte Version.

Einstellungen (WLANs, Schlüssel usw.) bleiben bei einem Update erhalten.

---

### 11. Sicherung und Wiederherstellung

**Sicherung herunterladen** speichert alle Einstellungen in einer JSON-Datei
(`streamdeck-dock-einstellungen-<Version>.json`):

- gespeicherte WLANs **mit Passwörtern**
- Hostname
- Helper-Schlüssel und -Port
- USB-Einstellungen (schneller Bildaufbau, überlappende Übertragung) und Option „Taste 32“

> ⚠️ Die Datei enthält Passwörter und den Schlüssel im **Klartext** – sicher aufbewahren.

**Wiederherstellen** (z.B. nach dem Flashen eines neuen ESP): Datei wählen →
**Wiederherstellen & Neustart**. Die bisherigen Einstellungen werden ersetzt. Ändert sich
dadurch das WLAN, ist der ESP danach unter einer anderen Adresse erreichbar.

---

### 12. Fehlersuche

| Problem                                        | Ursache / Lösung                                                                                                                                                                          |
|------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Stream Deck bleibt dunkel / „Kein Stream Deck“ | keine 5 V an der OTG-Buchse, falsche Buchse, Kabel ohne Datenleitungen → Kapitel 2; Stream Deck ab- und wieder anstecken                                                                  |
| Taste 1 rot „Setup-Modus“                      | kein WLAN gespeichert → Kapitel 4                                                                                                                                                         |
| Taste 2 bleibt rot „wartet …“                  | ScoreIn läuft nicht, sucht nicht nach dem Dock oder mDNS ist blockiert → in ScoreIn IP des ESP (Taste 3) und Port 5343 eintragen; Elgato-Software beenden                                 |
| Taste 8 grau „wartet“                          | ScoreIn ist noch nicht mit dem Dock verbunden (siehe Taste 2)                                                                                                                             |
| ScoreIn verbindet, zeigt aber nichts           | im Webinterface „Statusanzeige zurückholen“ und erneut Taste 8; ggf. ESP neu starten                                                                                                      |
| Tasten 9–13 grau „einrichten“                  | im Webinterface noch kein Schlüssel gespeichert → Kapitel 8                                                                                                                               |
| Tasten 9–13 grau „PC unbekannt“                | ScoreIn war seit dem Start des ESP noch nicht verbunden                                                                                                                                   |
| Tasten 9–13 grau „PC-Helper fehlt“             | PC-Helper läuft nicht, Firewall nicht freigegeben, falscher Schlüssel/Port oder die IP des ESP ist im Helper nicht erlaubt → Helper-Einstellungen (Kapitel 8.3)                            |
| Tasten 25–28 rot „Helper 2.0 nötig“            | am PC läuft ein alter Helper oder das PowerShell-Skript → `streamdeck-helper.exe` 3.0 installieren (Kapitel 8)                                                                          |
| Tasten 25–28 rot „Spiel fehlt“                 | das im Helper gewählte Spiel gibt es nicht mehr oder es ist beendet → im Helper ein anderes Spiel wählen („Spiele und Hotkeys laden“) |
| Tasten 25–28 rot „ScoreIn fehlt“ / „zu langsam“ | ScoreIn nicht unter `C:\Program Files\ScoreIn Studio` installiert (Pfad in `streamdeck-helper.ini` bei `scorein_path`), ScoreIn kam nicht in 90 s hoch oder die Studio-API ist aus (ScoreIn → Einstellungen → Studio-API) |
| Spielstart: „Die Spieluhr lässt sich nicht anhalten“ | Uhr in ScoreIn von Hand anhalten und erneut starten; der API-Schlüssel braucht das Recht „control“ |
| Tasten 25–28 grau „PC unbekannt“               | ESP kennt die PC-IP noch nicht → ScoreIn einmal mit dem Dock verbinden (ab 2.10.0 merkt sich der ESP die IP dauerhaft)                                                                    |
| Tasten 17–24 grau „nicht erreichbar“           | PC-Helper nicht im Netz des VX400 (zu Hause normal), Adresse im Helper falsch oder Weboberfläche des VX400 (Port 19999) nicht erreichbar → Helper-Einstellungen (Kapitel 8.3) |
| Taste 24 rot „✗ Fehler“                        | VX400 hat „Schwarz“ nicht angenommen oder nicht umgeschaltet – Meldung im Webinterface (Kapitel 7.4) |
| Webinterface nicht erreichbar                  | IP im Router nachsehen (Hostname `streamdeck-bridge`); ESP im selben WLAN?                                                                                                                |
| WLAN verloren / falsches Passwort              | ESP öffnet nach ca. 20 s den Setup-Hotspot → neu einrichten                                                                                                                               |
| Update: „Keine OTA-Partition vorhanden“        | einmal per USB flashen (vorher `sdkconfig` löschen)                                                                                                                                       |
| Update: „Keine App-Firmware“                   | falsche Datei – `streamdeck_usbip.bin` verwenden                                                                                                                                          |
| Hotspot-Seite öffnet sich nicht                | <http://192.168.4.1> manuell aufrufen; mobile Daten am Handy kurz ausschalten                                                                                                             |
| Tasten bauen langsam auf                       | Webinterface → Messwerte Bildaufbau ansehen (Kapitel 7.1). Ist „Warten auf ScoreIn“ der größte Teil, bremst der PC; ist „davon USB“ groß, prüfen, ob „Bildübertragung“ auf Bulk-OUT steht |
| LED-Wand: „nicht erreichbar“ (App)             | der Helper erreicht den VX400 nicht (zu Hause normal) oder die Adresse im Helper stimmt nicht → Helper-Einstellungen, in der App **Verbindungen prüfen** |
| App: „Helper ab 2.7 nötig“                     | am PC läuft ein alter Helper → `streamdeck-helper.exe` 3.0 installieren |
| Tab „NuLiga Import“: Seite nicht erreichbar     | nuLiga-Import läuft am PC nicht (Symbol bei der Uhr fehlt → `ScoreIn-nuLiga.exe` starten), „Im Netzwerk erreichbar“ ist aus oder die Firewall blockt Port 8777 → Kapitel 15 |
| nuLiga-Import: „Veraltetes Hintergrundprogramm – bitte neu starten“, obwohl neu gestartet | Fehler der Versionen 1.7 und 1.8 → auf 1.9 wechseln (Kapitel 15) |
| nuLiga-Import bleibt ab und zu stehen | `ereignisse.txt` neben `ScoreIn-nuLiga.exe` ansehen (ab 1.9): letzte Zeilen vor dem Stillstand zeigen Absturz, Neustart oder wer beendet hat |
| nuLiga-Import: „Das Tool antwortet nicht.“ kurz nach dem Start, obwohl es läuft | Fehler der Version 1.7 → auf 1.9 wechseln (Kapitel 15) |
| Alles zurücksetzen                             | BOOT-Taste 5 Sekunden halten (löscht alle WLANs)                                                                                                                                          |

**Log ansehen:** Board über die Buchse „COM“ am PC anschließen und
`idf.py -p COM5 monitor` ausführen.

---

### 13. Technische Daten

|                           |                                                                                                                                                  |
|---------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------|
| Firmware                  | 2.12.0 (ESP-IDF 6.1, Prozessor 240 MHz, Compiler-Optimierung „Leistung“ -O2)                                                                     |
| Netzwerk-Dock             | TCP **5343** (Dock) und **5344** (Stream Deck), Protokoll wie Elgato Network Dock                                                                |
| Automatische Erkennung    | mDNS-Dienst `_elg._tcp` (Gerätetyp 215), Hostname `streamdeck-bridge.local`                                                                      |
| Webinterface              | HTTP Port 80                                                                                                                                     |
| Helper am PC              | TCP **8765** (einstellbar); `streamdeck-helper.exe` 2.0 (Go, Windows 10/11) oder `streamdeck-helper.ps1`                                          |
| ScoreIn-Fernsteuerung     | nur `streamdeck-helper.exe` ab 2.0: ScoreIn-Start mit `--remote-debugging-port=9222` (nur 127.0.0.1, in der INI bei `scorein_port` änderbar)       |
| Setup-Hotspot             | `StreamDeck-Bridge-XXXX`, Passwort `streamdeck`, IP 192.168.4.1                                                                                  |
| WLANs                     | bis zu 8 gespeichert, automatische Wahl des stärksten                                                                                            |
| USB                       | Full-Speed (12 Mbit/s) Host; Tastenbilder per Bulk-OUT, bis zu 3 Pakete gleichzeitig (ca. 800 KB/s)                                              |
| Unterstützte Stream Decks | XL (alle Funktionen), MK.2 / Original V2 (Statusanzeige ohne Taste 32); andere Modelle werden ohne Statusanzeige direkt an ScoreIn durchgereicht |
| Firmware-Update           | über WLAN (OTA) mit automatischem Rückfall                                                                                                       |

**Grenzen:**

- Nur **ein** Stream Deck pro ESP und nur **ein** Programm (ScoreIn) gleichzeitig.
- **Kein Passwortschutz** für Webinterface und Dock-Ports – am besten in einem eigenen  
  oder vertrauenswürdigen WLAN betreiben.
- Das Neuzeichnen aller Tasten dauert etwas länger als direkt am PC. Seit 2.8/2.9 liegt das fast nur noch an ScoreIn selbst (Messwerte, Kapitel 7.1).

---

### 14. Downloads: Quellcode, Firmware, Android-App, nuLiga-Import

| Datei | Inhalt |
|---|---|
| `streamdeck-dock-firmware-3.0.0.bin` | **fertige Firmware 3.0.0** zum direkten Aufspielen über das Webinterface → **Firmware-Update** (Kapitel 10) – Bauen ist dafür nicht nötig. Gebaut am 01.01.2027 mit ESP-IDF 6.1.1, SHA-256 `8283ab4b…0b8d528f`. Nur für das Update über WLAN; für das allererste Flashen per USB das Projekt selbst bauen (Kapitel 3). |
| `streamdeck-dock-firmware-3.1.0-quellen.zip` | kompletter **Quellcode der ESP32-Firmware 3.1.0** (ESP-IDF-Projekt, getestet mit ESP-IDF 6.1.1) – neu: Taste 24 An / Aus / Auto. Die fertige `.bin` 3.1.0 folgt nach dem Bau. Bauen und flashen: Kapitel 3, Update über WLAN: Kapitel 10. |
| `streamdeck-helper-3.1.0.zip` | **PC-Helper** `streamdeck-helper.exe` 3.1.0 (Kapitel 8): zentrale Stelle für App und ESP – Lautstärke, Ausgabegerät, Spielstart über die Studio-API, LED-Wand, Hallen-TV, gemeinsame Einstellungen. Enthält die .exe und `LIESMICH.txt`; vor dem Start entpacken. |
| `ScoreIn-Helper-7.1.apk` | **Android-App** „ScoreIn Helper“ 7.1 (Kapitel 9): Bild & Ton mit LED-Taste An / Aus / Auto, Spiel einstellen mit Drehrad und Status, Spielsteuerung, Fernbedienung, NuLiga Import, Einstellungen, Widget „Hallenanzeige“, Update von GitHub |
| `ScoreIn-nuLiga-1.9.zip` | **nuLiga-Import** 1.9 für den ScoreIn-PC (`ScoreIn-nuLiga.exe` und `LIESMICH.txt`, Kapitel 15). Entpacken und starten. |

[⬇ streamdeck-dock-firmware-3.0.0.bin](../downloads/streamdeck-dock-firmware-3.0.0.bin)

[⬇ streamdeck-dock-firmware-3.1.0-quellen.zip](../downloads/streamdeck-dock-firmware-3.1.0-quellen.zip)

[📁 Quellcode Firmware: firmware/](../firmware/)

[⬇ streamdeck-helper-3.1.0.zip](../downloads/streamdeck-helper-3.1.0.zip)

[📁 Quellcode Windows-Helper: windows-helper/](../windows-helper/)

[⬇ ScoreIn-Helper-7.1.apk](../downloads/ScoreIn-Helper-7.1.apk)

[📁 Quellcode Android-App: android-app/](../android-app/)

[⬇ ScoreIn-nuLiga-1.9.zip](../downloads/ScoreIn-nuLiga-1.9.zip)

**Was passt zusammen:** Firmware 3.1.0 (bzw. 3.0.0) + PC-Helper 3.1.0 + App 7.1 (+ nuLiga-Import 1.9). **Zuerst den Helper aktualisieren** – er arbeitet auch mit älteren App- und Firmware-Ständen. Was neu ist: [Release-3.0.md](Release-3.0.md).

**Versionsstand:**

- Firmware 2.8.0: schneller Bildaufbau (Bulk) · 2.9.0: überlappende Übertragung, größerer Empfangspuffer, Messwerte · 2.10.0: Spielstart-Tasten 25–28, Spielstart im Webinterface, PC-IP wird dauerhaft gespeichert · 2.11.0: LED-Wand (Novastar VX400): Presets mit Namen auf den Tasten 17–23, „Schwarz“ auf Taste 24, Bereich im Webinterface · **2.12.0: mehr Rechenleistung – Prozessor 240 MHz statt 160 MHz, Compiler optimiert auf Geschwindigkeit (-O2); Prozessor und Optimierung im Webinterface unter Firmware.**
- Firmware 3.0.0 (Release 3.0): LED-Wand und eigene Spielzeit über den PC-Helper, Hallen-TV-Seite (Taste 16), Ziffernblock 2 × N (Tasten 30/31), ohne Skript-Download. · **3.1.0: Taste 24 An / Aus / Auto (Minuten aus dem Helper).**
- Windows-Helper 1.0: Lautstärke, Import vom ESP, bevorzugtes Ausgabegerät · 2.0: ScoreIn mit Spiel starten · 2.1–2.5: Studio-API, Hallen-TV · 3.0.0 (Release 3.0): zentrale Stelle für App und ESP – Spielstart nur über die Studio-API mit Ergebnis je Schritt, laufende Uhr anhalten, LED-Wand (Presets, Schwarz, Preset beim Start, automatisch schwarz), gemeinsame Einstellungen, Menü „LED-Wand“. · **3.1.0: LED-Taste An / Aus / Auto, „automatisch schwarz“ nur im Modus Auto, Menü „LED-Wand“ mit drei Stufen.**
- Tablet-App 1.0: Lautstärke · 2.0: Spielstart-Tasten · 3.0: passt sich jedem Bildschirm an, Startbildschirm-Widget, Update von GitHub · 4.0: ScoreIn-Fernsteuerung und -Deck als Tabs, „Verbindungen prüfen“, Update auch aus privatem GitHub, MIT-Lizenz · 4.1: Navigation oben, Tablet-Größen, Vollbild · 4.2: neuer Name „ScoreIn Helper“, Widget-Spielstart repariert · 4.3: Tab „NuLiga Import“, Rückfrage vor sensiblen Tabs · 4.4: NuLiga Import über Port 8777, volle Adressen, nur Querformat · 4.5: Start auf „Spielsteuerung“ · 4.6: Piktogramm-Symbol (Handballer), Schlüssel sofort verdeckt · 4.7: Presets der LED-Wand (Novastar VX400) auf der Seite „Lautstärke“ · 4.8: Presets mit Namen direkt vom VX400 (über dessen Weboberfläche) · 4.9: Taste „Schwarz“ für die LED-Wand · 5.x: Bild & Ton, Hallen-TV, Spiel einstellen mit 2 × N und Status · 7.0 (Release 3.0): alles über den PC-Helper, Drehrad für die eigene Spielzeit, Sicherheitsabfrage bei laufender Uhr, Widget „Hallenanzeige“. · **7.1: LED-Taste An / Aus / Auto (N Min.).**
- nuLiga-Import 1.7: Spieler-Auswahl für ScoreIn 2.11, Karten im Standard abgewählt, automatischer Neustart · 1.8: Schiedsrichter-Vorlage entfernt, falsche Meldung „Das Tool antwortet nicht.“ behoben · **1.9: falsche Meldung „Veraltetes Hintergrundprogramm“ behoben, Ereignisprotokoll `ereignisse.txt`.**

**Hinweise:**

- Die Firmware-Datei für das Update über WLAN heißt beim selbst Bauen `build\streamdeck_usbip.bin`. Die fertigen `streamdeck-dock-firmware-X.bin` sind genau diese Datei, nur umbenannt – der ESP akzeptiert beide Namen.
- **GitHub:** Alle Quellen und die fertigen Dateien liegen auch im Projekt [JohnWayne007/ESP32-S3-Stream-Deck-Control](https://github.com/JohnWayne007/ESP32-S3-Stream-Deck-Control) (Ordner `downloads/`). Von dort holt sich die App ihre Updates.
- Ältere Dateien (Firmware 2.7–2.12, Helper 1.0–2.0, App 1.0–4.9) liegen noch in den Anhängen dieser Seite, werden aber nicht mehr verlinkt.

---

### 15. nuLiga-Import am PC („ScoreIn nuLiga-Import“)

Das Programm **ScoreIn nuLiga-Import** (`ScoreIn-nuLiga.exe`, Version 1.9) läuft auf dem ScoreIn-PC. Es lädt Handballspiele aus nuLiga und legt sie direkt in ScoreIn Studio an – mit Mannschaften, Kader und Trainern, Halle, Schiedsrichtern und Spiel-Einstellungen. Bedient wird es über eine Webseite auf Port 8777 (`http://PC-IP:8777/`); die Tablet-App zeigt diese Seite im Tab „NuLiga Import“ (Kapitel 9).

**Installieren und starten**

1. `ScoreIn-nuLiga-1.9.zip` entpacken, z. B. nach `Downloads\ScoreIn-nuLiga`.
2. `ScoreIn-nuLiga.exe` doppelklicken. Die .exe ist nicht signiert: Beim ersten Start einer neuen Version „Weitere Informationen“ → „Trotzdem ausführen“.
3. Es erscheinen ein Symbol bei der Uhr und das Programmfenster. Installiert wird nichts – das Tool nutzt die Laufzeit von ScoreIn Studio.
4. Im Programmfenster **Mit Windows starten** und **Im Netzwerk erreichbar** anhaken (nötig für Tablet und Handy). Fragt Windows nach der Firewall: „Zugriff zulassen“ für private Netzwerke.

**Auf eine neue Version wechseln:** Rechtsklick auf das Symbol bei der Uhr → **Beenden**, die neue `ScoreIn-nuLiga.exe` über die alte kopieren und starten. Einstellungen (`config.json`), Verlauf, Sicherungen und `protokoll.txt` liegen neben der .exe und bleiben erhalten.

**Programmfenster:** Webseite öffnen · QR-Code und Adresse für Handy/Tablet · Status (Datenbank, Saison, ScoreIn läuft?) · letzte Aktivität · Einstellungen · Datenordner, Neu starten, Minimieren, Beenden. Das X ist abgeschaltet; beendet wird über **Beenden**.

**Spiel-Einstellungen beim Import**

- **Erlaubte Aktionen** (Standard ab 1.7): Tor, Team-Timeout, 2-Minuten-Strafe. Gelbe und Rote Karte sind abgewählt und lassen sich pro Spiel anhaken.
- **Spieler** (wie in ScoreIn 2.11): „Aus der Aufstellung“, „Nur Rückennummer“ (Nummer wird eingetippt, am Stream Deck über einen Zahlenblock) oder „Ohne Spieler“.
- **Schiedsrichter:** Stehen sie in nuLiga beim Spiel, werden sie übernommen und beim Spiel in ScoreIn gespeichert (Spiel bearbeiten → Schiedsrichter). Seit 1.8 werden sie nicht mehr in eine Grafik-Vorlage geschrieben.

**Automatischer Neustart (ab 1.7):** Stürzt der Import-Server ab oder antwortet er dreimal hintereinander nicht (Prüfung alle 30 s), startet er sich selbst neu. Jeder Neustart steht mit Uhrzeit in `protokoll.txt` und (ab 1.9) in `ereignisse.txt`. Anders als `protokoll.txt` wird `ereignisse.txt` beim Neustart nicht geleert: Dort steht mit Uhrzeit, wann das Tool gestartet und beendet wurde, ob es abgestürzt ist und wer das Beenden angefordert hat (z. B. „Beenden angefordert von 127.0.0.1“ = Programmfenster oder ein zweiter Start am PC). Das Programm mit dem Symbol bei der Uhr selbst wird nicht überwacht – fehlt das Symbol, `ScoreIn-nuLiga.exe` neu starten.

**Gut zu wissen**

- Neu angelegte Spiele erscheinen in einem laufenden ScoreIn nach **Strg+R**.
- Das Tool schreibt ohne Rückfrage in ScoreIn-Datenbanken mit Schema 65 bis 68 (ScoreIn 2.9 bis 2.11). Bei einer neueren ScoreIn-Version fragt es vorher nach.
- Mit „Im Netzwerk erreichbar“ kann jeder im selben WLAN Spiele anlegen und löschen – in fremden Netzen (z. B. Hallen-WLAN) ggf. abschalten.
- Ausführliche Anleitung: `LIESMICH.txt` in der ZIP-Datei.

**Versionsstand:** 1.5: Programmfenster, QR-Code, Autostart · 1.7: Spieler-Auswahl für ScoreIn 2.11, Karten im Standard abgewählt, automatischer Neustart · 1.8: Option „Schiedsrichter in Grafik-Vorlage eintragen“ entfernt, falsche Meldung „Das Tool antwortet nicht.“ behoben · **1.9: falsche Meldung „Veraltetes Hintergrundprogramm – bitte neu starten“ behoben, Ereignisprotokoll `ereignisse.txt`.**

---

### 16. Lizenz und Hinweise

Firmware, Windows-Helper und Android-App stehen unter der **MIT-Lizenz** (© 2026 Andreas Kramer): Nutzung, Änderung und Weitergabe erlaubt, ohne Gewähr. Der Lizenztext liegt jeweils als `LICENSE` im Quellcode und auf GitHub.

Fremdbestandteile (Einzelheiten in `THIRD-PARTY-NOTICES.md`; das App-Symbol ist selbst gezeichnet):

| Bestandteil | Wo | Lizenz |
|---|---|---|
| Schrift DejaVu Sans Condensed Bold (als Glyphen eingebettet) | Firmware, Tastenbeschriftung | DejaVu / Bitstream-Vera-Lizenz (frei) |
| ESP-IDF von Espressif | Firmware | Apache License 2.0 |
| Go-Standardbibliothek | Windows-Helper | BSD-3-Clause |

Die Tabs „ScoreIn Fernbedienung“ und „Spielsteuerung“ zeigen Webseiten, die ScoreIn Studio selbst bereitstellt; das Projekt enthält keinen Code von ScoreIn. „ScoreIn“ ist eine Marke des jeweiligen Inhabers, „Elgato“ und „Stream Deck“ sind Marken der Corsair Memory, Inc. Dies ist ein privates Vereinsprojekt ohne Verbindung zu diesen Firmen.

Der nuLiga-Import (Kapitel 15) ist ein eigenes Programm und gehört nicht zu den Quellen unter MIT-Lizenz; es liest die öffentlich abrufbaren Spieldaten der nuLiga-App und enthält keinen Code von ScoreIn. „nuLiga“ ist eine Marke des jeweiligen Inhabers.
