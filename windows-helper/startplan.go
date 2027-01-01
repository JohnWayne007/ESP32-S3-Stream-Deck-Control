package main

// Ablauf beim Spielstart für App und ESP: welche Schritte laufen (nach den Haken in den Einstellungen)
// und welcher Schritt gerade dran ist.

import (
	"fmt"
	"strconv"
	"sync"
	"time"
)

type PlanStep struct {
	Key  string `json:"key"`
	Text string `json:"text"`
}

// StartPlan: die Schritte in der Reihenfolge, in der der Helper sie ausführt.
// half = Minuten der gedrückten Taste (0 = noch keine Taste gedrückt).
func StartPlan(c Config, half int) []PlanStep {
	min := "der gedrückten Taste"
	if half > 0 {
		min = fmt.Sprintf("2 × %d Min.", half)
	}
	game := c.GameText()
	if game == "" {
		game = "(kein Spiel gewählt)"
	}
	var p []PlanStep
	p = append(p, PlanStep{"scorein", "ScoreIn prüfen (wird bei Bedarf einmal neu gestartet)"},
		PlanStep{"api", "Mit der Studio-API verbinden"},
		PlanStep{"clock", "Laufende Spieluhr anhalten"})
	if c.SetHalf {
		p = append(p, PlanStep{"half", "Spielzeit " + min + " ins Spiel übernehmen"})
	}
	p = append(p, PlanStep{"open", "Spiel „" + game + "“ in der Spielsteuerung öffnen"})
	if c.GameReset {
		p = append(p, PlanStep{"reset", "Spiel zurücksetzen (Stand, Uhr, Ereignisse auf Anfang)"})
	}
	if c.ClearBlackout {
		p = append(p, PlanStep{"blackout", "Black-Out der ScoreIn-Ausgaben aufheben"})
	}
	if c.LedUnblack {
		p = append(p, PlanStep{"led", "LED-Wand: „Schwarz“ aus"})
	}
	if c.StartPreset > 0 {
		name := c.StartPresetName
		if name == "" {
			name = fmt.Sprintf("Preset %d", c.StartPreset)
		}
		p = append(p, PlanStep{"preset", "LED-Wand: „" + name + "“ laden (falls nicht aktiv)"})
	}
	if c.HotkeyOn && c.HotkeyID != "" {
		p = append(p, PlanStep{"hotkey", "Hotkey „" + c.HotkeyName + "“ auslösen"})
	}
	return p
}

var stage struct {
	sync.Mutex
	key  string
	half int
	res  map[string]string // Ergebnis je Schritt des letzten Starts: ok, fail, skip
}

// setStage: nächster Schritt beginnt; der vorige gilt als erledigt, wenn er nicht als Fehler markiert ist.
func setStage(k string) {
	stage.Lock()
	defer stage.Unlock()
	if stage.res == nil {
		stage.res = map[string]string{}
	}
	if stage.key != "" && stage.res[stage.key] == "" {
		stage.res[stage.key] = "ok"
	}
	stage.key = k
}

// markStep: Ergebnis eines Schritts ausdrücklich setzen (fail bzw. skip).
func markStep(k, v string) {
	stage.Lock()
	defer stage.Unlock()
	if stage.res == nil {
		stage.res = map[string]string{}
	}
	stage.res[k] = v
}

// setStageHalf: neuer Start – Ergebnisse des letzten Starts löschen.
func setStageHalf(h int) {
	stage.Lock()
	stage.half, stage.key, stage.res = h, "", map[string]string{}
	stage.Unlock()
}

// finishStages: Start beendet. Der laufende Schritt ist gescheitert, wenn der Start
// fehlschlug und noch kein Schritt als Fehler markiert ist.
func finishStages(ok bool) {
	gameHalfCache.Lock()
	gameHalfCache.at = time.Time{} // Spielzeit kann sich geändert haben
	gameHalfCache.Unlock()
	stage.Lock()
	defer stage.Unlock()
	if stage.res == nil {
		stage.res = map[string]string{}
	}
	if stage.key != "" && stage.res[stage.key] == "" {
		failed := false
		for _, v := range stage.res {
			failed = failed || v == "fail"
		}
		if ok || failed {
			stage.res[stage.key] = "ok"
		} else {
			stage.res[stage.key] = "fail"
		}
	}
	stage.key = ""
}

func stageResults() map[string]string {
	stage.Lock()
	defer stage.Unlock()
	m := map[string]string{}
	for k, v := range stage.res {
		m[k] = v
	}
	return m
}

func curStage() (string, int) {
	stage.Lock()
	defer stage.Unlock()
	return stage.key, stage.half
}

// StageNow: was gerade passiert, für die Statusanzeige in App und ESP
func StageNow(c Config, key string, half int) string {
	switch key {
	case "scorein":
		return "ScoreIn wird geprüft …"
	case "clock":
		return "Spieluhr wird angehalten …"
	case "api":
		return "Verbindung zur Studio-API …"
	case "half":
		if half > 0 && c.SetHalf {
			return fmt.Sprintf("Spielzeit 2 × %d Min. wird eingetragen …", half)
		}
		return "Spiel wird gelesen …"
	case "open":
		return "Spielsteuerung wird geöffnet …"
	case "reset":
		return "Spiel wird zurückgesetzt …"
	case "blackout":
		return "Black-Out der Ausgaben wird aufgehoben …"
	case "led":
		return "LED-Wand wird eingeschaltet …"
	case "preset":
		return "LED-Wand: Preset wird geladen …"
	case "hotkey":
		return "Hotkey „" + c.HotkeyName + "“ wird ausgelöst …"
	}
	return ""
}

// StageIndex: Nummer des Schritts im Ablauf (1-basiert), 0 = nicht im Ablauf
func StageIndex(plan []PlanStep, key string) int {
	for i, s := range plan {
		if s.Key == key {
			return i + 1
		}
	}
	return 0
}

// Spielzeit des eingestellten Spiels (Minuten je Halbzeit laut Studio-API), 5 s zwischengespeichert.
var gameHalfCache struct {
	sync.Mutex
	id  string
	val int
	at  time.Time
}

// ClockRunning: läuft in der Spielsteuerung gerade eine Spieluhr? (2 s zwischengespeichert)
var clockCache struct {
	sync.Mutex
	val bool
	at  time.Time
}

func ClockRunning(c Config) bool {
	if c.APIKey == "" {
		return false
	}
	clockCache.Lock()
	defer clockCache.Unlock()
	if time.Since(clockCache.at) < 2*time.Second {
		return clockCache.val
	}
	api := NewStudioAPI(c.APIURL, c.APIKey)
	api.Client.Timeout = 1500 * time.Millisecond
	l, err := api.Live()
	clockCache.val, clockCache.at = err == nil && l.Running(), time.Now()
	return clockCache.val
}

// GameHalf: 0 = unbekannt (kein API-Modus, kein Spiel, API nicht erreichbar)
func GameHalf(c Config) int {
	if c.GameID == "" || c.APIKey == "" {
		return 0
	}
	gameHalfCache.Lock()
	defer gameHalfCache.Unlock()
	if gameHalfCache.id == c.GameID && time.Since(gameHalfCache.at) < 5*time.Second {
		return gameHalfCache.val
	}
	api := NewStudioAPI(c.APIURL, c.APIKey)
	api.Client.Timeout = 1500 * time.Millisecond
	v := 0
	if g, err := api.Game(c.GameID); err == nil {
		if f, err := strconv.ParseFloat(g.HalfMinutes(), 64); err == nil && f > 0 {
			v = int(f + 0.5)
		}
	}
	gameHalfCache.id, gameHalfCache.val, gameHalfCache.at = c.GameID, v, time.Now()
	return v
}
