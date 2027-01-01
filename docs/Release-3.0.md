# Release 3.0 – der PC-Helper ist die zentrale Stelle

**Stand 01.01.2027** · Windows-Helper **3.0.0** · Tablet-App „ScoreIn Helper“ **7.0** · ESP-Firmware **3.0.0** (fertige `.bin`, gebaut mit ESP-IDF 6.1.1) · nuLiga-Import 1.9 (unverändert)

## Was sich grundsätzlich ändert

- **Tablet-App und ESP verbinden sich nur noch mit dem PC-Helper.** Er steuert ScoreIn (Studio-API), die LED-Wand (Novastar VX400) und das Hallen-TV und speichert die gemeinsamen Einstellungen.
- **Einstellungen nur noch im Helper:** eigene Spielzeit „2 × N“ (gemeinsam für App und Stream Deck), ScoreIn-Webseiten (Fernbedienung, Spielsteuerung, NuLiga), Adresse der LED-Wand, Preset beim Start, Hallen-TV. Die App zeigt diese Werte nur an und überträgt ihre bisherigen einmal in den Helper.
- **Spielstart nur noch über die Studio-API** (ScoreIn ab 3.1 mit Add-on). Der Modus „Fernsteuer-Port“ ist entfernt.

## Windows-Helper 3.0.0

- Ablauf beim Spielstart: ScoreIn prüfen → Studio-API → **laufende Spieluhr anhalten** → Spielzeit → Spiel öffnen → zurücksetzen → Black-Out aus → LED-Wand hell → **Preset beim Start** → Hotkey; Ergebnis je Schritt (`/scorein/status`: `plan`, `stage`, `results`, `gameHalf`, `clockRunning`).
- LED-Wand: `/nova/status`, `/nova/preset`, `/nova/black`; **automatisch schwarz**, wenn einstellbar lange (1–240 Min.) kein Tablet/ESP verbunden ist; Untermenü „LED-Wand“ am Symbol.
- Einstellungen für App und ESP: `/config`, `/config/set`.
- Hallen-TV: alle Schaltflächen der Service-Seite, Sprecher an/aus mit Zustand.
- Einstellungsfenster neu (zwei Spalten mit Teiler, ScoreIn-Webseiten mit Token im Klartext); Menü ohne Lautstärke/ScoreIn, ohne Importe.

## Tablet-App 7.0

- Seiten „Bild & Ton“ (Lautstärke, LED-Wand, Hallen-TV) und „Spiel einstellen“ (sechs Tasten, aktuelle Spielzeit grün umrandet, Status mit Haken je Schritt, **Sicherheitsabfrage bei laufender Spieluhr**, **Drehrad** für die eigene Spielzeit 2 × N), alles ohne Scrollen.
- Alles über den Helper; Einstellungen zeigen die Werte aus dem Helper. Abschnitt „Helper-Skript“ entfernt.
- **Widget:** Bild der Hallenanzeige, ein Tippen öffnet die App.

## ESP-Firmware 3.0.0

- LED-Wand (Tasten 17–24) und eigene Spielzeit über den Helper; Hallen-TV-Seite (Taste 16), Ziffernblock für 2 × N.
- Weboberfläche ohne PowerShell-Skript-Download.

## Kompatibilität

- Helper 3.0 arbeitet auch mit älteren Apps (5.x) und Firmware (2.12/2.14): Lautstärke, Spielstart, Hallen-TV.
- App 7.0 und Firmware 3.0 brauchen für LED-Wand und gemeinsame Einstellungen Helper ≥ 2.7 – also **zuerst den Helper aktualisieren**.
