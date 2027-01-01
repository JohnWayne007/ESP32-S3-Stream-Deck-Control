package main

// Ablauf beim Spielstart für App und ESP: welche Schritte laufen (nach den Haken in den Einstellungen)
// und welcher Schritt gerade dran ist.

import (
	"fmt"
	"sync"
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
	if c.APIMode() {
		p = append(p, PlanStep{"scorein", "ScoreIn prüfen – läuft es ohne Fernsteuer-Port, wird es einmal neu gestartet"},
			PlanStep{"api", "Mit der Studio-API verbinden"})
	} else {
		p = append(p, PlanStep{"scorein", "ScoreIn beenden und mit Fernsteuer-Port neu starten"})
	}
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
	if c.APIMode() && c.HotkeyOn && c.HotkeyID != "" {
		p = append(p, PlanStep{"hotkey", "Hotkey „" + c.HotkeyName + "“ auslösen"})
	}
	return p
}

var stage struct {
	sync.Mutex
	key  string
	half int
}

func setStage(k string) {
	stage.Lock()
	stage.key = k
	stage.Unlock()
}

func setStageHalf(h int) {
	stage.Lock()
	stage.half = h
	stage.Unlock()
}

func curStage() (string, int) {
	stage.Lock()
	defer stage.Unlock()
	return stage.key, stage.half
}
