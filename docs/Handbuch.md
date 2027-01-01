# Handbuch: Stream Deck über WLAN (ESP32-S3 „Network Dock“)

> **Stand:** Release 3.0 (01.01.2027) – Firmware 3.0.0 (Quellen; noch zu bauen) · Windows-Helper 3.0.0 · Tablet-App „ScoreIn Helper“ 7.0 · nuLiga-Import 1.9 · ScoreIn Studio 3.1 mit Studio-API · Stream Deck XL. Überblick: [Release-3.0.md](Release-3.0.md)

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

**Am PC muss dafür nichts installiert werden.** Nur für die optionale Lautstärke-Steuerung
(Kapitel 8) läuft am PC ein kleines Programm (`streamdeck-helper.exe`) oder wahlweise ein PowerShell-Skript.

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

Voraussetzung: **ESP-IDF 5.3 bis 6.x** (getestet mit 6.1) unter Windows.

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
  **Beim Wechsel auf 3.0.0 ist das Pflicht**, sonst fehlt der größere WLAN-/TCP-Empfangspuffer (Kapitel 7.1).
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
> (DHCP-Reservierung). Das erleichtert ScoreIn und das Helper-Skript.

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

![Statusanzeige auf dem Stream Deck XL (Firmware 2.11.0)](images/11-stream-deck-statusanzeige.png)

Die Tasten sind in vier Reihen zu je acht angeordnet (Taste 1 oben links, Taste 32 unten rechts):

| Reihe | Tasten | Inhalt |
|---|---|---|
| 1 | 1–8 | Status: WLAN (1), ScoreIn (2), Dock-IP (3), Signal (4), **ScoreIn starten** (8) |
| 2 | 9–16 | PC-Lautstärke (9–13), frei (14), **Sprecher** am Hallen-TV (15), **Hallen-TV erweitert** (16) |
| 3 | 17–24 | LED-Wand: Presets (17–23) und **Schwarz** (24) |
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
| 24    | **Schwarz**         | LED-Wand abblenden (FTB), nochmal drücken = wieder hell; rot „SCHWARZ“, solange sie schwarz ist |
| 25    | **2 × 15** Minuten  | ScoreIn mit Spiel „Heim gegen Gast“ und 2 × 15 Min. (neu) starten – siehe unten         |
| 26    | **2 × 20** Minuten  | wie 25, mit 2 × 20 Min.                                                                 |
| 27    | **2 × 25** Minuten  | wie 25, mit 2 × 25 Min.                                                                 |
| 28    | **2 × 30** Minuten  | wie 25, mit 2 × 30 Min.                                                                 |
| 30    | **2 × N** Minuten   | wie 25, mit der eigenen Spielzeit (orange; ab Firmware 2.14.0, Helper 2.5) |
| 31    | **Eigene Spielzeit festlegen** | öffnet den Ziffernblock – siehe unten |
| 32    | –                   | **5 Sekunden halten** = zurück zur Statusanzeige, auch wenn ScoreIn das Deck steuert    |

**Spiel starten (Tasten 25–28, ab Firmware 2.10.0, nur Stream Deck XL):** Ein Druck schickt den Auftrag an das Windows-Programm `streamdeck-helper.exe` (ab Version 2.0, Kapitel 8a) auf dem ScoreIn-PC. Läuft ScoreIn, wird es **ohne Rückfrage beendet** und neu gestartet; dann setzt der Helper die **Spielzeit** des Spiels „Heim gegen Gast“ und öffnet es wie mit „Spiel streamen“. Stand und Uhr des Spiels bleiben, wie sie sind (ab Helper 2.3 wahlweise zurücksetzen, Kapitel 8a). Die Taste zeigt den Fortschritt: **gelb** „startet … s“, dann **grün** „✓ gestartet – Taste 8“ oder **rot** „✗ Fehler“ mit Kurzgrund (z.B. „Spiel fehlt“, „Helper 2.0 nötig“). Während ein Start läuft, sind die anderen drei Tasten gesperrt. Der nuLiga-Import am PC läuft dabei weiter (ab Helper 2.0.1; mit 2.0 wurde er bei jedem Spielstart mitbeendet). Ab Helper 2.1 geht das wahlweise über die Studio-API von ScoreIn – dann ohne Neustart, mit Hotkey nach dem Start und automatischem Aufheben des Black-Outs (Kapitel 8a). Danach wie gewohnt **Taste 8** drücken, sobald Taste 2 „ScoreIn gefunden“ zeigt. Die Tasten 25–28 sind **grau**, solange der Helper nicht erreichbar ist.

**LED-Wand (Tasten 17–24, ab Firmware 2.11.0, nur Stream Deck XL):** Die Tasten 17–23 zeigen die Presets, die auf dem Novastar VX400 gespeichert sind – mit ihren Namen vom Gerät, sortiert wie am Gerät. Ein Druck lädt das Preset auf die LED-Wand. Farben: **orange** „● läuft“ = gerade auf der LED-Wand, **blau** „laden ▶“, **gelb** „lädt …“, **rot** „✗ Fehler“ (Grund im Webinterface), **grau** „nicht erreichbar“. **Taste 24 „Schwarz“** blendet die LED-Wand ab (FTB, Fade to Black), ein zweiter Druck macht sie wieder hell; solange sie schwarz ist, ist die Taste **rot**. Geschaltet wird nur die LED-Wand, nicht der Monitorausgang. Neue, umbenannte oder gelöschte Presets erscheinen nach spätestens 5 Sekunden. Der ESP muss dafür im selben Netz wie der VX400 sein (Halle); Einstellungen im Webinterface (Kapitel 7.4).

Die Tasten 9–13 sind **grau**, solange das Helper-Skript am PC nicht eingerichtet oder
nicht erreichbar ist (Kapitel 8).

**Sprecher (Taste 15, ab Firmware 2.13.0, nur Stream Deck XL):** Zeigt, ob der Sprecher am Hallen-TV („Handball Display System“) an ist – **grün „AN“** oder **rot „AUS“**, alle 5 Sekunden neu. Ein Druck schaltet um; währenddessen ist die Taste **gelb** „schaltet …“. Der ESP fragt über den Windows-Helper (ab 2.4), dort stehen Adresse und Token (Kapitel 8a). **Grau** „Hallen-TV einrichten“ = im Helper kein Token oder Helper älter als 2.4; grau „PC-Helper fehlt“ = Helper nicht erreichbar. Taste 14 bleibt als Abstand frei.

**Seite „Hallen-TV“ (Taste 16, ab Firmware 2.14.0, Helper 2.5):** Alle Schaltflächen der Service-Seite des Hallen-TV, angeordnet wie auf der Webseite: Reihe 1 die Umschalter **Auto Off, Auto Off 60 s, Sprecher, Musik** – Hintergrund in der Farbe der Webseite (grün = an, rot = aus), dazu in Worten der Zustand (**AN/AUS** bzw. **AKTIV/INAKTIV**) und was ein Druck tut („drücken: aus“, „→ aktivieren“), Reihe 2 **Caches löschen, Restart Videodj, Restart Desktop, Reboot**, Reihe 3 **TV On, TV Off**. Die vier Befehle der Reihe 2 brauchen zur Sicherheit einen **zweiten Druck innerhalb von 3 Sekunden** (die Taste zeigt orange „nochmal drücken“). Während gesendet wird, ist die Taste gelb, danach kurz grün „✓ gesendet“ oder rot „✗ Fehler“. **Taste 5 „◀ Zurück“** führt zurück zur Statusanzeige.

**Eigene Spielzeit (Tasten 30/31, ab Firmware 2.14.0, Helper 2.5):** Taste 30 startet das Spiel wie die Tasten 25–28, aber mit der eigenen Spielzeit (Standard 2 × 25). Taste 31 öffnet den Ziffernblock: Ziffern 1–9 links, 0 unter der Anzeige, die Anzeige zeigt „2 × … Minuten“. Erlaubt sind **1 bis 99 Minuten je Halbzeit** – höchstens zwei Ziffern, keine führende Null (gesperrte Ziffern sind grau). **OK** ist nur grün, wenn der Wert gültig ist, und speichert ihn dauerhaft im ESP; **Löschen** nimmt die letzte Ziffer weg; **Abbruch** geht ohne Änderung zurück. Über 45 Minuten braucht der Helper ab 2.5.

Hat ScoreIn das Deck übernommen, gehören **alle Tasten ScoreIn** – Lautstärke-, LED-Wand- und Spielstart-Tasten
gibt es dann nicht. Ausnahme: Taste 32 (5 s halten) wird immer erkannt; ScoreIn bekommt den
Druck auf Taste 32 dabei aber einmal mit.

---

### 7. Das Webinterface

Aufruf im Browser: [**http://streamdeck-bridge/**](http://streamdeck-bridge/) oder **http://<IP des ESP>/**
(im Setup-Hotspot: [**http://192.168.4.1**](http://192.168.4.1)). Die Seite aktualisiert sich alle 2 Sekunden
von selbst. Es gibt kein Passwort – das Webinterface ist für jeden im selben WLAN erreichbar.

![Gesamtansicht des Webinterfaces](images/00-uebersicht.png)

#### 7.1 Stream Deck (USB)

![Bereich Stream Deck](images/01-stream-deck.png)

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

**Schalter (ab 2.8.0 / 3.0.0):**

- **☑ Schneller Bildaufbau** (Standard: ein) – Tastenbilder per USB-**Bulk** statt Interrupt senden. Über Interrupt schafft ein Full-Speed-Host nur 64 Byte pro Millisekunde, ein Tastenbild braucht dann 60–130 ms. Mit Bulk gehen die Pakete direkt hintereinander (bis etwa 10× schneller). Beim Umschalten wird das Stream Deck kurz neu verbunden. Treten mit Bulk wiederholt Fehler auf, schaltet der ESP selbst dauerhaft auf Interrupt zurück (Haken ist dann aus).
- **☑ Überlappende Übertragung** (Standard: ein, ab 3.0.0) – der ESP gibt bis zu **3 Bildpakete gleichzeitig** an den USB-Controller, damit zwischen zwei Paketen keine Pause entsteht. Reihenfolge und Bestätigungen an ScoreIn bleiben gleich. Wirkt sofort, ohne Neuverbinden.

**Messwerte Bildaufbau (ab 3.0.0):**

Ein „Aufbau“ ist alles, was ScoreIn ohne Pause von mehr als 0,3 s an Tastenbildern schickt (z.B. ein Seitenwechsel).

| Zeile              | Bedeutung                                                                                                                               |
|--------------------|-----------------------------------------------------------------------------------------------------------------------------------------|
| Letzter Aufbau     | Anzahl Tastenbilder, Datenmenge und Gesamtdauer – vom ersten Bild von ScoreIn bis zur letzten Bestätigung des Stream Decks              |
| davon USB          | Zeit, in der die USB-Strecke beschäftigt war, mit Durchsatz (KB/s) und Anzahl gleichzeitiger Pakete (3 = überlappend, 1 = nacheinander) |
| Warten auf ScoreIn | Rest der Gesamtdauer: der ESP hatte nichts zu tun und wartete auf das nächste Bild vom PC                                               |
| Seit Start         | Summe aller Tastenbilder und Daten seit dem letzten Neustart des ESP                                                                    |

Der Hinweis darunter sagt, welcher Teil bremst. **Beispiel (Bild oben):** 128 Tastenbilder in 3,2 s, davon nur 0,3 s USB, 2,9 s (91 %) Warten auf ScoreIn. Dann bestimmt der **PC** das Tempo: ScoreIn erzeugt jedes Tastenbild einzeln als JPEG, nacheinander. Eine schnellere Firmware bringt dann nichts mehr. Hilfreich am PC: Netzteil anstecken, Windows-Energiemodus **„Beste Leistung“**, andere rechenintensive Programme schließen.

**Größerer Empfangspuffer (ab 3.0.0):** Der ESP nimmt von ScoreIn bis zu 32 KB am Stück an (vorher 11 KB). Das ist kein Schalter, sondern eine Einstellung beim Bauen – sie wirkt nur, wenn vor dem Bauen `sdkconfig` gelöscht und `idf.py fullclean` ausgeführt wurde (Kapitel 3).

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

![Bereich PC-Lautstärke & ScoreIn](images/04-pc-lautstaerke.png)

| Element                            | Bedeutung                                                                                                                                                 |
|------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------|
| Überschrift                        | aktuelle Lautstärke des ScoreIn-PCs, „Stumm“ oder „Helper nicht erreichbar“                                                                               |
| Statuszeile                        | Verbindung zum Helper und IP des PCs. Die PC-IP übernimmt der ESP **automatisch** aus der ScoreIn-Verbindung.                                             |
| Mute / Leiser – / Lauter + / 100 % | dieselben Funktionen wie die Tasten 9, 10, 12, 13 – praktisch zum Testen                                                                                  |
| Schlüssel                          | gemeinsames Geheimnis mit dem Helper-Skript (Buchstaben, Ziffern, `- _ .`)                                                                                |
| Port                               | Port des Helpers am PC (Standard **8765**)                                                                                                                |
| **Speichern**                      | Schlüssel und Port speichern                                                                                                                              |
| **Helper-Skript herunterladen**    | lädt `streamdeck-helper.ps1` – mit Schlüssel, Port und IP dieses ESP schon eingetragen. Ist noch kein Schlüssel gespeichert, erzeugt der ESP dabei einen. |

**ScoreIn mit Spiel starten (ab 2.10.0):** Die vier Knöpfe **2 × 15 / 20 / 25 / 30 Min.** machen dasselbe wie die Tasten 25–28 am Stream Deck. Darunter steht der Fortschritt bzw. die Meldung des Helpers (z.B. „✓ Heim gegen Gast geöffnet, Spielzeit 2 × 20 Min.“ oder der Fehlergrund). Braucht `streamdeck-helper.exe` ab 2.0 am PC – mit dem PowerShell-Skript geht das nicht.

**PC-Adresse:** Der ESP übernimmt die IP des PCs aus der ScoreIn-Verbindung und merkt sie sich ab 2.10.0 **dauerhaft** – so funktionieren Lautstärke- und Spielstart-Tasten auch direkt nach dem Einschalten, wenn ScoreIn noch nicht läuft.

Einrichtung des Helpers am PC: Kapitel 8. Beim PowerShell-Skript nach einer Änderung von Schlüssel oder Port das Skript neu herunterladen; das Windows-Programm holt die Werte im Menü mit „Einstellungen vom ESP importieren“.

#### 7.4 LED-Wand – Novastar VX400 (Tasten 17–24, ab 2.11.0)

| Element                         | Bedeutung                                                                                                   |
|---------------------------------|-------------------------------------------------------------------------------------------------------------|
| Überschrift                     | „Aktiv: <Preset>“, „LED-Wand ist SCHWARZ“, „Lädt …“ oder „VX400 nicht erreichbar“                          |
| Statuszeile                     | Zustand und Adresse des VX400                                                                               |
| Preset-Knöpfe                   | ein Knopf je Preset auf dem VX400 (Namen vom Gerät); das laufende ist markiert – dieselbe Funktion wie die Tasten 17–23 |
| **Schwarz**                     | LED-Wand abblenden bzw. wieder hell – wie Taste 24                                                          |
| **LED-Wand anzeigen**           | ein/aus: aus = der ESP fragt den VX400 nicht ab, die Tasten 17–24 bleiben schwarz                           |
| Adresse des VX400               | Adresse der Novastar-Weboberfläche (Standard `http://10.20.10.76:19999/web/unico/unicos/index.html`) oder nur die IP |
| **Speichern** / **Novastar-Weboberfläche öffnen** | Einstellungen speichern / Weboberfläche des VX400 in neuem Fenster                     |

Der ESP spricht den VX400 über die Schnittstelle seiner Weboberfläche an (Port 19999), genau wie die Tablet-App ab 4.8 – ein Passwort ist nicht nötig, der Schlüssel wird aus Seriennummer und Startzeit des Geräts berechnet. Nach jedem Druck auf „Schwarz“ prüft der ESP, ob die Wand wirklich umgeschaltet hat. Die Einstellung ist in der Sicherung (Kapitel 7.7) enthalten.

#### 7.5 Netzwerk

![Bereich Netzwerk](images/05-netzwerk.png)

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

![Bereich Firmware-Update](images/06-firmware-update.png)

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

![Bereich Einstellungen sichern](images/07-sicherung.png)

- **Sicherung herunterladen** – speichert alle Einstellungen als JSON-Datei.
- **Sicherung wiederherstellen** – Datei wählen → **Wiederherstellen & Neustart**.

Details: Kapitel 11.

#### 7.8 System

![Bereich System](images/08-system.png)

| Element                     | Bedeutung                                                       |
|-----------------------------|-----------------------------------------------------------------|
| Firmware                    | laufende Version                                                |
| Laufzeit                    | Zeit seit dem letzten Start                                     |
| Freier Speicher             | freier Arbeitsspeicher des ESP (normal: über 100 KB)            |
| **Neustart**                | startet den ESP neu (ScoreIn wird kurz getrennt)                |
| **Alle WLAN-Daten löschen** | löscht alle gespeicherten WLANs → Neustart in den Setup-Hotspot |

Alle WLAN-Daten lassen sich auch ohne Webinterface löschen: **BOOT-Taste am ESP 5 Sekunden halten**.

---

### 8. PC-Helper: Lautstärke, Ausgabegerät, ScoreIn starten

Für die Lautstärke-Tasten (und ab Version 2.0 für die Spielstart-Tasten) läuft auf dem ScoreIn-PC ein kleiner **Helper**. Es gibt ihn in zwei Formen – beide verstehen dieselben Befehle, ESP und Tablet-App merken keinen Unterschied. **Nur eine von beiden starten** (gleicher Port).

|                     | Windows-Programm streamdeck-helper.exe (empfohlen) | PowerShell-Skript streamdeck-helper.ps1 |
|---------------------|----------------------------------------------------|-----------------------------------------|
| Start               | Doppelklick                                        | über PowerShell-Befehl                  |
| Anzeige             | Lautsprecher-Symbol neben der Uhr                  | keine (verstecktes Fenster)             |
| Einrichtung         | holt Schlüssel und Port selbst vom ESP (Import)    | Werte stehen im Skript                  |
| Autostart, Firewall | richtet das Programm selbst ein                    | von Hand (Verknüpfung, Befehl)          |
| Bevorzugtes Ausgabegerät | ja                                            | nein                                    |
| ScoreIn beenden / mit Spiel starten (Tasten 25–28) | ja, ab Version 2.0  | nein                                    |
| Download            | Kapitel 14                                         | Webinterface des ESP                    |

#### 8a. Windows-Programm (streamdeck-helper.exe)

1. `streamdeck-helper-3.0.0.zip` (Kapitel 14) herunterladen, entpacken und `streamdeck-helper.exe` auf dem ScoreIn-PC in einen eigenen Ordner legen, z.B. `C:\StreamDeck\`.
2. Doppelklick. Beim allerersten Start warnt Windows evtl. „Der Computer wurde durch Windows geschützt“ (das Programm ist nicht signiert) → **Weitere Informationen** → **Trotzdem ausführen**.
3. Das Programm fragt einmalig:
   - **Mit Windows starten?** → *Ja* (startet dann bei jeder Anmeldung automatisch).
   - **Firewall freigeben?** → *Ja*, Windows fragt einmal nach Administratorrechten.
4. **Einstellungen holt das Programm selbst:** Beim ersten Start liest es das Helper-Skript aus dem Webinterface des ESP (Adresse `streamdeck-bridge`) und übernimmt daraus **Schlüssel, Port und die IP des ESP**. Eine Meldung neben der Uhr bestätigt „Einstellungen importiert“. Am ESP muss dafür nichts geändert werden.
   - Findet es den ESP nicht (z.B. weil der Router den Namen nicht kennt), öffnet sich das Einstellungsfenster: bei *ESP-Adresse* die **IP des ESP** (Taste 3 am Stream Deck) eintragen → **Vom ESP importieren** → **Speichern**.
   - Ohne Netzwerkverbindung zum ESP: das Skript im Webinterface mit **„Helper-Skript herunterladen“** speichern und im Programm **„Einstellungen aus Skript-Datei importieren …“** wählen. Das geht auch mit dem Skript aus der Tablet-App.
5. Fertig: Nach wenigen Sekunden zeigt **Taste 11** am Stream Deck die Lautstärke.

**Symbol neben der Uhr** (ggf. unter dem Pfeil „ausgeblendete Symbole“): **blau** = bereit, **rot** = stumm, **grau** = Problem (Port belegt, kein Schlüssel, kein Audiogerät). Mauszeiger darauf zeigt Port und Lautstärke. **Klick** aufs Symbol öffnet das Menü:

| Menüpunkt                                    | Funktion                                                                                                        |
|----------------------------------------------|-----------------------------------------------------------------------------------------------------------------|
| Stumm an/aus · Leiser · Lauter · 100 %       | Lautstärke direkt am PC (wie Tasten 9–13)                                                                       |
| Ausgabegerät ▸                               | bevorzugtes Ausgabegerät wählen (Haken) oder „Keine Vorgabe“ – siehe unten                                      |
| ScoreIn ▸ ScoreIn mit Spiel „Heim gegen Gast“ starten ▸ 2 × 15 / 20 / 25 / 30 Min. | wie die Tasten 25–28 – siehe „ScoreIn steuern“ unten |
| ScoreIn ▸ ScoreIn starten (fernsteuerbar, ohne Spiel) | ScoreIn neu starten (ein laufendes ScoreIn wird vorher beendet) |
| ScoreIn ▸ ScoreIn beenden | ScoreIn schließen wie über das X; hängt es 20 s, bietet der Helper „hart beenden“ an |
| Einstellungen …                              | Schlüssel, Port, Schrittweite, erlaubte Geräte, „Alle Geräte im Netz erlauben“, ESP-Adresse, bevorzugte Ausgabe, ScoreIn-Spiel (Heim / Gast) |
| Einstellungen vom ESP importieren            | Schlüssel und Port neu vom ESP holen – z.B. nachdem sie im Webinterface geändert wurden                         |
| Einstellungen aus Skript-Datei importieren … | Werte aus einem heruntergeladenen `streamdeck-helper.ps1` (ESP oder Tablet-App) oder einer `.ini` übernehmen    |
| Mit Windows starten                          | Autostart ein/aus (Haken)                                                                                       |
| Windows-Firewall freigeben …                 | legt die Firewall-Regel „StreamDeck Helper (exe)“ an                                                            |
| Protokoll öffnen                             | zeigt, wer wann welchen Befehl geschickt hat (`streamdeck-helper.log`)                                          |
| Beenden                                      | Helper beenden                                                                                                  |

**Bevorzugtes Ausgabegerät:** Im Einstellungsfenster bei *Bevorzugte Ausgabe* (oder im Menü unter *Ausgabegerät*) das Gerät wählen, über das der Ton laufen soll – z.B. den HDMI-Ausgang zur Videowand oder die Lautsprecher. Stellt jemand in Windows ein anderes Ausgabegerät ein (oder steckt Windows nach einem Kopfhörer/Monitor selbst um), schaltet der Helper **nach spätestens 2 Sekunden zurück** und meldet „Ausgabe zurückgestellt“ neben der Uhr. Ist das bevorzugte Gerät gerade nicht angeschlossen, wartet der Helper und schaltet um, sobald es wieder da ist. „Keine Vorgabe (Windows entscheidet)“ schaltet die Funktion ab. Jede Umschaltung steht im Protokoll.

**ScoreIn steuern (ab Version 2.0):** Menü *ScoreIn*, die Tasten 25–28 am Stream Deck, die Knöpfe im Webinterface (Kapitel 7.3) und die Tablet-App (Kapitel 9) lösen alle denselben Ablauf aus:

1. Läuft ScoreIn, wird es **ohne Rückfrage beendet** – erst wie über das X; reagiert es nach 8 Sekunden nicht (z.B. weil ScoreIn bei laufendem Spiel nachfragt), hart. Übrig gebliebene ScoreIn-Prozesse ohne Fenster werden ebenfalls beendet.
2. ScoreIn startet neu – mit **Fernsteuer-Zugang** (Startparameter `--remote-debugging-port=9222`, nur auf diesem PC erreichbar). **ScoreIn selbst wird nicht verändert.**
3. Der Helper sucht das nicht beendete Handballspiel **„Heim gegen Gast“** (Mannschaftsnamen im Einstellungsfenster unter *ScoreIn-Spiel* änderbar; bei mehreren das zeitlich nächste) und setzt dessen **Spielzeit** auf 2 × 15 / 20 / 25 / 30 Minuten – über ScoreIns eigene Speicherfunktion; in der Datenbank ist das `games.game_meta` → `rules.halfMinutes` und gilt nur für dieses Spiel.
4. Das Spiel wird geöffnet wie mit dem Knopf **„Spiel streamen“**. **Stand und Uhr bleiben**, wie sie sind (kein Zurücksetzen – bei Bedarf in ScoreIn „Reset“).
5. Am Stream Deck **Taste 8** drücken, sobald ScoreIn das Dock gefunden hat (Taste 2 grün).

Dauer: ca. 5–15 Sekunden, nach einem PC-Neustart bis ca. 40 Sekunden. Ergebnis und Fehler stehen als Meldung neben der Uhr, im Menü (*ScoreIn* → Statuszeile) und im Protokoll. Für Tests im Browser: `/scorein/start?min=20&key=…`, `/scorein/quit?key=…`, `/scorein/status?key=…`.

> ⚠️ Ein Spielstart beendet ein laufendes ScoreIn sofort – nicht während eines laufenden Spiels drücken. Am besten ScoreIn künftig nur noch über den Helper (oder Taste 25–28) starten, dann ist es immer fernsteuerbar.

**Hallen-TV (ab Version 2.4):** Im Einstellungsfenster links unten der Bereich *Hallen-TV* für das „Handball Display System“: Adresse (Standard `https://handballtv.mbtec.de`) und **Token**. Der Token wird verschlüsselt gespeichert (nur dieser Windows-Benutzer kann ihn lesen) und nie angezeigt; Feld leer lassen = gespeicherten Token behalten. **Prüfen** fragt das Hallen-TV und zeigt, ob der Sprecher an oder aus ist. Damit kann die Tablet-App (ab 5.0) den Sprecher abschalten: Der Helper sendet „Sprecher Off“ (`POST /play_service_action`) und liest den Zustand (`GET /api/toggle_status?source=service`), beides mit `Authorization: Bearer …`. **Ab 2.9: LED-Wand automatisch schwarz** – in den Einstellungen (rechte Spalte unter „Preset beim Start“) einschaltbar: Fragt die eingestellte Zeit (1–240 Min., Standard 15) lang weder ein Tablet noch der ESP beim Helper an, schaltet er die LED-Wand einmal schwarz. Meldet sich wieder jemand, beginnt die Zeit neu; hell wird die Wand beim nächsten Spielstart oder mit „Schwarz“. **Ab 2.8** hat das Menü am Symbol ein Untermenü **LED-Wand** (Presets laden, Schwarz schalten, Stand alle 30 s); die Einträge Stumm/Leiser/Lauter/100 % und das Untermenü ScoreIn sind entfernt. **Ab 2.7 ist der Helper die zentrale Stelle:** Tablet-App und ESP verbinden sich nur noch mit ihm. Er fragt die LED-Wand ab und steuert sie (`GET /nova/status`, `/nova/preset?serial=N`, `/nova/black?on=1|0`) und speichert die gemeinsamen Einstellungen: eigene Spielzeit (Taste „2 × N“ an App und Stream Deck), Schlüssel der ScoreIn-Webseiten (verschlüsselt), NuLiga-Adresse, Adresse der LED-Wand (`GET /config`, `/config/set?…`). Ab 2.7.1 stehen links unten im Einstellungsfenster die **ScoreIn-Webseiten für die Tablet-App** (Fernbedienung, Spielsteuerung: Link aus ScoreIn einfügen oder nur den Token, im Klartext; Feld leeren löscht; NuLiga-Adresse); die App zeigt sie nur noch an. Ab 2.7.3 gibt es „Vom ESP importieren“ und „Aus Datei importieren“ nicht mehr – alles wird im Helper eingetragen. Neu unter Schritt 5: **Preset beim Start** – dieses Preset des VX400 lädt der Helper beim Spielstart, falls es nicht schon läuft. `/scorein/status` meldet `clockRunning`; läuft die Spieluhr, fragt die App vor dem Start nach. Ab 2.5.2 hat das Einstellungsfenster einen senkrechten Teiler zwischen den Spalten, und alle Texte sind vollständig lesbar. Für die Tablet-App liefert `/scorein/status` zusätzlich `plan` (Schritte beim Spielstart nach den Haken), `stage`/`stageText`/`step`/`steps` (laufender Schritt) und ab 2.5.3 `results` (je Schritt `ok` oder `fail`; ab 2.5.4 gilt eine nicht erreichbare LED-Wand als `fail`) und ab 2.5.5 `gameHalf` (Minuten je Halbzeit des eingestellten Spiels). Ab 2.5 stehen im Untermenü alle zehn Schaltflächen der Service-Seite. Ab 2.5.1 nennt jede Umschalter-Zeile den Zustand und was ein Klick tut, z. B. „● Sprecher: AN (grün) → ausschalten“, „○ Musik: AUS (rot) → einschalten“, „● Auto Off: AKTIV (grün) → deaktivieren“; oben steht, wie alt der Stand ist (Aktualisierung alle 30 s). Caches löschen, Restart Videodj, Restart Desktop und Reboot fragen vorher nach; TV On/TV Off senden direkt; für App und ESP `GET /halltv/press?id=…` (folgenreiche nur mit `&confirm=1`) und `GET /scorein/focus` (ScoreIn nach vorne, Spielsteuerung öffnen). Ab 2.4.1 gibt es am Symbol das Untermenü **Hallen-TV** mit dem Zustand („Sprecher ist AN/AUS (vor … s)“) und den Punkten **Sprecher an** / **Sprecher aus** (Haken = aktueller Zustand). Der Knopf „Sprecher Off“ am Hallen-TV ist ein Umschalter; der Helper drückt ihn nur, wenn der Zustand nicht schon stimmt, und prüft danach. Befehle für App und ESP: `GET /halltv/status?key=…`, `GET /halltv/sprecher-off?key=…` und `GET /halltv/sprecher-on?key=…` → `{"ok":true,"halltv":{"speaker":"on"|"off",…}}`.

**ScoreIn-Steuerung einstellen (ab Version 2.1, ab 2.2 direkt im Einstellungsfenster):** Im Einstellungsfenster des Helpers steht rechts der Bereich *ScoreIn-Steuerung* (auch über Menü *ScoreIn* → *ScoreIn-Steuerung einstellen …*). „Spiele und Hotkeys laden“ füllt die Auswahllisten aus ScoreIn:

| Bereich | Inhalt |
|---|---|
| **Art der Steuerung** | Ab Helper 2.6 nur noch **Studio-API** (ScoreIn ab 3.1 mit gebuchtem Add-on „Studio-API“); der frühere Modus *Fernsteuer-Port* ist entfernt. Spielzeit setzen, Spiel prüfen, laufende Spieluhr anhalten (`clock.stop`) und Hotkey auslösen laufen über die offizielle Schnittstelle. Öffnen, Zurücksetzen und Black-Out kann die API noch nicht; dafür startet der Helper ScoreIn bei Bedarf einmal im Hintergrund mit Fernsteuer-Zugang neu. |
| **API-Schlüssel** | in ScoreIn unter *Einstellungen → Studio-API* anlegen, Rechte **read, write, control**. Wird verschlüsselt gespeichert (nur unter diesem Windows-Benutzer lesbar) und nie wieder angezeigt. |
| **ScoreIn-Spiel** | Auswahlliste aller nicht beendeten Spiele (nächstes oben) – ersetzt das Eintippen von „Heim“ und „Gast“. „Spiele und Hotkeys laden“ holt die Liste. |
| **Ablauf beim Spielstart** (ab 2.3) | Haken = wird gemacht, in dieser Reihenfolge: **1.** Spielzeit vom Stream Deck übernehmen · **2.** Spiel in der Spielsteuerung öffnen (immer) · **3.** Spiel zurücksetzen – Stand, Uhr, Abschnitt, Ereignisse und Zähler auf Anfang, wie der Knopf „Reset“ neben der Uhr; geht nur bei angehaltener Uhr · **4.** Black-Out der ScoreIn-Ausgaben aufheben · **5.** „Schwarz“ der LED-Wand (Novastar VX400, Adresse daneben) ausschalten – ist der VX400 nicht erreichbar, startet das Spiel trotzdem · **6.** Hotkey auslösen (nur Studio-API, Auswahl daneben), z. B. das Begrüßungs-Template. |

> Ist das gewählte Spiel gerade in der Spielsteuerung offen und die Spielzeit soll sich ändern, verlässt der Helper die Spielsteuerung kurz und öffnet sie danach wieder – sonst nimmt die Studio-API keine Änderung an.

> ⚠️ Mit Haken bei „Spiel zurücksetzen“ löscht jeder Spielstart Stand und Ereignisse des gewählten Spiels. Bei laufender Uhr sperrt ScoreIn das Zurücksetzen.

**Hinweise:**

- Die Einstellungen stehen in `streamdeck-helper.ini` neben der .exe (oder in `%APPDATA%\StreamDeck-Helper`, falls der Ordner schreibgeschützt ist).
- Nochmaliger Doppelklick auf die .exe öffnet die Einstellungen. Eine **neue Version** einfach starten – sie beendet die alte automatisch und übernimmt.
- „Port belegt“: Es läuft noch das PowerShell-Skript → dieses beenden (Autostart-Verknüpfung des Skripts löschen). Der Helper versucht es alle 10 Sekunden erneut.
- Tablet-App zusätzlich nutzen: In den Einstellungen bei *Erlaubte Geräte* die IP des Tablets ergänzen (durch Komma getrennt) oder „Alle Geräte im Netz erlauben“ anhaken; in der App denselben Schlüssel eintragen. Beim Import werden erlaubte Geräte nur ergänzt, ein eingetragenes Tablet bleibt also erlaubt.
- Schlüssel oder Port im Webinterface geändert? Im Menü **„Einstellungen vom ESP importieren“** klicken.

#### 8b. PowerShell-Skript (Alternative)

Für die Lautstärke-Tasten läuft auf dem ScoreIn-PC ein kleines **PowerShell-Skript**
(`streamdeck-helper.ps1`). Es wartet auf Befehle vom ESP und stellt die
**Windows-Lautstärke** ein. Eine Installation ist nicht nötig.

#### Einrichten

1. Webinterface → **PC-Lautstärke** → optional eigenen **Schlüssel** eintragen →
   **Speichern** → **Helper-Skript herunterladen**.
2. Die Datei auf dem ScoreIn-PC speichern unter `C:\StreamDeck\streamdeck-helper.ps1`.
3. **Firewall freigeben** – PowerShell **als Administrator** öffnen und eingeben:

   ```powershell
   New-NetFirewallRule -DisplayName "StreamDeck Helper" -Direction Inbound -Protocol TCP -LocalPort 8765 -Action Allow -Profile Private
   ```

   Das WLAN muss in Windows als **„Privates Netzwerk“** eingestellt sein.
4. **Testen** – normale PowerShell:

   ```powershell
   powershell -ExecutionPolicy Bypass -File C:\StreamDeck\streamdeck-helper.ps1
   ```

   Im Browser am PC aufrufen: [`http://127.0.0.1:8765/status?key=<Schlüssel>`](http://127.0.0.1:8765/status?key=%3CSchl%C3%BCssel%3E) →
   Antwort z.B. `{"ok":true,"volume":45,"muted":false}`
5. **Autostart:** `Win + R` → `shell:startup` → Rechtsklick → Neu → Verknüpfung, Ziel:

   ```
   powershell.exe -ExecutionPolicy Bypass -WindowStyle Hidden -File C:\StreamDeck\streamdeck-helper.ps1
   ```
6. ScoreIn starten (der ESP lernt die PC-IP aus der ScoreIn-Verbindung). Nach wenigen
   Sekunden zeigt **Taste 11** die Lautstärke.

Die gleiche Anleitung steht als Kommentar oben im heruntergeladenen Skript.

#### Sicherheit

- Jeder Befehl braucht den **Schlüssel**.
- Das Skript nimmt Befehle nur von der **IP des ESP** und vom PC selbst (`127.0.0.1`) an  
  (Zeile `$Allowed` im Skript). Ändert sich die IP des ESP, das Skript neu herunterladen –  
  oder dem ESP im Router eine feste IP geben.

#### Befehle (für Tests im Browser, immer mit `?key=…`)

| Aufruf          | Wirkung                                                     |
|-----------------|-------------------------------------------------------------|
| `/status`       | Lautstärke und Stumm-Zustand abfragen                       |
| `/mute`         | Stummschaltung umschalten                                   |
| `/down` · `/up` | leiser / lauter um die Schrittweite (`$Step`, Standard 5 %) |
| `/max`          | 100 %                                                       |
| `/set?v=60`     | auf 60 % setzen                                             |

Beenden: Task-Manager → Details → `powershell.exe` beenden.

---

### 9. Tablet-App „ScoreIn Helper“

Die **Android-App** (Tablet oder Handy, ab Android 8) bündelt alles, was man am Kampfgericht braucht. Aktuelle Version: **5.4** (App-Symbol: weißer Handballer im Sprungwurf auf Orange) (bis 4.1 hieß die App „Stream-Deck Lautstärke“; beim Update bleiben die Einstellungen erhalten). Die App läuft **nur im Querformat** und im **Vollbild** (Android-Leisten ausgeblendet, Wischen vom Bildschirmrand zeigt sie kurz; abschaltbar in den Einstellungen). Die Navigation ist **oben**:

| Tab | Inhalt |
|---|---|
| **Lautstärke** | Lautstärke des ScoreIn-PCs und Presets der LED-Wand (Novastar VX400) |
| **Spiel einstellen** | ScoreIn mit Spiel „Heim gegen Gast“ und 2 × 15 / 20 / 25 / 30 Min. starten |
| **ScoreIn Fernbedienung** | ScoreIn-Fernsteuerung – die Webseite, die ScoreIn Studio selbst am PC bereitstellt (`http://PC:5174/?studioToken=…#/`) |
| **Spielsteuerung** (erscheint beim Öffnen der App) | ScoreIn-Deck mit den Tasten als Webseite (`http://PC:5174/#/deck?token=…`) |
| **NuLiga Import** 🔒 | Seite des nuLiga-Imports am PC (`http://PC:8777/`, Kapitel 15) |
| **Einstellungen** 🔒 | PC-Helper, ScoreIn-Webseiten, LED-Wand (Novastar), Verbindungen prüfen, Helper-Skript, App-Update, Info & Lizenzen |
| **Schließen** | beendet die App |

🔒 = öffnet sich erst nach der Rückfrage **„Achtung! Sensible Einstellungen“** → **OK** oder **Abbrechen**.

#### Tabs „Lautstärke“ und „Spiel einstellen“

- **Lautstärke:** große Anzeige in %, Schieberegler, Tasten **Mute · – · + · 100 %**. Die Statuszeile unter der Navigation antippen = PC neu suchen.
- **LED-Wand (Novastar VX400)** – unten auf der Seite „Lautstärke“ (ab App 4.8): genau die Presets, die auf dem VX400 gespeichert sind, mit ihren Namen vom Gerät (z. B. „HDMI IN“, „ScoreIN“, „Hallen PC“). Tippen lädt das Preset sofort; das laufende Preset ist **orange**, oben rechts steht **aktiv: …** (grün). Neue, umbenannte oder gelöschte Presets erscheinen nach spätestens 5 Sekunden. Ist der VX400 nicht erreichbar (z. B. zu Hause), steht dort **nicht erreichbar** und die zuletzt gelesenen Presets bleiben grau stehen. Daneben sitzt die Taste **Schwarz** (ab App 4.9): Sie blendet die LED-Wand ab (FTB, Fade to Black), ein zweiter Druck macht sie wieder hell. Solange die Wand schwarz ist, ist die Taste rot und oben steht „LED-Wand ist SCHWARZ“ – auch wenn am VX400 oder am Stream Deck geschaltet wurde. Geschaltet wird nur die LED-Wand selbst, nicht der Monitorausgang.
- **Bild & Ton** (ab App 5.3, vorher „Lautstärke“) – drei Bereiche, jeder mit Status und einer Zeile Erklärung: **Lautstärke Hallen-PC** (Lautstärke der Audiowiedergabe am Hallen-PC, auch z. B. die Hallen-Hupe; Tasten Mute · – · + · 100 % und daneben als 5. Feld die tatsächliche Lautstärke in %), **LED-Wand** (Eingänge der großen Anzeige: Presets und Schwarz) und **Hallen-TV** (zeigt die Spielereignisse auf den beiden Bildschirmen in der Halle, begleitet von einem KI-Sprecher; eine Taste in der Größe der Lautstärke-Tasten: grün „Sprecher AN → ausschalten“, rot „Sprecher AUS → einschalten“).
- **Spiel einstellen** (ab 5.3, Anordnung ab 5.5): sechs gleich große Tasten in zwei Reihen. Links die festen Spielzeiten 2 × 15 / 20 (oben) und 2 × 25 / 30 (unten), rechts **2 × N** (einstellbare Spielzeit; die Zahl ist orange umrandet) und darunter **Minuten wählen …** (1 bis 99 Minuten je Halbzeit für die Taste 2 × N). Die Taste, die der Spielzeit des im Helper eingestellten Spiels entspricht, hat einen hellgrünen Rahmen; gibt es diese Zeit nicht als feste Taste, bekommt die Taste 2 × N diese Zeit (ab App 5.10 mit Helper 2.5.5 im Studio-API-Modus). Läuft in ScoreIn noch eine Spieluhr, fragt die App ab 6.0 zuerst nach („Die Spieluhr läuft!“); der Helper hält sie dann über die Studio-API an (Schritt „Uhr anhalten“, ab Helper 2.6). Darunter die kompakte Karte **Status am Hallen-PC**: oben klein die Verbindung zum PC, dann eine Zeile mit dem laufenden Schritt („▶ 5/8 Spiel wird zurückgesetzt …“) bzw. dem Ergebnis, darunter alle Schritte in vier Spalten (welche es gibt, bestimmen die Haken in den Helper-Einstellungen): ✓ erledigt, ✗ rot: nicht positiv zurückgemeldet (Fehler, nicht erreichbar – z. B. die LED-Wand außerhalb der Halle – oder nicht ausgeführt), ▶ läuft gerade, ○ kommt noch. Der Hotkey steht mit dem im Helper gewählten Namen da, z. B. „Hotkey (Spielstand)“. Auch ein Start vom Stream Deck oder aus dem Helper-Menü wird angezeigt. Haken je Schritt ab Helper 2.5.3. Der Spielname im Titel kommt aus dem Helper und wird bei jedem Öffnen aktualisiert.
- **ScoreIn Fernbedienung** steht ab 5.3 rechts neben „Spielsteuerung“ und fragt vor dem Öffnen nach („Achtung! … wirklich öffnen?“).
- **Einstellungen** (ab 5.4 neu gegliedert, jeder Bereich als eigene Karte): Hallen-TV · Verbindung zum Hallen-PC · LED-Wand · ScoreIn-Webseiten · Verbindungen prüfen · Tablet & Anzeige · Helper-Skript · App-Update · Info. **Hallen-TV → Schaltflächen** (ab 5.3): alle zehn Schaltflächen der Service-Seite wie auf der Webseite angeordnet; Umschalter mit Zustand in Farbe und Worten, Reboot/Restart/Caches löschen mit Rückfrage, „Stand abfragen“.
  
  Die App spricht den VX400 über die Schnittstelle seiner Weboberfläche an (Port 19999), genau wie die Weboberfläche selbst; der PC wird dafür nicht gebraucht. Den nötigen Schlüssel berechnet sie aus Seriennummer und Startzeit des Geräts – ein Passwort ist nicht nötig, nach einem Neustart des VX400 holt sie ihn selbst neu.
- **Spiel einstellen:** Tasten **2 × 15 / 20 / 25 / 30 Min.** – genau wie die Tasten 25–28 am Stream Deck (Ablauf: Kapitel 8a, „ScoreIn steuern“). Die Taste zeigt gelb „startet …“, dann grün „✓ gestartet“ oder rot „✗ Fehler“. Braucht `streamdeck-helper.exe` ab 2.0 am PC.
- Tasten und Schrift haben auf dem Tablet (z. B. Galaxy Tab) feste, gut lesbare Größen und stehen mittig; die Spielstart-Tasten als 2 × 2-Feld. Die Schriftgröße in den Android-Einstellungen spielt keine Rolle.

#### Tabs „ScoreIn Fernbedienung“ und „Spielsteuerung“

Die App zeigt die Fernsteuerung (Fernbedienung) und das Deck (Spielsteuerung) von ScoreIn Studio direkt an – es sind die Webseiten, die ScoreIn auf Port 5174 anbietet. Beim Wechsel zwischen den Tabs und beim Drehen bleibt die Verbindung bestehen. Nach einem Spielstart (ScoreIn wird dabei neu gestartet) laden sich beide Seiten automatisch neu. Ist ScoreIn nicht erreichbar, steht dort eine Meldung mit **Erneut versuchen**.

**Einmal einrichten:** Die Adresse des ScoreIn-PCs ist dieselbe wie die des PC-Helpers (wird automatisch übernommen), Port 5174. Nur die beiden **Tokens** müssen einmal eingetragen werden – sie ändern sich in ScoreIn nicht:

1. In ScoreIn den Link für die Fernsteuerung bzw. das Deck anzeigen lassen.
2. Den Link im Browser des Tablets öffnen → **Teilen** → **ScoreIn Helper**. Die App übernimmt Adresse und Token und öffnet den passenden Tab.
3. Alternativ: in den Einstellungen den Token am Ende der jeweiligen Adresse einfügen → **Speichern**.

> Der **studioToken** erlaubt die volle Steuerung von ScoreIn. Er wird nur in der App auf dem Tablet gespeichert (keine Android-Sicherung) und gehört nicht ins Wiki, auf GitHub oder in E-Mails.

> **Ab ScoreIn Studio 2.11:** Echte Stream Decks und mobile Decks (Tab „Spielsteuerung“) teilen sich die Zahl an Decks, die das ScoreIn-Paket erlaubt. Das Stream Deck XL am ESP zählt dabei als echtes Gerät. Ist kein Platz mehr frei, lehnt ScoreIn das mobile Deck ab (Meldung auf der Seite, alle Plätze belegt) – dann in ScoreIn unter Einstellungen → Stream Deck ein Gerät trennen oder das Paket prüfen. Jedes mobile Deck hat in ScoreIn seinen eigenen Token; in der App den Token des gewünschten Decks eintragen.

#### Tab „NuLiga Import“

Zeigt die Seite des Programms **ScoreIn nuLiga-Import**, das am PC läuft und Spiele aus nuLiga in ScoreIn anlegt (Port 8777, z. B. `http://192.168.178.75:8777/`, Kapitel 15). Am PC muss dafür im Programmfenster „Im Netzwerk erreichbar“ angehakt sein. Die Adresse wird automatisch aus der IP des PCs gebaut und steht vollständig in den Einstellungen; dort kann auch eine andere Adresse eingetragen werden.

#### Tab „Einstellungen“

- **ScoreIn-PC / PC-Helper:** PC-IP (leer = automatisch im WLAN suchen), **PC jetzt suchen**, Port, Schlüssel (verdeckt – **Anzeigen** blendet ihn ein; „Neu“ erzeugt einen zufälligen), Bildschirm anlassen, **Vollbild**, Widget-Bestätigung.
- **ScoreIn-Webseiten (vollständige Adressen):**
  - ScoreIn Fernbedienung: `http://PC-IP:5174/?studioToken=…#/`
  - Spielsteuerung: `http://PC-IP:5174/#/deck?token=…`
  - NuLiga Import: `http://PC-IP:8777/`
  
  Ist der PC bekannt, werden die Adressen automatisch eingetragen; fehlt ein Token, endet die Adresse auf `studioToken=` bzw. `token=` – dann nur den Token anhängen (oder den Link über **Teilen** übernehmen). Automatisch gebaute Adressen ziehen bei einer neuen PC-IP mit, selbst eingetragene andere Adressen bleiben fest. **Verbindungen prüfen** zeigt alle Adressen vollständig.
- **LED-Wand (Novastar VX400):** anzeigen ein/aus, **Adresse** der Novastar-Weboberfläche (z. B. `http://10.20.10.76:19999/web/unico/unicos/index.html`) oder nur die IP, **Novastar-Weboberfläche öffnen**. Presets und ihre Namen kommen vom Gerät; anlegen und umbenennen in der Weboberfläche des VX400.
- **Verbindungen prüfen:** zeigt für PC-Helper, ScoreIn-Steuerung im Helper, ScoreIn-Webseiten, Tokens, die LED-Wand (Novastar: Zahl der Presets und das laufende) und das Stream-Deck-Dock (ESP, aus „Weitere erlaubte Geräte“) jeweils ✓ oder ✗ mit Grund, dazu die IP des Tablets.
- **Helper-Skript für den PC:** Schrittweite, weitere erlaubte Geräte, „Alle Geräte im Netz erlauben“, **Skript speichern …** / **Skript teilen …** (Skript mit Schlüssel und Tablet-IP schon eingetragen).
- **App-Update** (siehe unten) und **Info & Lizenzen** (Kapitel 15).
- **Speichern** übernimmt alles sofort.

**ESP und Tablet gleichzeitig nutzen:** Am PC läuft nur **ein** Helper. Dann in der App denselben **Schlüssel** wie im Webinterface des ESP eintragen, bei „Weitere erlaubte Geräte“ die **IP des ESP** angeben und das Skript aus der App verwenden. Hat das Tablet keine feste IP: „Alle Geräte im Netz erlauben“ wählen (dann schützt nur der Schlüssel).

#### Widget für den Startbildschirm

Lange auf eine freie Stelle des Startbildschirms drücken → **Widgets** → „ScoreIn Helper“ → **ScoreIn-PC Lautstärke & Spiel**.

- Oben PC-Adresse und Uhrzeit der letzten Abfrage, rechts die Lautstärke in % (**antippen = aktualisieren**; Titel antippen = App öffnen).
- Tasten **Mute · – · + · 100 %** und darunter **2×15 · 2×20 · 2×25 · 2×30**.
- **Spielstart im Widget = zweimal tippen:** erstes Tippen färbt die Taste orange („nochmal tippen“), innerhalb von 5 Sekunden nochmal tippen startet (ab 4.2 – in 4.0/4.1 kam das zweite Tippen nicht an). Abschaltbar in den Einstellungen.
- Niedrig gezogen zeigt das Widget nur die Lautstärke.

#### App-Update

Die App schaut beim Öffnen (höchstens alle 6 Stunden) im GitHub-Projekt [JohnWayne007/ESP32-S3-Stream-Deck-Control](https://github.com/JohnWayne007/ESP32-S3-Stream-Deck-Control) nach einer neueren Version (`downloads/android-app.json`). Gibt es eine, erscheint unter der Navigation ein **orangefarbener Balken** → antippen: Die App lädt die APK, prüft die Prüfsumme und öffnet die Android-Installation (beim ersten Mal „Apps aus dieser Quelle installieren“ erlauben, dann **Aktualisieren**). Die Einstellungen bleiben erhalten.

**Privates GitHub-Repository:** Die automatische Suche funktioniert nur bei einem öffentlichen Repository. Ist es privat, sucht man von Hand mit einem **GitHub-Zugriffstoken** – ein Passwort nimmt GitHub dafür nicht an:

1. Auf github.com: **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token**. Repository access: nur **ESP32-S3-Stream-Deck-Control**, Permissions: **Contents: Read-only**, kurze Laufzeit (z. B. 7 Tage).
2. In der App: Einstellungen → App-Update → Token ins Feld einfügen → **Jetzt nach Update suchen** → **Installieren**.

Das Token wird **nicht gespeichert**: kein Speichern im Formular, keine Übernahme in den Passwort-Manager, beim Verlassen der App gelöscht, und es geht nur an `api.github.com`.

> **Signatur:** Android installiert ein Update nur, wenn es mit demselben Schlüssel signiert ist wie die installierte App. Alle APKs werden auf dem ScoreIn-PC mit Android Studio gebaut (Schlüssel: `C:\Users\akram\.android\debug.keystore` – **diese Datei sichern**). Baut man die App auf einem anderen PC, muss sie einmal deinstalliert und neu installiert werden.

**Installation von Hand:** Die APK (Kapitel 14 oder GitHub) aufs Tablet kopieren und antippen; Android fragt einmalig, ob die Installation erlaubt werden soll. Die 4.9 ersetzt eine installierte ältere Version, die Einstellungen bleiben erhalten.

**App selbst bauen** (nur bei Änderungen nötig): Quellcode aus Kapitel 14 entpacken, in **Android Studio** mit *File → Open* öffnen, dann *Build → Generate App Bundles or APKs → Generate APKs*. Ergebnis: `app/build/outputs/apk/debug/app-debug.apk`. Java, ohne Zusatzbibliotheken (minSdk 26 = Android 8). **Neue Version veröffentlichen:** in `app/build.gradle` `versionCode` und `versionName` erhöhen, APK bauen, auf GitHub als `downloads/ScoreIn-Helper-X.Y.apk` ablegen und `downloads/android-app.json` (Version, Dateiname, Größe, SHA-256) anpassen.

---

### 10. Firmware-Update über WLAN

1. Neue Version bauen: `idf.py build` (Versionsnummer in der obersten `CMakeLists.txt`  
   bei `PROJECT_VER` hochzählen).
2. Webinterface → **Firmware-Update** → Datei `build\streamdeck_usbip.bin` (oder die fertige `streamdeck-dock-firmware-3.0.0.bin` aus Kapitel 14) wählen  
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
| Tasten 9–13 grau „PC-Helper fehlt“             | Helper (Programm oder Skript) läuft nicht, Firewall nicht freigegeben, falscher Schlüssel/Port oder ESP-IP hat sich geändert → Skript neu herunterladen                                   |
| Tasten 25–28 rot „Helper 2.0 nötig“            | am PC läuft das PowerShell-Skript oder der Helper 1.x → `streamdeck-helper.exe` 2.0 installieren (Kapitel 8a)                                                                         |
| Tasten 25–28 rot „Spiel fehlt“                 | in ScoreIn gibt es kein offenes (nicht beendetes) Handballspiel „Heim gegen Gast“ → Spiel anlegen oder im Helper unter *Einstellungen → ScoreIn-Spiel* die Mannschaftsnamen anpassen; die Meldung im Webinterface listet die offenen Spiele |
| Tasten 25–28 rot „ScoreIn fehlt“ / „zu langsam“ | ScoreIn nicht unter `C:\Program Files\ScoreIn Studio` installiert (Pfad in `streamdeck-helper.ini` bei `scorein_path`) bzw. ScoreIn kam nicht in 90 s hoch (Anmelde-/Update-Dialog offen?) |
| Tasten 25–28 grau „PC unbekannt“               | ESP kennt die PC-IP noch nicht → ScoreIn einmal mit dem Dock verbinden (ab 2.10.0 merkt sich der ESP die IP dauerhaft)                                                                    |
| Tasten 17–24 grau „nicht erreichbar“           | ESP nicht im Netz des VX400, Adresse falsch oder Weboberfläche des VX400 (Port 19999) nicht erreichbar → Webinterface → LED-Wand (Kapitel 7.4) |
| Taste 24 rot „✗ Fehler“                        | VX400 hat „Schwarz“ nicht angenommen oder nicht umgeschaltet – Meldung im Webinterface (Kapitel 7.4) |
| Webinterface nicht erreichbar                  | IP im Router nachsehen (Hostname `streamdeck-bridge`); ESP im selben WLAN?                                                                                                                |
| WLAN verloren / falsches Passwort              | ESP öffnet nach ca. 20 s den Setup-Hotspot → neu einrichten                                                                                                                               |
| Update: „Keine OTA-Partition vorhanden“        | einmal per USB flashen (vorher `sdkconfig` löschen)                                                                                                                                       |
| Update: „Keine App-Firmware“                   | falsche Datei – `streamdeck_usbip.bin` verwenden                                                                                                                                          |
| Hotspot-Seite öffnet sich nicht                | <http://192.168.4.1> manuell aufrufen; mobile Daten am Handy kurz ausschalten                                                                                                             |
| Tasten bauen langsam auf                       | Webinterface → Messwerte Bildaufbau ansehen (Kapitel 7.1). Ist „Warten auf ScoreIn“ der größte Teil, bremst der PC; ist „davon USB“ groß, prüfen, ob „Bildübertragung“ auf Bulk-OUT steht |
| LED-Wand: „nicht erreichbar“ | Tablet nicht im Hallen-Netz des Novastar, Adresse/IP in den Einstellungen falsch oder Weboberfläche (Port 19999) nicht erreichbar → Einstellungen → LED-Wand, dann **Verbindungen prüfen** |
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
| `streamdeck-dock-firmware-2.12.0.bin` | **fertige Firmware 2.12.0** zum direkten Aufspielen über das Webinterface → **Firmware-Update** (Kapitel 10) – Bauen ist dafür nicht nötig. Gebaut am 17.12.2026, SHA-256 `b6a9617d…43430463`. Nur für das Update über WLAN; für das allererste Flashen per USB das Projekt selbst bauen (Kapitel 3). |
| `streamdeck-dock-firmware-2.12.0-source.zip` | kompletter Quellcode der ESP32-Firmware 2.12.0 (ESP-IDF-Projekt). Bauen und flashen: Kapitel 3, Update über WLAN: Kapitel 10. Enthält auch die Vorlage des Helper-Skripts (`main/streamdeck-helper.ps1`). |
| `streamdeck-helper-3.0.0.zip` | **Windows-Programm** `streamdeck-helper.exe` 3.0.0 (Kapitel 8a): PC-Lautstärke, bevorzugtes Ausgabegerät, ScoreIn beenden / mit Spiel starten (Fernsteuer-Port oder Studio-API). Enthält die .exe und eine kurze Anleitung; vor dem Start entpacken. |
| `streamdeck-helper-win-2.0-source.zip` | Quellcode des Windows-Programms (Go, ohne Zusatzpakete; Bauanleitung und Tests in der README) |
| `ScoreIn-Helper-7.0.apk` | fertige **Android-App** „ScoreIn Helper“ 4.9 (Widget ab 6.3: Bild der Hallenanzeige, öffnet die App; Navigation oben: Lautstärke mit Presets der LED-Wand · Spiel einstellen · ScoreIn Fernbedienung · Spielsteuerung · NuLiga Import · Einstellungen, Vollbild, Widget, Update von GitHub) zum Installieren auf Tablet oder Handy (Kapitel 9) |
| `scorein-helper-app-4.9-source.zip` | Quellcode der Android-App 4.9 (Android-Studio-Projekt, Java, MIT-Lizenz) |
| `ScoreIn-nuLiga-1.9.zip` | **nuLiga-Import** 1.9 für den ScoreIn-PC (`ScoreIn-nuLiga.exe` und `LIESMICH.txt`, Kapitel 15). Entpacken und starten. |

[⬇ streamdeck-dock-firmware-2.12.0.bin](../downloads/streamdeck-dock-firmware-2.12.0.bin)

[📁 Quellcode Firmware: firmware/](../firmware/)

[⬇ streamdeck-helper-3.0.0.zip](../downloads/streamdeck-helper-3.0.0.zip)

[📁 Quellcode Windows-Helper: windows-helper/](../windows-helper/)

[⬇ ScoreIn-Helper-7.0.apk](../downloads/ScoreIn-Helper-7.0.apk)

[📁 Quellcode Android-App: android-app/](../android-app/)

[⬇ ScoreIn-nuLiga-1.9.zip](../downloads/ScoreIn-nuLiga-1.9.zip)

**Was passt zusammen (Release 3.0):** Firmware 3.0.0 + Windows-Helper 3.0.0 + App 7.0 (+ nuLiga-Import 1.9). Zuerst den Helper aktualisieren; er arbeitet auch mit älteren App- und Firmware-Ständen. Lautstärke-Tasten und App-Lautstärke gehen auch mit älteren Ständen und mit dem PowerShell-Skript; die Spielstart-Tasten (Stream Deck 25–28, Webinterface, App) brauchen den Helper 2.0.

**Versionsstand:**

- Firmware 2.8.0: schneller Bildaufbau (Bulk) · 3.0.0: überlappende Übertragung, größerer Empfangspuffer, Messwerte · 2.10.0: Spielstart-Tasten 25–28, Spielstart im Webinterface, PC-IP wird dauerhaft gespeichert · 2.11.0: LED-Wand (Novastar VX400): Presets mit Namen auf den Tasten 17–23, „Schwarz“ auf Taste 24, Bereich im Webinterface · **2.12.0: mehr Rechenleistung – Prozessor 240 MHz statt 160 MHz, Compiler optimiert auf Geschwindigkeit (-O2); Prozessor und Optimierung im Webinterface unter Firmware.**
- Windows-Helper 1.0: Lautstärke, Import vom ESP, bevorzugtes Ausgabegerät · **2.0: ScoreIn beenden / mit Spiel „Heim gegen Gast“ und Spielzeit starten.**
- Tablet-App 1.0: Lautstärke · 2.0: Spielstart-Tasten · 3.0: passt sich jedem Bildschirm an, Startbildschirm-Widget, Update von GitHub · 4.0: ScoreIn-Fernsteuerung und -Deck als Tabs, „Verbindungen prüfen“, Update auch aus privatem GitHub, MIT-Lizenz · 4.1: Navigation oben, Tablet-Größen, Vollbild · 4.2: neuer Name „ScoreIn Helper“, Widget-Spielstart repariert · 4.3: Tab „NuLiga Import“, Rückfrage vor sensiblen Tabs · 4.4: NuLiga Import über Port 8777, volle Adressen, nur Querformat · 4.5: Start auf „Spielsteuerung“ · 4.6: Piktogramm-Symbol (Handballer), Schlüssel sofort verdeckt · 4.7: Presets der LED-Wand (Novastar VX400) auf der Seite „Lautstärke“ · 4.8: Presets mit Namen direkt vom VX400 (über dessen Weboberfläche) · **4.9: Taste „Schwarz“ für die LED-Wand.**
- nuLiga-Import 1.7: Spieler-Auswahl für ScoreIn 2.11, Karten im Standard abgewählt, automatischer Neustart · 1.8: Schiedsrichter-Vorlage entfernt, falsche Meldung „Das Tool antwortet nicht.“ behoben · **1.9: falsche Meldung „Veraltetes Hintergrundprogramm“ behoben, Ereignisprotokoll `ereignisse.txt`.**

**Hinweise:**

- Das Helper-Skript für den PC (PowerShell-Alternative) lädt man am besten direkt aus dem Webinterface des ESP (Kapitel 8b) oder aus der Tablet-App (Kapitel 9) – dann sind Schlüssel und IP schon eingetragen.
- Die Firmware-Datei für das Update über WLAN heißt beim selbst Bauen `build\streamdeck_usbip.bin`. Die fertige `streamdeck-dock-firmware-2.12.0.bin` oben ist genau diese Datei, nur umbenannt – der ESP akzeptiert beide Namen.
- **GitHub:** Alle Quellen und die fertigen Dateien liegen auch im Projekt [JohnWayne007/ESP32-S3-Stream-Deck-Control](https://github.com/JohnWayne007/ESP32-S3-Stream-Deck-Control) (Ordner `downloads/`). Von dort holt sich die App ihre Updates.
- Ältere Dateien (Firmware 2.7/2.9, Helper 1.0, App 1.0–4.5) liegen noch in den Anhängen dieser Seite, werden aber nicht mehr verlinkt.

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
