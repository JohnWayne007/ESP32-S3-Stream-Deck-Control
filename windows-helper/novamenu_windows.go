// Menü am Symbol: LED-Wand (Novastar VX400) – Presets laden, Schwarz schalten
package main

import (
	"fmt"
	"sync/atomic"
	"time"
	"unsafe"
)

const (
	cmdNovaSettings = 498
	cmdNovaBlack    = 499 // Modus „An“ (früher: Schwarz umschalten)
	cmdNovaModeOff  = 496
	cmdNovaModeAuto = 497
	cmdNovaFirst    = 500 // 500..531: Presets
)

var novaBusy int32

// novaRefresh holt den Stand im Hintergrund (das Menü zeigt nur den zwischengespeicherten)
func novaRefresh() {
	c := srv.Config()
	if c.NovaURL == "" || !atomic.CompareAndSwapInt32(&novaBusy, 0, 1) {
		return
	}
	go func() {
		defer atomic.StoreInt32(&novaBusy, 0)
		NovaStatus(c.NovaURL, 20*time.Second)
	}()
}

// novaCached: letzter Stand ohne Abfrage; at.IsZero() = noch nie gelesen
func novaCached() (NovaState, time.Time) {
	if !novaSvc.TryLock() { // läuft gerade eine Abfrage: nicht warten
		return NovaState{Black: -1}, time.Time{}
	}
	defer novaSvc.Unlock()
	return novaSvc.state, novaSvc.at
}

func addNovaMenu(m uintptr) {
	c := srv.Config()
	sub, _, _ := pCreatePopupMenu.Call()
	title := "LED-Wand"
	if c.NovaURL == "" {
		addItem(sub, MF_GRAYED, 0, "Nicht eingerichtet – Adresse des VX400 in den Einstellungen (Schritt 5)")
	} else {
		s, at := novaCached()
		novaRefresh()
		switch {
		case at.IsZero():
			addItem(sub, MF_GRAYED, 0, "Stand wird abgefragt … (Menü gleich noch einmal öffnen)")
			title += " – ?"
		case !s.Reachable:
			addItem(sub, MF_GRAYED, 0, "Nicht erreichbar: "+nz(s.Error, "keine Antwort"))
			title += " – nicht erreichbar"
		default:
			addItem(sub, MF_GRAYED, 0, "Stand "+hallAge(time.Since(at))+" – Klick lädt das Preset:")
		}
		act := ""
		for i, p := range s.Presets {
			if i >= 32 {
				break
			}
			flags := uint32(MF_STRING)
			text := "○  " + p.Name
			if p.Active && s.Reachable {
				text, act = "●  "+p.Name+"\t(läuft)", p.Name
			}
			if !s.Reachable {
				flags = MF_GRAYED
			}
			addItem(sub, flags, cmdNovaFirst+i, text)
		}
		if len(s.Presets) > 0 {
			addItem(sub, MF_SEPARATOR, 0, "")
		}
		bf := uint32(MF_STRING)
		if !s.Reachable {
			bf = MF_GRAYED
		}
		// Taste „Schwarz“: An / Aus / Auto (wie in App und am Stream Deck)
		mode := LedMode(c)
		mark := func(m string) string {
			if m == mode {
				return "●  "
			}
			return "○  "
		}
		addItem(sub, bf, cmdNovaBlack, mark("on")+"An – LED-Wand hell")
		addItem(sub, bf, cmdNovaModeOff, mark("off")+"Aus – LED-Wand schwarz")
		af := bf
		autoText := mark("auto") + fmt.Sprintf("Auto (%d Min.) – schwarz ohne Tablet/ESP", c.AutoBlackMin)
		if !autoAvail(c) {
			af, autoText = MF_GRAYED, "○  Auto – erst „automatisch schwarz“ in den Einstellungen aktivieren"
		}
		addItem(sub, af, cmdNovaModeAuto, autoText)
		switch {
		case s.Black == 1:
			title += " – SCHWARZ"
		case act != "":
			title += " – " + act
		}
	}
	addItem(sub, MF_SEPARATOR, 0, "")
	if c.AutoBlack {
		addItem(sub, MF_GRAYED, 0, fmt.Sprintf("Automatisch schwarz nach %d Min. ohne Tablet/ESP", c.AutoBlackMin))
	}
	addItem(sub, MF_GRAYED, 0, "Verbunden: "+clientsText())
	addItem(sub, MF_STRING, cmdNovaSettings, "LED-Wand einstellen …")
	pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16(title))))
}

func novaMenuCommand(cmd int) bool {
	c := srv.Config()
	switch {
	case cmd == cmdNovaSettings:
		showSettings("")
	case cmd == cmdNovaBlack || cmd == cmdNovaModeOff || cmd == cmdNovaModeAuto:
		want := map[int]string{cmdNovaBlack: "on", cmdNovaModeOff: "off", cmdNovaModeAuto: "auto"}[cmd]
		go func() {
			st, err := ApplyLedMode(c, want)
			if err != nil {
				logf("LED-Wand: Modus %s – %v", want, err)
				balloonKind("LED-Wand", "Umschalten nicht möglich – "+err.Error(), NIIF_WARNING)
				return
			}
			label := LedModeLabel(withMode(st, c))
			logf("LED-Wand: Modus %s (Menü)", label)
			balloonKind("LED-Wand", "LED-Wand: "+label, NIIF_INFO)
		}()
	case cmd >= cmdNovaFirst && cmd < cmdNovaFirst+32:
		s, _ := novaCached()
		i := cmd - cmdNovaFirst
		if i >= len(s.Presets) {
			return true
		}
		p := s.Presets[i]
		go func() {
			if _, err := NovaApply(c.NovaURL, p.Serial); err != nil {
				logf("LED-Wand: Preset %d – %v", p.Serial, err)
				balloonKind("LED-Wand", fmt.Sprintf("„%s“ nicht geladen – %v", p.Name, err), NIIF_WARNING)
				return
			}
			logf("LED-Wand: Preset „%s“ geladen (Menü)", p.Name)
			balloonKind("LED-Wand", "Preset „"+p.Name+"“ geladen", NIIF_INFO)
		}()
	default:
		return false
	}
	return true
}
