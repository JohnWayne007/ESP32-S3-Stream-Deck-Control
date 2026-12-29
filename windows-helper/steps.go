// Spielstart Schritt für Schritt (Fenster „Spielstart – Einzelschritte“): jeder Schritt des
// API-Spielstarts einzeln auslösbar, mit ausführlicher Rückmeldung – zum Ausprobieren und für die
// Fehlersuche. Plattformunabhängig, damit testbar.
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

type Step struct {
	Name string
	Desc string // was der Schritt tut: Aktion, Adresse, Befehl
	Run  func(half int) (string, error)
}

type Stepper struct {
	H     ScoreInHost
	C     Config
	LED   func(addr string, trace func(string)) (bool, error)
	Trace func(line string) // Anfragen, Antworten, Befehle an ScoreIn
}

func (s *Stepper) tr(f string, a ...any) {
	if s.Trace != nil {
		s.Trace(fmt.Sprintf(f, a...))
	}
}

func (s *Stepper) api() (*StudioAPI, error) {
	if strings.TrimSpace(s.C.APIKey) == "" {
		return nil, errors.New("kein API-Schlüssel eingetragen (Einstellungen → ScoreIn-Steuerung)")
	}
	a := NewStudioAPI(s.C.APIURL, s.C.APIKey)
	a.Trace = s.Trace
	return a, nil
}

func (s *Stepper) needGame() error {
	if s.C.GameID == "" {
		return errors.New("kein Spiel ausgewählt (Einstellungen → ScoreIn-Steuerung)")
	}
	return nil
}

func yesNo(b bool) string {
	if b {
		return "ja"
	}
	return "nein"
}

func (s *Stepper) Steps() []Step {
	base := strings.TrimSuffix(NewStudioAPI(s.C.APIURL, "").Base, "/") + "/api/v1"
	id := s.C.GameID
	if id == "" {
		id = "<Spiel-ID>"
	}
	cdp := fmt.Sprintf("Fernsteuer-Port 127.0.0.1:%d (Chrome DevTools Protocol, Runtime.evaluate im ScoreIn-Hauptfenster)", s.C.CDPPort)
	return []Step{
		{"1  Studio-API prüfen", "Studio-API: GET " + base + "/status – Version, Rechte des Schlüssels, offenes Spiel (activeGameId).", s.status},
		{"2  Fernsteuer-Port prüfen", fmt.Sprintf("HTTP GET http://127.0.0.1:%d/json/version – läuft ScoreIn mit --remote-debugging-port?", s.C.CDPPort), s.cdp},
		{"3  ScoreIn mit Fernsteuer-Port (neu) starten", fmt.Sprintf("Läuft ScoreIn ohne Port: beenden (wie X, nach 8 s hart), dann „ScoreIn Studio.exe --remote-debugging-port=%d“ starten und warten, bis studioDb bereit ist (max. 90 s).", s.C.CDPPort), s.startCDP},
		{"4  Spiel lesen", "Studio-API: GET " + base + "/games/" + id + " – Status, Spielzeit (effectiveRules.halfMinutes), isOpen.", s.readGame},
		{"5  Aktuelle ScoreIn-Seite anzeigen", cdp + ": document.title und location.href – zeigt, welches ScoreIn-Fenster ferngesteuert wird und auf welcher Seite es steht (Ausgabe- und Tablet-Fenster werden nie verwendet).", s.page},
		{"6  Spielsteuerung verlassen", cdp + ": location.hash = '#/' (Startseite), dann GET " + base + "/games/" + id + " bis isOpen = false (max. 10 s).", s.leave},
		{"7  Spielzeit setzen", "Studio-API: PATCH " + base + "/games/" + id + " mit {\"rules\":{…bisherige…, \"halfMinutes\":\"<Minuten>\"}}, danach GET zur Kontrolle. Geht nur bei geschlossener Spielsteuerung.", s.setHalf},
		{"8  Spiel öffnen", cdp + ": location.hash = '#/spiele/" + id + "' (wie Knopf „Spiel streamen“), danach location.hash lesen.", s.open},
		{"9  Prüfen: ist das Spiel offen?", "Studio-API: GET " + base + "/status – activeGameId muss die Spiel-ID sein.", s.checkOpen},
		{"10  Black-Out der ScoreIn-Ausgaben aus", cdp + ": studioApi.output.visual.listStates(), bei blackout = true setBlackout(outputId, false).", s.blackout},
		{"11  LED-Wand: Schwarz aus", "Novastar VX400 (" + s.C.NovaURL + "): GET /unico/v1/node/open-detail (Schlüssel), GET /unico/v1/preset und /unico/v1/screen/list-detail; ist ein Bildschirm der LED-Wand schwarz: POST /unico/v1/ucenter/screen/ftb (sonst PUT /unico/v1/screen/ftb) mit ftb.enable = 0.", s.led},
		{"12  Hotkey auslösen", "Studio-API: POST " + base + "/live/hotkeys/" + map[bool]string{true: s.C.HotkeyID, false: "<Hotkey-ID>"}[s.C.HotkeyID != ""] + "/trigger – Hotkey „" + s.C.HotkeyName + "“ wie ein Knopfdruck (Recht control).", s.hotkey},
	}
}

func (s *Stepper) status(int) (string, error) {
	api, err := s.api()
	if err != nil {
		return "", err
	}
	st, err := api.Status()
	if err != nil {
		return "", err
	}
	open := st.Active()
	if open == "" {
		open = "keins"
	} else if open == s.C.GameID {
		open += " (das gewählte Spiel)"
	}
	return fmt.Sprintf("erreichbar (%s) – ScoreIn %s, API %s, Rechte: %s, offenes Spiel: %s",
		api.Base, st.StudioVersion, st.APIVersion, strings.Join(st.Rights, ", "), open), nil
}

func (s *Stepper) cdp(int) (string, error) {
	s.tr("→ GET http://127.0.0.1:%d/json/version", s.C.CDPPort)
	if s.H.CDPAvailable() {
		return fmt.Sprintf("erreichbar (127.0.0.1:%d) – das Spiel lässt sich öffnen, kein Neustart nötig", s.C.CDPPort), nil
	}
	if s.H.Running() {
		return "", errors.New("ScoreIn läuft, aber ohne Fernsteuer-Port – Schritt 3 startet es einmal neu")
	}
	return "", errors.New("ScoreIn läuft nicht – Schritt 3 startet es mit Fernsteuer-Port")
}

func (s *Stepper) startCDP(int) (string, error) {
	if s.H.CDPAvailable() {
		return "läuft schon mit Fernsteuer-Port – nichts zu tun", nil
	}
	was := s.H.Running()
	if err := s.H.StartFresh(); err != nil {
		return "", err
	}
	if err := s.H.WaitReady(90 * time.Second); err != nil {
		return "", err
	}
	if was {
		return "ScoreIn wurde beendet und mit Fernsteuer-Port neu gestartet – bereit", nil
	}
	return "ScoreIn mit Fernsteuer-Port gestartet – bereit", nil
}

func (s *Stepper) readGame(int) (string, error) {
	api, err := s.api()
	if err != nil {
		return "", err
	}
	if err := s.needGame(); err != nil {
		return "", err
	}
	g, err := api.Game(s.C.GameID)
	if err != nil {
		return "", err
	}
	rules, _ := json.Marshal(g.Rules)
	return fmt.Sprintf("„%s“ (ID %s): Status %s, Spielzeit 2 × %s Min., in der Spielsteuerung offen: %s, eigene Regeln %s, Anpfiff %s",
		s.C.GameText(), g.ID, g.Status, g.HalfMinutes(), yesNo(g.IsOpen), rules, g.ScheduledAt), nil
}

func (s *Stepper) evalString(js string) (string, error) {
	if !s.H.CDPAvailable() {
		return "", errors.New("Fernsteuer-Port nicht erreichbar (Schritt 3)")
	}
	s.tr("→ CDP Runtime.evaluate: %s", clip(strings.Join(strings.Fields(js), " "), 300))
	raw, err := s.H.Eval(js, 10*time.Second)
	if err != nil {
		s.tr("← Fehler: %v", err)
		return "", err
	}
	s.tr("← %s", clip(string(raw), 400))
	return string(raw), nil
}

func (s *Stepper) page(int) (string, error) {
	v, err := s.evalString(`document.title + ' – ' + location.href`)
	if err != nil {
		return "", err
	}
	return "ScoreIn zeigt " + strings.Trim(v, `"`), nil
}

func (s *Stepper) leave(int) (string, error) {
	v, err := s.evalString(LeaveGameScript)
	if err != nil {
		return "", err
	}
	if v != "true" {
		return "war nicht in der Spielsteuerung – nichts zu tun", nil
	}
	api, err := s.api()
	if err != nil || s.C.GameID == "" {
		return "zur Startseite von ScoreIn gewechselt", nil
	}
	for i := 0; i < 20; i++ {
		s.H.Sleep(500 * time.Millisecond)
		if g, e := api.Game(s.C.GameID); e == nil && !g.IsOpen {
			return fmt.Sprintf("zur Startseite gewechselt – ScoreIn meldet das Spiel nach %.1f s als geschlossen", float64(i+1)/2), nil
		}
	}
	return "", errors.New("zur Startseite gewechselt, aber ScoreIn meldet das Spiel nach 10 s noch als offen")
}

func (s *Stepper) setHalf(half int) (string, error) {
	api, err := s.api()
	if err != nil {
		return "", err
	}
	if err := s.needGame(); err != nil {
		return "", err
	}
	g, err := api.Game(s.C.GameID)
	if err != nil {
		return "", err
	}
	if g.IsOpen {
		return "", errors.New("das Spiel ist in der Spielsteuerung offen – erst Schritt 6 (die API ändert kein offenes Spiel)")
	}
	before := g.HalfMinutes()
	if _, err := api.SetHalfMinutes(g, half); err != nil {
		return "", err
	}
	g2, err := api.Game(s.C.GameID)
	if err != nil {
		return "", err
	}
	if g2.HalfMinutes() != fmt.Sprint(half) {
		return "", fmt.Errorf("gesetzt, aber ScoreIn meldet weiter 2 × %s Min.", g2.HalfMinutes())
	}
	return fmt.Sprintf("Spielzeit 2 × %s → 2 × %s Min.", before, g2.HalfMinutes()), nil
}

func (s *Stepper) open(int) (string, error) {
	if err := s.needGame(); err != nil {
		return "", err
	}
	if _, err := s.evalString(OpenGameScript(s.C.GameID)); err != nil {
		return "", err
	}
	s.H.Sleep(800 * time.Millisecond)
	v, _ := s.evalString(`location.hash`)
	return "ScoreIn zeigt jetzt " + strings.Trim(v, `"`), nil
}

func (s *Stepper) checkOpen(int) (string, error) {
	api, err := s.api()
	if err != nil {
		return "", err
	}
	st, err := api.Status()
	if err != nil {
		return "", err
	}
	switch st.Active() {
	case s.C.GameID:
		return "ja – das gewählte Spiel ist in der Spielsteuerung offen", nil
	case "":
		return "", errors.New("nein – kein Spiel offen")
	default:
		return "", fmt.Errorf("nein – offen ist ein anderes Spiel (%s)", st.Active())
	}
}

func (s *Stepper) blackout(int) (string, error) {
	v, err := s.evalString(BlackoutOffScript)
	if err != nil {
		return "", err
	}
	var r BlackoutResult
	json.Unmarshal([]byte(v), &r)
	if !r.OK {
		return "", errors.New("diese ScoreIn-Version bietet das nicht an")
	}
	if r.Cleared == 0 {
		return fmt.Sprintf("kein Black-Out an (%d Ausgaben geprüft)", r.Total), nil
	}
	return fmt.Sprintf("Black-Out bei %d von %d Ausgaben ausgeschaltet", r.Cleared, r.Total), nil
}

func (s *Stepper) led(int) (string, error) {
	if s.LED == nil {
		return "", errors.New("nicht verfügbar")
	}
	if strings.TrimSpace(s.C.NovaURL) == "" {
		return "", errors.New("keine Adresse des VX400 eingestellt")
	}
	changed, err := s.LED(s.C.NovaURL, s.Trace)
	if err != nil {
		return "", err
	}
	if changed {
		return "LED-Wand war schwarz – jetzt wieder hell", nil
	}
	return "LED-Wand war schon hell – nichts zu tun", nil
}

func (s *Stepper) hotkey(int) (string, error) {
	api, err := s.api()
	if err != nil {
		return "", err
	}
	if s.C.HotkeyID == "" {
		return "", errors.New("kein Hotkey gewählt (Einstellungen → ScoreIn-Steuerung)")
	}
	if err := api.TriggerHotkey(s.C.HotkeyID); err != nil {
		return "", err
	}
	return "„" + s.C.HotkeyName + "“ ausgelöst (von ScoreIn angenommen)", nil
}

// RunAll: alle nötigen Schritte nacheinander wie beim Spielstart; emit meldet jeden Schritt
func (s *Stepper) RunAll(half int, emit func(st Step, msg string, err error)) {
	steps := s.Steps()
	do := func(i int) bool {
		m, err := steps[i].Run(half)
		emit(steps[i], m, err)
		return err == nil
	}
	if !do(0) {
		return
	}
	if !do(1) && !do(2) {
		return
	}
	if !do(3) {
		return
	}
	api, _ := s.api()
	g, err := api.Game(s.C.GameID)
	if err != nil {
		return
	}
	if g.HalfMinutes() != fmt.Sprint(half) {
		if g.IsOpen && !do(5) {
			return
		}
		if !do(6) {
			do(7) // Spiel trotzdem wieder öffnen
			return
		}
	}
	do(7)
	s.H.Sleep(time.Second)
	do(8)
	if s.C.ClearBlackout {
		do(9)
	}
	if s.C.LedUnblack && strings.TrimSpace(s.C.NovaURL) != "" {
		do(10)
	}
	if s.C.HotkeyID != "" {
		s.H.Sleep(1500 * time.Millisecond)
		do(11)
	}
}
