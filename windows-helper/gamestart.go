// Spielstart über die Studio-API („API-Modus“) – plattformunabhängig, damit testbar.
//
// Ablauf:
//  1. ScoreIn muss mit Fernsteuer-Port laufen (nur der kann ein Spiel öffnen). Läuft ScoreIn ohne
//     Port, wird es einmal neu gestartet; läuft es schon mit Port, gibt es keinen Neustart.
//  2. Studio-API: Spiel lesen; stimmt die Halbzeitdauer nicht, wird sie gesetzt. Ist das Spiel gerade
//     in der Spielsteuerung offen, wird diese vorher verlassen (sonst lehnt die API Änderungen ab).
//  3. Spielsteuerung öffnen (Fernsteuer-Port), prüfen über die API (activeGameId).
//  4. Spiel zurücksetzen, Black-Out der ScoreIn-Ausgaben und „Schwarz“ der LED-Wand ausschalten,
//     Hotkey auslösen – jeweils nur, wenn in den Einstellungen angehakt.
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

// ScoreInHost: was der Spielstart vom PC braucht (Windows: Prozesse + CDP, Tests: Attrappe)
type ScoreInHost interface {
	CDPAvailable() bool
	Running() bool
	StartFresh() error               // ScoreIn (neu) mit Fernsteuer-Port starten
	WaitReady(d time.Duration) error // bis ScoreIn bereit ist
	Eval(js string, d time.Duration) (json.RawMessage, error)
	Sleep(d time.Duration)
	Note(msg string) // Zwischenstand (Sprechblase/Protokoll)
	Log(format string, a ...any)
}

// LEDUnblack: „Schwarz“ der LED-Wand aus (nil = nicht verfügbar)
type LEDUnblack func(addr string) (changed bool, err error)

func novaUnblack(addr string) (bool, error) { return novaUnblackTrace(addr, nil) }

// ledPreset lädt beim Spielstart das eingestellte Preset, falls es nicht schon läuft (in Tests ersetzbar).
// changed = es wurde geladen.
var ledPreset = func(addr string, serial int) (name string, changed bool, err error) {
	s := NovaStatus(addr, 0)
	if !s.Reachable {
		return "", false, errors.New(nz(s.Error, "LED-Wand nicht erreichbar"))
	}
	for _, p := range s.Presets {
		if p.Serial == serial {
			if p.Active {
				return p.Name, false, nil
			}
			_, err := NovaApply(addr, serial)
			return p.Name, err == nil, err
		}
	}
	return "", false, fmt.Errorf("Preset %d gibt es am VX400 nicht", serial)
}

func novaUnblackTrace(addr string, trace func(string)) (bool, error) {
	n, err := NewNovastar(addr)
	if err != nil {
		return false, err
	}
	n.Trace = trace
	return n.Unblack()
}

// resetGame: Spiel zurücksetzen (Knopf „Reset“ in der Spielsteuerung); "" = erledigt
func resetGame(h ScoreInHost) string {
	raw, err := h.Eval(ResetGameScript, 20*time.Second)
	if err != nil {
		return "Spiel zurücksetzen: " + err.Error()
	}
	var r ResetResult
	json.Unmarshal(raw, &r)
	h.Log("Spielstart: Zurücksetzen → %s", string(raw))
	switch {
	case r.OK:
		return ""
	case r.Error == "locked":
		return "Spiel nicht zurückgesetzt: die Uhr läuft"
	case r.Error == "no-button":
		return "Spiel nicht zurückgesetzt: Knopf „Reset“ in der Spielsteuerung nicht gefunden"
	default:
		return "Spiel nicht zurückgesetzt: Bestätigung erschien nicht"
	}
}

// afterOpen: Black-Out (ScoreIn, LED-Wand) aus; liefert Zusatztexte für die Meldung
func afterOpen(h ScoreInHost, c Config, led LEDUnblack) []string {
	var extra []string
	if c.ClearBlackout {
		setStage("blackout")
		raw, err := h.Eval(BlackoutOffScript, 10*time.Second)
		var r BlackoutResult
		if err == nil {
			json.Unmarshal(raw, &r)
		}
		switch {
		case err != nil:
			markStep("blackout", "fail")
			extra = append(extra, "Black-Out der Ausgaben nicht prüfbar ("+err.Error()+")")
		case !r.OK:
			markStep("blackout", "fail")
			extra = append(extra, "Black-Out der Ausgaben nicht prüfbar (ScoreIn-Version?)")
		case r.Cleared == 1:
			extra = append(extra, "Black-Out einer Ausgabe ausgeschaltet")
		case r.Cleared > 1:
			extra = append(extra, fmt.Sprintf("Black-Out von %d Ausgaben ausgeschaltet", r.Cleared))
		}
	}
	if c.LedUnblack && strings.TrimSpace(c.NovaURL) != "" && led != nil {
		setStage("led")
		changed, err := led(c.NovaURL)
		switch {
		case err != nil && strings.Contains(err.Error(), "nicht erreichbar"):
			// z. B. zu Hause: VX400 nicht im Netz – Start gilt trotzdem, der Schritt wird rot angezeigt
			markStep("led", "fail")
			extra = append(extra, "LED-Wand nicht erreichbar (nur im Hallennetz)")
		case err != nil:
			markStep("led", "fail")
			extra = append(extra, "LED-Wand: "+err.Error())
		case changed:
			extra = append(extra, "LED-Wand wieder hell (Schwarz aus)")
		}
		if err == nil {
			setLedMode(brightMode(c)) // Taste „Schwarz“: Auto (wenn im Helper aktiviert), sonst An
		}
	}
	if c.StartPreset > 0 && strings.TrimSpace(c.NovaURL) != "" && led != nil {
		setStage("preset")
		name, changed, err := ledPreset(c.NovaURL, c.StartPreset)
		switch {
		case err != nil:
			markStep("preset", "fail")
			if strings.Contains(err.Error(), "nicht erreichbar") {
				extra = append(extra, "LED-Preset nicht geladen: LED-Wand nicht erreichbar")
			} else {
				extra = append(extra, "LED-Preset: "+err.Error())
			}
		case changed:
			extra = append(extra, "LED-Wand: Preset „"+name+"“ geladen")
		}
	}
	return extra
}

func waitAPI(api *StudioAPI, h ScoreInHost, d time.Duration) (APIStatus, error) {
	end := time.Now().Add(d)
	for {
		st, err := api.Status()
		if err == nil || !errors.Is(err, ErrAPIUnreachable) || time.Now().After(end) {
			return st, err
		}
		h.Sleep(time.Second)
	}
}

// RunAPIStart führt den Spielstart im API-Modus aus. ok = Spiel offen und Spielzeit stimmt.
func RunAPIStart(h ScoreInHost, c Config, half int, led LEDUnblack) (msg string, ok bool) {
	if c.GameID == "" {
		return "Kein ScoreIn-Spiel ausgewählt – in den Helper-Einstellungen unter „ScoreIn-Steuerung“ ein Spiel wählen.", false
	}
	if strings.TrimSpace(c.APIKey) == "" {
		return "Kein API-Schlüssel eingetragen – Helper-Einstellungen → „ScoreIn-Steuerung“.", false
	}
	api := NewStudioAPI(c.APIURL, c.APIKey)

	// 1. Fernsteuer-Port (zum Öffnen des Spiels)
	setStage("scorein")
	started := false
	if !h.CDPAvailable() {
		if h.Running() {
			h.Note("ScoreIn läuft ohne Fernsteuer-Port – wird einmal neu gestartet …")
		}
		if err := h.StartFresh(); err != nil {
			return err.Error(), false
		}
		started = true
		if err := h.WaitReady(90 * time.Second); err != nil {
			return err.Error(), false
		}
	}
	setStage("api")
	wait := 3 * time.Second
	if started {
		wait = 60 * time.Second
	}
	st, err := waitAPI(api, h, wait)
	if err != nil {
		return err.Error(), false
	}
	if !st.Has("write") {
		return "Der API-Schlüssel darf keine Daten ändern (Recht „write“ fehlt) – in ScoreIn einen Schlüssel mit „write“ und „control“ anlegen.", false
	}

	// 1b. Läuft in der Spielsteuerung eine Spieluhr, wird sie angehalten
	setStage("clock")
	if msg := stopRunningClock(api, h, st.Has("control")); msg != "" {
		markStep("clock", "fail")
		return msg, false
	}

	// 2. Spiel und Spielzeit
	setStage("half")
	g, err := api.Game(c.GameID)
	var ae *APIError
	if errors.As(err, &ae) && ae.Status == 404 {
		return fmt.Sprintf("Das Spiel „%s“ gibt es in ScoreIn nicht mehr – in den Einstellungen ein anderes wählen.", c.GameText()), false
	}
	if err != nil {
		return "Spiel lesen: " + err.Error(), false
	}
	if g.Status == "finished" {
		return fmt.Sprintf("„%s“ ist schon beendet – in den Einstellungen ein anderes Spiel wählen.", c.GameText()), false
	}
	want := fmt.Sprint(half)
	h.Log("API-Start: Spiel %s (%s), Status %s, Spielzeit %s, geöffnet %v, gewünscht %d", c.GameID, c.GameText(), g.Status, g.HalfMinutes(), g.IsOpen, half)
	if c.SetHalf && g.HalfMinutes() != want {
		if g.IsOpen {
			h.Log("API-Start: Spielsteuerung wird verlassen, damit die Spielzeit geändert werden kann")
			h.Eval(LeaveGameScript, 5*time.Second)
			for i := 0; i < 20 && g.IsOpen; i++ {
				h.Sleep(500 * time.Millisecond)
				if x, e := api.Game(c.GameID); e == nil {
					g = x
				}
			}
			if g.IsOpen {
				return "Das Spiel ist in der Spielsteuerung offen und lässt sich nicht ändern – in ScoreIn die Spielsteuerung verlassen und erneut versuchen.", false
			}
		}
		if _, err := api.SetHalfMinutes(g, half); err != nil {
			h.Log("API-Start: Spielzeit setzen fehlgeschlagen: %v", err)
			h.Eval(OpenGameScript(c.GameID), 10*time.Second) // Spiel trotzdem wieder öffnen
			return "Spielzeit setzen: " + err.Error(), false
		}
		// Stand nach dem Ändern neu lesen (nicht auf die Antwort des PATCH verlassen)
		if x, e := api.Game(c.GameID); e == nil && x.ID != "" {
			g = x
		}
	}

	// 3. Spielsteuerung öffnen – immer mit der gespeicherten Spiel-ID
	setStage("open")
	h.Log("API-Start: Spielzeit jetzt %s, öffne #/spiele/%s", g.HalfMinutes(), c.GameID)
	if _, err := h.Eval(OpenGameScript(c.GameID), 10*time.Second); err != nil {
		return "Spiel öffnen: " + err.Error(), false
	}
	opened := false
	for i := 0; i < 20; i++ {
		if s, e := api.Status(); e == nil && s.Active() == c.GameID {
			opened = true
			break
		}
		h.Sleep(500 * time.Millisecond)
	}

	// 4. Zurücksetzen, Black-Out aus, Hotkey
	var extra []string
	resetFail := ""
	if c.GameReset && opened {
		setStage("reset")
		if resetFail = resetGame(h); resetFail != "" {
			markStep("reset", "fail")
			extra = append(extra, resetFail)
		} else {
			extra = append(extra, "Spiel zurückgesetzt")
		}
	}
	extra = append(extra, afterOpen(h, c, led)...)
	if c.HotkeyOn && c.HotkeyID != "" {
		setStage("hotkey")
		if !st.Has("control") {
			markStep("hotkey", "fail")
			extra = append(extra, "Hotkey nicht ausgelöst: dem API-Schlüssel fehlt das Recht „control“")
		} else {
			h.Sleep(1500 * time.Millisecond) // Spielsteuerung fertig aufbauen lassen
			if err := api.TriggerHotkey(c.HotkeyID); err != nil {
				markStep("hotkey", "fail")
				extra = append(extra, "Hotkey „"+c.HotkeyName+"“: "+err.Error())
			} else {
				extra = append(extra, "Hotkey „"+c.HotkeyName+"“ ausgelöst")
			}
		}
	}
	label := c.GameText()
	half2 := g.HalfMinutes()
	msg = fmt.Sprintf("%s geöffnet, Spielzeit 2 × %s Min.", label, half2)
	if !c.SetHalf {
		msg += " (Spielzeit nicht geändert)"
	}
	ok = (half2 == want || !c.SetHalf) && opened && resetFail == ""
	if c.SetHalf && half2 != want {
		markStep("half", "fail")
	}
	if !opened {
		markStep("open", "fail")
	}
	if c.SetHalf && half2 != want {
		msg = fmt.Sprintf("%s geöffnet, aber ScoreIn meldet Spielzeit 2 × %s Min. statt %d", label, half2, half)
	}
	if !opened {
		msg = fmt.Sprintf("%s: Spielzeit 2 × %s Min. gesetzt, aber ScoreIn meldet das Spiel nicht als geöffnet", label, half2)
	}
	if len(extra) > 0 {
		msg += " · " + strings.Join(extra, " · ")
	}
	return msg, ok
}

// stopRunningClock: hält eine laufende Spieluhr über die Studio-API an und wartet, bis sie steht.
// Leere Rückgabe = Uhr steht (oder kein Spiel offen).
func stopRunningClock(api *StudioAPI, h ScoreInHost, control bool) string {
	l, err := api.Live()
	if err != nil {
		return "Spielstand lesen: " + err.Error()
	}
	if !l.Running() {
		return ""
	}
	if !control {
		return "Die Spieluhr läuft – zum Anhalten braucht der API-Schlüssel das Recht „control“."
	}
	if err := api.StopClock(l.GameID); err != nil {
		return "Spieluhr anhalten: " + err.Error()
	}
	for i := 0; i < 10; i++ {
		h.Sleep(300 * time.Millisecond)
		if l, err = api.Live(); err == nil && !l.Running() {
			return ""
		}
	}
	return "Die Spieluhr lässt sich nicht anhalten – bitte in ScoreIn anhalten und erneut starten."
}
