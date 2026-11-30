# Stream-Deck Lautstärke – Android-App (Tablet)

Fernbedienung für die Lautstärke des ScoreIn-PCs. Die App spricht direkt mit dem
PowerShell-Helper (`streamdeck-helper.ps1`) auf dem PC – derselbe Helper, den auch das
Stream-Deck-Dock (ESP32) benutzt.

**Hauptbildschirm:** große Anzeige in %, Schieberegler, Tasten **Mute · – · + · 100 %**.
Statuszeile oben antippen = PC neu suchen.

**Einstellungen:**
- PC-IP leer lassen = **automatisch im WLAN suchen** (die App fragt alle Adressen im
  eigenen Netz auf dem Helper-Port ab), oder fest eintragen
- Port (Standard 8765), Schlüssel (wird beim ersten Start zufällig erzeugt, „Neu“ erzeugt einen neuen)
- Bildschirm anlassen
- **Helper-Skript für den PC**: Schrittweite, weitere erlaubte Geräte (z.B. die IP des ESP),
  „Alle Geräte im Netz erlauben“; **Skript speichern …** (z.B. nach Downloads / Google Drive)
  oder **Skript teilen …** (z.B. per E-Mail). Schlüssel, Port und die IP des Tablets
  sind im Skript schon eingetragen, die Anleitung steht als Kommentar oben im Skript.

## App bauen (einmalig, am PC)

1. [Android Studio](https://developer.android.com/studio) installieren und starten.
2. **File → Open** → diesen Ordner `streamdeck-volume-app` wählen. Android Studio lädt
   beim ersten Öffnen Gradle und das Android-SDK herunter (Internet nötig, ein paar Minuten).
   Fragt es nach einem Upgrade des „Android Gradle Plugin“, kann man das ablehnen oder annehmen.
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
   Fertige Datei: `app/build/outputs/apk/debug/app-debug.apk`

## Auf das Tablet bringen

- **Per USB-Kabel:** Am Tablet unter Einstellungen → Über das Tablet 7× auf „Build-Nummer“
  tippen (Entwickleroptionen), dort „USB-Debugging“ einschalten, Tablet anschließen und in
  Android Studio oben das Tablet wählen und ▶ (Run) drücken – die App wird installiert und gestartet.
- **Oder als Datei:** `app-debug.apk` aufs Tablet kopieren (USB, Google Drive, E-Mail) und
  antippen. Android fragt einmalig, ob die App (z.B. „Dateien“ oder „Drive“) Apps
  installieren darf → erlauben.

## Einrichten

1. App starten → **Einstellungen** → **Skript speichern …** (oder teilen) und die Datei auf den
   ScoreIn-PC bringen, z.B. nach `C:\StreamDeck\streamdeck-helper.ps1`.
2. Am PC der Anleitung oben im Skript folgen (Firewall-Freigabe, Test, Autostart).
3. In der App **PC jetzt suchen** – danach zeigt der Hauptbildschirm die Lautstärke.

### Zusammen mit dem Stream-Deck-Dock (ESP)

Am PC läuft nur **ein** Helper. Soll er Befehle von ESP **und** Tablet annehmen:
- in der App denselben **Schlüssel** eintragen, der im Webinterface des ESP steht,
- bei „Weitere erlaubte Geräte“ die IP des ESP eintragen,
- das Skript aus der App erzeugen und am PC verwenden (es ersetzt das Skript vom ESP).

Hat das Tablet keine feste IP, entweder im Router (FRITZ!Box) eine feste IP vergeben oder
„Alle Geräte im Netz erlauben“ wählen (dann schützt nur der Schlüssel).
