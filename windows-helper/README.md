# Stream-Deck-Helper für Windows (streamdeck-helper.exe)

Windows-Programm statt des PowerShell-Skripts `streamdeck-helper.ps1`: regelt die
Windows-Lautstärke auf Befehl des ESP32-Stream-Deck-Docks (Tasten 9–13) und der
Tablet-App „Stream-Deck Lautstärke“. Gleiche Befehle, gleicher Port (Standard 8765).

## Bedienung
- Doppelklick auf `streamdeck-helper.exe` – keine Installation, kein PowerShell, kein .NET.
- Symbol neben der Uhr: blau = bereit, rot = stumm, grau = Problem (Port belegt, kein Schlüssel,
  kein Audiogerät). Klick aufs Symbol: Lautstärke, Stumm, leiser/lauter/100 %, Einstellungen,
  „Mit Windows starten“, „Windows-Firewall freigeben …“, Protokoll, Beenden.
- Beim ersten Start fragt das Programm nach Autostart und Firewall-Freigabe (einmal UAC).
- Erneuter Start derselben .exe öffnet die Einstellungen; Start einer anderen Kopie
  (z.B. neue Version) beendet die laufende und übernimmt.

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
