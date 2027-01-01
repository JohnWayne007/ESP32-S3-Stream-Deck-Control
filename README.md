# ESP32-S3 Stream Deck Control

Ein **Elgato Stream Deck** per **WLAN** betreiben: Ein ESP32-S3 wird zwischen Stream Deck und Netzwerk
gesteckt und gibt sich als offizielles **Elgato „Stream Deck Network Dock“** aus. Programme wie
**ScoreIn Studio** finden das Dock automatisch und steuern das Stream Deck so, als wäre es direkt am PC
angeschlossen – auch wenn der PC weit weg steht (z. B. Videowand-PC und Kampfgericht in der Sporthalle).

```
[Stream Deck XL] --USB--> [ESP32-S3]  ~~~ WLAN ~~~  [PC mit ScoreIn Studio]
                                                      └─ Stream-Deck-Helper (Lautstärke, Ausgabegerät)
                                       [Android-Tablet] ─┘ (optional: Lautstärke-App)
```

![Montage und Anschluss des ESP32](docs/images/ESP32-Montage-und-Anschluss.png)

## Bestandteile

| Ordner | Was | Technik |
|---|---|---|
| [`firmware/`](firmware/) | **ESP32-S3-Firmware** „Stream Deck Network Dock“ (Version 3.0.0, Quellen; fertige `.bin` derzeit 2.12.0) | ESP-IDF 6.1, C |
| [`windows-helper/`](windows-helper/) | **Stream-Deck-Helper für Windows** (`streamdeck-helper.exe`, Version 3.0.0) – zentrale Stelle für App und ESP: PC-Lautstärke, Ausgabegerät, ScoreIn-Spielstart über die Studio-API, LED-Wand (Novastar), Hallen-TV, gemeinsame Einstellungen | Go, nur Standardbibliothek |
| [`android-app/`](android-app/) | **Tablet-App „ScoreIn Helper“** (Version 7.0) – Tabs: Bild & Ton (mit Presets der LED-Wand), Spiel einstellen, ScoreIn Fernbedienung, Spielsteuerung, NuLiga Import, Einstellungen; Widget; Update von GitHub | Java, Android 8+ |
| [`docs/Release-3.0.md`](docs/Release-3.0.md) | **Release 3.0** – was neu ist, was zusammenpasst | |
| [`docs/Handbuch.md`](docs/Handbuch.md) | **Handbuch** mit Screenshots: Einrichtung, Bedienung, Webinterface, Fehlersuche | |

Fertige Dateien zum direkten Herunterladen liegen in [`downloads/`](downloads/):

| Datei | Inhalt |
|---|---|
| [`streamdeck-dock-firmware-3.0.0.bin`](downloads/streamdeck-dock-firmware-3.0.0.bin) | Firmware 3.0.0 für das Update über WLAN (Webinterface → Firmware-Update) |
| [`streamdeck-dock-firmware-3.0.0-quellen.zip`](downloads/streamdeck-dock-firmware-3.0.0-quellen.zip) | Quellcode der Firmware 3.0.0 (ESP-IDF-Projekt) |
| [`streamdeck-helper-3.0.0.zip`](downloads/streamdeck-helper-3.0.0.zip) | Windows-Programm `streamdeck-helper.exe` 3.0.0 – entpacken und starten |
| [`ScoreIn-Helper-7.0.apk`](downloads/ScoreIn-Helper-7.0.apk) | Android-App „ScoreIn Helper“ 7.0 (Android 8+) |
| [`ScoreIn-nuLiga-1.9.zip`](downloads/ScoreIn-nuLiga-1.9.zip) | nuLiga-Import 1.9 für den ScoreIn-PC – legt Spiele aus nuLiga direkt in ScoreIn an; Webseite auf Port 8777 (Handbuch Kapitel 15). Eigenes Programm, nicht Teil der MIT-Quellen |
| [`android-app.json`](downloads/android-app.json) | Versionsangabe, nach der die App selbst nach Updates sucht |
| [`SHA256SUMS.txt`](downloads/SHA256SUMS.txt) | Prüfsummen |

Für das allererste Flashen per USB die Firmware selbst bauen (unten); die `.bin` ist für Updates über WLAN.
`streamdeck-helper.exe` ist nicht signiert – beim ersten Start „Weitere Informationen“ → „Trotzdem ausführen“.

## Funktionen

**Firmware (ESP32-S3)**
- Emuliert das Elgato Network Dock (CORA-Protokoll, TCP 5343/5344, mDNS `_elg._tcp`) – am PC wird nichts installiert
- Statusanzeige auf dem Stream Deck (WLAN, ScoreIn gefunden, Dock-IP, Signal), Übergabe an ScoreIn per Taste 8
- Taste 32 fünf Sekunden halten = zurück zur Statusanzeige (abschaltbar)
- Lautstärke-Tasten 9–13 für den ScoreIn-PC (Mute, leiser, Anzeige in %, lauter, 100 %)
- Tasten 25–28: ScoreIn mit Spiel „Heim gegen Gast“ und 2 × 15/20/25/30 Min. starten (über `streamdeck-helper.exe` 2.0)
- Schneller Bildaufbau: Bulk-OUT statt Interrupt, bis zu 3 überlappende USB-Pakete (~800 KB/s), Messwerte im Webinterface
- Webinterface: WLAN (bis zu 8 Netze, Setup-Hotspot), Firmware-Update über WLAN mit Rückfallschutz,
  Sicherung/Wiederherstellung aller Einstellungen, Download des Helper-Skripts
- Getestet mit **Stream Deck XL**; Statusanzeige auch für MK.2 / Original V2

**Windows-Helper (`streamdeck-helper.exe`)**
- Symbol neben der Uhr, keine Installation, kein PowerShell/.NET nötig
- Holt Schlüssel und Port selbst aus dem Webinterface des ESP (oder Import aus Skript-Datei)
- Bevorzugtes Ausgabegerät: stellt jemand in Windows um, schaltet der Helper zurück
- ScoreIn steuern: beenden, fernsteuerbar starten, mit Spiel und Spielzeit starten (Spielzeit wird in der ScoreIn-Datenbank gesetzt)
- Autostart, Firewall-Freigabe, Protokoll; alternativ gibt es weiterhin das PowerShell-Skript (`firmware/main/streamdeck-helper.ps1`)

**Android-App**
- Große Tasten Mute · – · + · 100 %, Schieberegler, automatische Suche des PCs im WLAN
- Spielstart 2 × 15/20/25/30 Min. wie am Stream Deck
- Tabs „Spiel“ und „Deck“: zeigen die Fernsteuerung und das Deck, die ScoreIn Studio selbst als Webseite bereitstellt (Tokens nur in der App, Link per „Teilen“ übernehmen)
- Passt sich jedem Bildschirm an (Tablet quer: zwei Spalten), Startbildschirm-Widget
- Sucht selbst auf GitHub nach neuen Versionen (`downloads/android-app.json`) und installiert sie nach Rückfrage; bei privatem Repository mit einem GitHub-Token, das nicht gespeichert wird

## Schnellstart

1. **Hardware:** ESP32-S3-Board mit zwei USB-C-Buchsen (z. B. ESP32-S3-DevKit, 16 MB Flash); Stream Deck an die
   OTG-Buchse, 5-V-Versorgung beachten (siehe [Handbuch, Kapitel 2](docs/Handbuch.md)).
2. **Firmware flashen** (einmalig per USB, danach Updates über WLAN):
   ```bat
   cd firmware
   idf.py set-target esp32s3
   idf.py build
   idf.py -p COM5 flash monitor
   ```
   Wurde vorher eine ältere Version gebaut: `sdkconfig` löschen und `idf.py fullclean` ausführen.
3. **WLAN einrichten:** Mit dem Hotspot `StreamDeck-Bridge-XXXX` (Passwort `streamdeck`) verbinden,
   http://192.168.4.1 öffnen, WLAN wählen.
4. **ScoreIn:** Elgato-Software beenden, in ScoreIn das Network Dock verbinden (wird automatisch gefunden),
   am Stream Deck **Taste 8** drücken.
5. **Optional Lautstärke:** `streamdeck-helper.exe` aus [`downloads/`](downloads/) auf dem ScoreIn-PC starten – fertig.

Alle Details: **[Handbuch](docs/Handbuch.md)**.

## Selbst bauen

| Teil | Voraussetzung | Befehl |
|---|---|---|
| Firmware | ESP-IDF 5.3 – 6.x (getestet 6.1) | `cd firmware && idf.py set-target esp32s3 && idf.py build` → `build/streamdeck_usbip.bin` |
| Windows-Helper | Go ≥ 1.22 (Linux oder Windows) | `cd windows-helper && GOOS=windows GOARCH=amd64 go build -trimpath -ldflags "-s -w -H windowsgui" -o streamdeck-helper.exe .` |
| Android-App | Android Studio (AGP 8.10, JDK 21) | `android-app` öffnen → *Build → Generate APKs* |

Tests des Windows-Helpers (laufen auch unter Linux): `cd windows-helper && go test ./...`

## Hinweise

- Kein Passwortschutz für Webinterface und Dock-Ports – in einem eigenen bzw. vertrauenswürdigen WLAN betreiben.
- Der ESP32-S3 kann USB nur mit Full-Speed (12 Mbit/s); den Bildaufbau begrenzt in der Praxis aber ScoreIn
  selbst (Messwerte im Webinterface zeigen das).
- „Elgato“ und „Stream Deck“ sind Marken der Corsair Memory Inc., „ScoreIn“ der jeweiligen Inhaber.
  Dieses Projekt ist nicht mit ihnen verbunden.

## Lizenz

MIT – siehe [`LICENSE`](LICENSE). Fremdbestandteile (DejaVu-Schrift, ESP-IDF, Go) und Markenhinweise: [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md).
