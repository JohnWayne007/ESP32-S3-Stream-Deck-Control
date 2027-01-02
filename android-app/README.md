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

## ScoreIn mit Spiel starten (ab App-Version 2.0)

Unter den Lautstärke-Tasten: **2 × 15**, **2 × 20**, **2 × 25**, **2 × 30** Min. – wie die Tasten 25–28 am
Stream Deck (Firmware 2.10.0). Ein Tipp schickt den Auftrag an `streamdeck-helper.exe` (ab 2.0) am
ScoreIn-PC: Läuft ScoreIn, wird es beendet und neu gestartet, die Spielzeit des im Helper eingestellten
Spiels (Standard „Heim gegen Gast“) gesetzt und das Spiel geöffnet. Danach am Stream Deck Taste 8 drücken.

Die Taste zeigt den Fortschritt: gelb „startet …“, grün „✓ gestartet“, rot „✗ Fehler“ (Meldung darunter).
Mit dem PowerShell-Skript geht das nicht – dann erscheint der Hinweis auf `streamdeck-helper.exe` 2.0.
Befehle: `GET /scorein/start?min=20&key=…`, Fortschritt `GET /scorein/status?key=…`.

## Neu in 7.1 (02.01.2027)

- LED-Taste mit drei Stufen: **An → Aus (schwarz) → Auto (N Min.) → An**. „Auto“ nur, wenn im PC-Helper „automatisch schwarz“ aktiviert ist; die Minuten aus dem Helper stehen in Klammern. Den Modus führt der Helper (`/nova/mode?set=on|off|auto|next`), „automatisch schwarz“ greift nur im Modus Auto. Braucht den PC-Helper 3.1 (mit älterem Helper bleibt es die Taste „Schwarz“).

## Neu in 7.0 (Release 3.0)

- **LED-Wand automatisch schwarz** (Einstellungen → LED-Wand): Haken und Minuten (1–240) aus dem PC-Helper anzeigen und ändern – gespeichert wird im Helper; darunter die Restzeit. Braucht den Helper 3.0 (Stand 01.01.2027 abends).

- **Drehrad für die eigene Spielzeit:** statt „Minuten wählen …“ ein im Display versenktes Rändelrad (wie die Leuchtweitenregelung im Auto) – nach rechts = mehr, nach links = weniger, 1–99 Min.; die Zahl erscheint nur oben in „2 × N“ (orange umrandet, auch bei 2 × 2 richtig – Build 33). Loslassen speichert im Helper, kurz antippen öffnet die Auswahlliste.

- Major Release: Zusammenfassung von 5.5–6.3, siehe [docs/Release-3.0.md](../docs/Release-3.0.md).

## Neu in 6.3

- Widget: nur noch das Bild der Hallenanzeige mit „Hier geht's zur Hallenanzeige!“ – ein Tippen öffnet die App. Lautstärke und Spielstart gibt es nur noch in der App (damit nichts versehentlich auf dem Startbildschirm ausgelöst wird).

## Neu in 6.2

- ScoreIn-Webseiten mit Token im Klartext (die Tokens sind in ScoreIn ohnehin sichtbar).

## Neu in 6.1

- ScoreIn-Webseiten (Fernbedienung, Spielsteuerung, NuLiga) und Adresse der LED-Wand werden nur noch im PC-Helper eingetragen; die App zeigt sie an (Schlüssel verdeckt). Ein aus ScoreIn geteilter Link wird in den Helper übernommen.
- Abschnitt „Helper-Skript für den PC“ entfernt (ersetzt durch `streamdeck-helper.exe`).

## Neu in 6.0 – alles über den PC-Helper (ab 2.7)

- **LED-Wand:** Presets und „Schwarz“ laufen über den Helper; die App spricht den VX400 nicht mehr selbst an.
- **Einstellungen im Helper:** eigene Spielzeit (gemeinsam mit dem Stream Deck), Schlüssel der ScoreIn-Webseiten, NuLiga-Adresse und Adresse der LED-Wand werden im Helper gespeichert; die Einstellungsseite liest und schreibt sie dort. Bisherige Werte der App werden beim ersten Kontakt einmal übertragen. Auf dem Tablet bleiben nur Verbindung zum Helper, Anzeige und Update.
- **Sicherheitsabfrage:** Läuft in ScoreIn die Spieluhr, fragt „Spiel einstellen“ vor dem Start nach.
- Neuer Schritt im Status: „LED-Preset“ (Preset beim Start, im Helper einstellbar).

## Neu in 5.12

- Spiel einstellen passt ohne Scrollen auf den Bildschirm: Die sechs Tasten teilen sich die Höhe, die die Status-Karte übrig lässt; Schritte in fünf Spalten.

## Neu in 5.11

- Spiel einstellen: bei „2 × N“ ist nur die Zahl orange umrandet; sonst hat keine Taste einen Rahmen außer dem hellgrünen für die Spielzeit des eingestellten Spiels.
- Neuer Schritt im Status: „Uhr anhalten“ (Helper ab 2.6 hält eine laufende Spieluhr über die Studio-API an).

## Neu in 5.10

- Spiel einstellen: nur noch die einstellbare Taste „2 × N“ hat einen orangen Rahmen. Die Taste, die der Spielzeit des aktuell eingestellten Spiels entspricht, bekommt einen hellgrünen Rahmen; gibt es diese Zeit nicht als feste Taste, übernimmt „2 × N“ sie. Braucht `streamdeck-helper.exe` ab 2.5.5 (Studio-API).

## Neu in 5.9

- Jeder Schritt, der nicht positiv zurückkommt (Fehler, nicht erreichbar, nicht ausgeführt), ist rot mit ✗.
- Meldung nach dem Start ohne „am Stream Deck Taste 8 drücken“.
- Der Hotkey steht mit dem im Helper gewählten Namen in Klammern da, z. B. „Hotkey (Spielstand)“.

## Neu in 5.8

- Status-Karte: alle Schritte des Spielstarts in vier Spalten (Handy: zwei), abgehakt mit ✓ wenn erledigt, ✗ bei Fehler, – wenn übersprungen, ▶ für den laufenden Schritt. Braucht `streamdeck-helper.exe` ab 2.5.3.

## Neu in 5.7

- Status-Karte unter den Spielzeit-Tasten kompakt (kein Scrollen mehr); die Zeile „PC … verbunden“ steht jetzt klein in der Karte.
- Der Spielname im Titel („ScoreIn mit Spiel „…“ starten“) wird bei jedem Öffnen von „Spiel einstellen“ frisch aus dem Helper geholt.

## Neu in 5.6 (5.5)

- **Spiel einstellen:** sechs gleich große Tasten. Links 2 × 15/20/25/30, rechts mit orangem Rahmen „2 × N“ und „Minuten wählen …“.
- Darunter die Karte **Status am Hallen-PC**: zeigt groß den Schritt, der am PC gerade läuft („▶ Schritt 5 von 8: Spiel wird zurückgesetzt …“), mit Fortschrittsbalken; danach ✓/✗ mit der Meldung des Helpers. Braucht `streamdeck-helper.exe` ab 2.5.2.

## Neu in 5.4

- Bild & Ton: Taste „Sprecher“ so groß wie die Lautstärke-Tasten; Erklärung zum Hallen-TV neu formuliert.
- Spiel einstellen: zwei Reihen mit je drei Tasten; „2 × N“ und „◀ Minuten wählen …“ als Paar in abgestuftem Grün (kein Orange).
- Einstellungen: Hallen-TV ganz oben, alle Bereiche als abgesetzte Karten, nach Thema sortiert.

## Neu in 5.3

- Seite „Stream Deck“ wieder entfernt; „Lautstärke“ heißt jetzt **Bild & Ton** mit drei Bereichen (Status + Erklärung):
  Lautstärke Hallen-PC (ohne Schieberegler, Lautstärke in % als 5. Feld), LED-Wand, Hallen-TV (Sprecher ein/aus).
- Spiel einstellen: sechs Tasten (dazu 2 × eigene Minuten und „Eigene Spielzeit festlegen“, 1–99).
- ScoreIn Fernbedienung rechts neben Spielsteuerung, mit Warnhinweis vor dem Öffnen.
- Einstellungen: Bereich „Hallen-TV – Schaltflächen“ mit allen zehn Schaltflächen.

## Neu in 5.2

- Hallen-TV-Seite: die vier Umschalter zeigen AN/AUS bzw. AKTIV/INAKTIV und was ein Druck tut (Hintergrund grün/rot wie bisher).

## Neu in 5.1 – Seite „Stream Deck“

- Neue erste Seite im Look der ESP-Statusanzeige (8 × 4 Kacheln, gleiche Farben und Anordnung): Zustand,
  Lautstärke, Sprecher, Hallen-TV erweitert, LED-Wand-Presets und Schwarz, Spielstart 2 × 15/20/25/30 und eigene Spielzeit.
- Unterseiten „Hallen-TV“ (alle zehn Schaltflächen, folgenreiche mit zweitem Druck) und „Eigene Spielzeit“ (Ziffernblock 1–99).
- „ScoreIn Spielsteuerung“ holt am PC ScoreIn nach vorne und öffnet die Spielsteuerung (`/scorein/focus`, Helper 2.5).

## Neu in 5.0 – Hallen-TV: „Sprecher aus“

- Auf der Seite „Lautstärke“ unten der Bereich **Hallen-TV**: zeigt „Sprecher ist AN“ (grün) bzw. „Sprecher
  ist AUS“ (rot) und hat die Taste **Sprecher aus**. Ist der Sprecher schon aus, ist die Taste rot und gesperrt.
- Die App fragt über den PC-Helper (ab 2.4) – Adresse und Token des Hallen-TV stehen nur dort, nie in der App.
  Befehle: `GET /halltv/status?key=…`, `GET /halltv/sprecher-off?key=…`.
- Einstellungen: Bereich „Hallen-TV“ mit dem Haken zum Ein-/Ausblenden; „Verbindungen prüfen“ zeigt den Zustand.

## Neu in 4.9 – „Schwarz“ für die LED-Wand

- Neben den Preset-Tasten gibt es die Taste **Schwarz**: Sie blendet die LED-Wand ab (FTB, Fade to Black),
  ein zweiter Druck macht sie wieder hell. Solange die Wand schwarz ist, ist die Taste rot und oben steht
  „LED-Wand ist SCHWARZ“ – auch wenn am VX400 selbst oder am Stream Deck geschaltet wurde.
- Geschaltet werden nur die Bildschirme der LED-Wand, die in den Presets vorkommen (nicht der Monitorausgang).
  Nach jedem Druck prüft die App, ob der VX400 wirklich umgeschaltet hat.

## Neu in 4.8 – Presets direkt vom VX400

- Die Seite **Lautstärke** zeigt jetzt genau die Presets, die auf dem VX400 gespeichert sind, mit ihren
  Namen vom Gerät (z. B. „HDMI IN“, „ScoreIN“, „Hallen PC“). Neue, umbenannte oder gelöschte Presets
  erscheinen nach spätestens 5 Sekunden. Das laufende Preset ist orange, oben steht „aktiv: …“.
- Die App spricht den VX400 jetzt über die Schnittstelle seiner Weboberfläche an (Port 19999), wie die
  Weboberfläche selbst. Das Steuerprotokoll über Port 5200 aus 4.7 ist entfernt – der VX400 nimmt es nicht an.
- Der nötige Schlüssel wird aus Seriennummer und Startzeit des Geräts berechnet; nach einem Neustart des
  VX400 holt die App ihn selbst neu. Ein Passwort ist nicht nötig.
- Ist der VX400 nicht erreichbar, bleiben die zuletzt gelesenen Presets grau stehen.
- **Einstellungen → LED-Wand:** nur noch ein/aus und die Adresse. Steuer-Port, Anzahl und Namen der Presets
  sind entfallen.

## Neu in 4.7 – LED-Wand (Novastar VX400)

- Auf der Seite **Lautstärke** gibt es unten den Bereich **LED-Wand (Novastar)**: eine Taste je Preset
  (bis zu 10). Tippen lädt das Preset sofort; das aktive Preset ist orange.
- Die App spricht den Novastar direkt über sein Steuerprotokoll an (TCP-Port 5200, kein PC nötig) und
  fragt alle 5 Sekunden nach, solange die Seite offen ist.
- Anzeige oben rechts: „aktiv: …“ (grün = vom Gerät gelesen), „zuletzt von der App geladen“ oder
  „nicht erreichbar“. Novastar beschreibt das Auslesen des aktiven Presets nicht offiziell. Die App prüft
  deshalb beim ersten Umschalten, ob der gelesene Wert stimmt. Stimmt er nicht, zeigt sie danach das zuletzt
  von der App geladene Preset (Änderungen am Gerät selbst sieht sie dann nicht).
- **Einstellungen → LED-Wand (Novastar VX400):** ein/aus, Adresse (Weboberfläche wie
  `http://10.20.10.76:19999/web/unico/unicos/index.html` oder nur die IP), Steuer-Port (5200), Anzahl der
  Preset-Tasten, Namen der Presets (durch Komma getrennt) und „Novastar-Weboberfläche öffnen“.
- **Verbindungen prüfen** zeigt auch, ob der Novastar antwortet und welches Preset er meldet.

## Neu in 4.6

- Neues App-Symbol im Stil der olympischen Sport-Piktogramme: weißer **Handballer im Sprungwurf** auf Orange
  (selbst gezeichnet).
- Fehler behoben: Der **Schlüssel** in den Einstellungen war trotz Verdeckung sichtbar (ebenso das GitHub-Token-Feld).
  Jetzt sind beide sofort verdeckt; „Anzeigen“ blendet den Schlüssel ein, beim erneuten Öffnen der Einstellungen
  ist er wieder verdeckt.

## Neu in 4.5

- Neues App-Symbol: **Handball** (selbst gezeichnet, ersetzt das Lautsprecher-Symbol; in 4.6 erneuert).
- Beim Öffnen startet die App auf **Spielsteuerung**.
- Einstellungen: Der **Schlüssel** des Helper-Skripts ist verdeckt und wird nur über „Anzeigen“ eingeblendet.
  Der Knopf „Link einfügen“ ist entfernt (Token direkt am Ende der Adresse eintragen oder Link per „Teilen“ übernehmen).

## Neu in 4.4

- **NuLiga Import** zeigt die NuLiga-Import-Seite von ScoreIn: `http://PC-IP:8777/` – automatisch aus der IP des PCs gebaut.
- Einstellungen zeigen die **vollständigen Adressen** statt einzelner Felder für Adresse, Port und Token:
  ScoreIn Fernbedienung (`http://PC-IP:5174/?studioToken=…#/`), Spielsteuerung (`http://PC-IP:5174/#/deck?token=…`),
  NuLiga Import (`http://PC-IP:8777/`). Ist der PC bekannt, werden sie automatisch eingetragen; bei fehlendem Token
  endet die Adresse auf `studioToken=` bzw. `token=` zum Ergänzen. „Verbindungen prüfen“ zeigt ebenfalls volle Adressen.
- Navigation oben: kleinere Schrift, nicht gewählte Tabs als dunkle Tasten mit Rand erkennbar, gewählter Tab orange.
- Die App läuft **nur im Querformat** (dreht zwischen beiden Querlagen, nicht hochkant).
- Seite „Verbinde mit ScoreIn …“: Knöpfe „Erneut versuchen“ und „Einstellungen“ werden nicht mehr abgeschnitten.

## Neu in 4.3

- Neuer Tab **NuLiga Import** (vor „Einstellungen“). Zeigt standardmäßig die ScoreIn-Startseite mit der Spieleliste,
  dort gibt es den nuLiga-Import („Spiel aus einer NuLiga-Staffel oder dem Spielplan eines Vereins importieren“);
  eine eigene Adresse für den Import hat ScoreIn nicht. Die Adresse steht in den Einstellungen und wird automatisch
  eingetragen, sobald der PC bekannt ist (ebenso die Adresse des ScoreIn-PCs). Automatische Werte folgen einer neuen
  PC-Adresse; wer eine andere Seite einträgt (z. B. die nuLiga-Seite der Staffel), behält diese fest.
- **NuLiga Import** und **Einstellungen** öffnen sich erst nach der Rückfrage
  „Achtung! Sensible Einstellungen“ → **OK** / **Abbrechen**.

## Neu in 4.2

- Die App heißt jetzt **ScoreIn Helper** (Name auf dem Startbildschirm). Das interne Paket bleibt gleich, Updates
  und Einstellungen funktionieren weiter.
- Fehler behoben: Im Widget startete das zweite Tippen auf 2×15/20/25/30 kein Spiel, sondern schaltete die Taste
  nur erneut auf „nochmal tippen“. (Das Widget hat nach dem ersten Tippen 5 s gewartet und dabei weitere Klicks
  blockiert.)

## Neu in 4.1

- **Navigation oben** (auch im Querformat): **Lautstärke · Spiel einstellen · ScoreIn Fernbedienung · Spielsteuerung · Einstellungen · Schließen**.
  - *Lautstärke* und *Spiel einstellen* (2 × 15/20/25/30 Min.) sind getrennte Seiten.
  - *ScoreIn Fernbedienung* = ScoreIn-Fernsteuerung (`?studioToken=…`), *Spielsteuerung* = ScoreIn-Deck (`#/deck?token=…`).
  - *Schließen* beendet die App.
- **Größen für Tablets** (z. B. Galaxy Tab): feste, gut lesbare Tasten- und Schriftgrößen statt „alles füllen“,
  Inhalt mittig mit Höchstbreite; auf dem Handy entsprechend kleiner.
- **Vollbild:** Status- und Navigationsleiste von Android sind ausgeblendet; Wischen vom Bildschirmrand zeigt sie
  kurz. Abschaltbar in den Einstellungen („Vollbild“).

## Neu in 4.0 – eine App mit Tabs

| Tab | Inhalt |
|---|---|
| **Lautstärke** (Start) | Lautstärke des ScoreIn-PCs und „ScoreIn mit Spiel starten“ (2 × 15/20/25/30 Min.) wie bisher |
| **Spiel** | ScoreIn-Fernsteuerung – die Webseite `http://PC:5174/?studioToken=…#/`, die ScoreIn Studio selbst bereitstellt |
| **Deck** | ScoreIn-Deck mit den Tasten – `http://PC:5174/#/deck?token=…` |
| **Einstellungen** | PC-Helper, ScoreIn-Webseiten (Adresse, Port, Tokens), **Verbindungen prüfen**, Helper-Skript, App-Update, Info & Lizenzen |

Tablet quer: Tab-Leiste links; hochkant und Handy: Tab-Leiste unten. Die Webseiten bleiben beim Tab-Wechsel
und beim Drehen verbunden. Nach einem Spielstart (ScoreIn wird dabei neu gestartet) laden sich „Spiel“ und
„Deck“ automatisch neu. Ist ScoreIn nicht erreichbar, steht im Tab eine Meldung mit „Erneut versuchen“.

**Tokens eintragen:** Die Adresse des ScoreIn-PCs ist normalerweise dieselbe wie die des PC-Helpers (Feld leer
lassen), Port 5174. Die Tokens bleiben in ScoreIn konstant und werden einmal eingetragen:
- ScoreIn-Link im Browser des Tablets öffnen → **Teilen** → „Stream-Deck Lautstärke“ – oder
- Link kopieren → Einstellungen → **Link einfügen** → Speichern – oder von Hand eintippen.

Die Tokens werden nur in der App auf dem Tablet gespeichert (Android-Sicherung ist abgeschaltet) und gehören
nicht ins Repository.

**Update aus einem privaten GitHub-Repository:** GitHub akzeptiert für Downloads kein Passwort, sondern ein
Zugriffstoken: github.com → Settings → Developer settings → Personal access tokens → **Fine-grained tokens** →
nur das Repository `ESP32-S3-Stream-Deck-Control`, Berechtigung **Contents: Read-only**, kurze Laufzeit.
In der App: Einstellungen → App-Update → Token ins Feld → „Jetzt nach Update suchen“ → „Installieren“.
Das Token wird **nicht gespeichert** (kein Speichern im Formular, keine Autofill-Übernahme, beim Verlassen der App
gelöscht) und nur an `api.github.com` geschickt. Die automatische Suche beim Start funktioniert nur bei einem
öffentlichen Repository.

**Lizenz:** MIT (Datei `LICENSE`), Fremdbestandteile und Marken: `THIRD-PARTY-NOTICES.md` und in der App unter
Einstellungen → Info & Lizenzen.

## Neu in 3.0

### Passt sich jedem Bildschirm an (Tablet hoch/quer, Handy, geteilter Bildschirm)
Höhen werden aufgeteilt statt fest vorgegeben, die Schrift in der Prozentanzeige und auf den Tasten
passt sich der Fläche an (unabhängig von der Schriftgröße in den Android-Einstellungen).
Im Querformat (z.B. Galaxy Tab quer) gibt es zwei Spalten: links Lautstärke, rechts die vier
Spielstart-Tasten als 2 × 2-Feld. Drehen oder Fenstergröße ändern baut die Oberfläche sofort neu auf.
Die Einstellungen sind auf großen Tablets höchstens 760 dp breit und mittig.

### Widget für den Startbildschirm
Lange auf den Startbildschirm drücken → **Widgets** → **ScoreIn-PC Lautstärke & Spiel**.
- Oben: PC-Adresse und Uhrzeit der letzten Abfrage, rechts die Lautstärke (antippen = aktualisieren,
  Titel antippen = App öffnen).
- **Mute · – · + · 100 %** und darunter **2×15 · 2×20 · 2×25 · 2×30** (ScoreIn mit Spiel starten).
- Spielstart braucht im Widget **zweimal Tippen** (erste Berührung: Taste wird orange „nochmal tippen“,
  5 s Zeit) – Schutz davor, ScoreIn aus Versehen neu zu starten. Abschaltbar in den Einstellungen.
- Der Fortschritt (gelb „startet … N s“, grün ✓, rot ✗ mit Meldung) wird im Hintergrund verfolgt.
- Niedrig gezogen (1–2 Reihen) zeigt das Widget nur die Lautstärke-Tasten.
- Das Widget benutzt dieselben Einstellungen wie die App (PC, Port, Schlüssel). Ist die App offen,
  hält sie das Widget aktuell; sonst aktualisiert es sich beim Tippen und alle 30 Minuten.

### Update von GitHub
Die App fragt beim Öffnen (höchstens alle 6 Stunden) die Datei
`downloads/android-app.json` im GitHub-Repository
[JohnWayne007/ESP32-S3-Stream-Deck-Control](https://github.com/JohnWayne007/ESP32-S3-Stream-Deck-Control) ab.
Gibt es eine höhere `versionCode`, erscheint oben ein orangefarbener Balken „Update auf Version … verfügbar“.
Antippen lädt die APK, prüft die SHA-256-Prüfsumme und übergibt sie dem Android-Installer
(beim ersten Mal fragt Android, ob die App Apps installieren darf → erlauben; danach „Aktualisieren“ bestätigen).
In den Einstellungen: **Jetzt nach Update suchen** und das automatische Suchen abschalten.
Es werden nur Dateien aus diesem Repository geladen. **Voraussetzung:** Das Repository muss öffentlich sein – bei einem privaten Repository antwortet GitHub mit „nicht gefunden“, und die App meldet „Update-Suche fehlgeschlagen: auf GitHub nicht gefunden“.

**Wichtig – Signatur:** Android installiert ein Update nur, wenn es mit demselben Schlüssel signiert ist
wie die installierte App. Die APKs werden mit dem Debug-Schlüssel von Android Studio auf dem ScoreIn-PC
gebaut (`%USERPROFILE%\.android\debug.keystore`). Diese Datei sichern! Wird die App auf einem anderen
PC gebaut, muss sie einmal deinstalliert und neu installiert werden.

**Neue Version veröffentlichen:** `versionCode`/`versionName` in `app/build.gradle` erhöhen, APK bauen,
als `downloads/ScoreIn-Helper-X.Y.apk` ins Repository legen und `downloads/android-app.json` anpassen:

```json
{ "versionCode": 3, "versionName": "3.0", "apk": "StreamDeck-Lautstaerke-3.0.apk",
  "size": 66431, "sha256": "…", "notes": "Kurzbeschreibung" }
```
