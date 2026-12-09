# Hinweise zu Fremdbestandteilen und Marken

Der eigene Code dieses Projekts steht unter der MIT-Lizenz (Datei `LICENSE`).
Folgende Bestandteile stammen von Dritten und stehen unter deren Lizenzen:

| Bestandteil | Wo | Lizenz |
|---|---|---|
| App-Symbol „volume_up“ aus den **Material Icons** von Google | Android-App (`ic_launcher_foreground.xml`) | Apache License 2.0 – https://www.apache.org/licenses/LICENSE-2.0 |
| Schrift **DejaVu Sans Condensed Bold** (als Bitmap-Glyphen in `main/font_data.c` eingebettet, erzeugt mit `tools/gen_font.py`) | Firmware (Tastenbeschriftung auf dem Stream Deck) | Bitstream Vera / DejaVu Fonts License (frei, Einbetten erlaubt) – https://dejavu-fonts.github.io/License.html |
| **ESP-IDF** (Espressif IoT Development Framework, beim Bauen eingebunden) | Firmware | Apache License 2.0 |
| **Go**-Standardbibliothek (beim Bauen eingebunden) | Windows-Helper | BSD-3-Clause – https://go.dev/LICENSE |

Die Android-App bindet keine weiteren Bibliotheken ein. Die Tabs „Spiel“ und „Deck“ zeigen Webseiten an,
die ScoreIn Studio selbst am PC bereitstellt; das Projekt enthält keinen Code von ScoreIn.

**Marken:** „ScoreIn“ ist eine Marke des jeweiligen Inhabers. „Elgato“ und „Stream Deck“ sind Marken der
Corsair Memory, Inc. Dieses Projekt ist ein privates Vereinsprojekt und steht in keiner Verbindung zu diesen
Firmen. Die Firmware spricht das Netzwerkprotokoll des „Stream Deck Network Dock“ nach, damit ScoreIn Studio
das Stream Deck über WLAN ansteuern kann; sie enthält keinen Code von Elgato/Corsair.
