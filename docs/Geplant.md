# Geplante Änderungen (für das nächste Release)

Stand: 20.12.2026 – vorgemerkt, noch nicht umgesetzt.

## Spielstart ohne ScoreIn-Neustart (Windows-Helper 2.1)

- Läuft ScoreIn schon mit Fernsteuer-Port (`--remote-debugging-port`, Standard 9222): **kein Neustart**,
  nur Spielzeit setzen und Spielseite öffnen (dauert ca. 1 s statt 20–40 s).
- Läuft ScoreIn ohne Port: einmal neu starten wie bisher. Läuft es gar nicht: starten wie bisher.
- Optional: ScoreIn-Verknüpfung (Desktop/Autostart) um `--remote-debugging-port=9222` ergänzen,
  dann ist ein Neustart praktisch nie nötig.
- Vorher am PC testen (ohne Spiel):
  - übernimmt ScoreIn die neue Halbzeitlänge, wenn das Spiel schon offen ist bzw. die Uhr lief?
  - zeigt die Anzeigetafel (LED-Wand) die neue Zeit sofort? Falls nicht: statt Neustart nur die
    ScoreIn-Fenster über den Port neu laden.

## Eingestellte Spielzeit anzeigen

- Helper liest über den Port aus: offenes Spiel und dessen Halbzeitlänge
  (`meta.effectiveRules.halfMinutes`), außerdem die Spielzeit des Spiels „Heim gegen Gast“.
- **Stream Deck (Firmware):** Taste der eingestellten Spielzeit (25–28) markieren, z. B. grün „● aktiv“.
- **Tablet-App:** unter „Spiel einstellen“ „Eingestellt: 2 × 20 Min. (Heim gegen Gast)“, Knopf markiert.
- **Webinterface des ESP:** dieselbe Anzeige im Bereich Spielstart.
- Später möglich: laufende Uhr/Spielstand aus dem Live-Zustand des Spiels (Aufbau erst am laufenden
  ScoreIn ansehen).

Betrifft: Windows-Helper 2.1, ESP-Firmware (nächste Version), Tablet-App (nächste Version), Handbuch/Wiki.
