// LED-Wand-Modus für die Taste „Schwarz“ in App, Stream Deck und Menü (ab Helper 3.1):
//
//	on   = hell, „automatisch schwarz“ ruht
//	off  = schwarz
//	auto = hell, nach der im Helper eingestellten Zeit ohne Tablet/ESP automatisch schwarz
//	       (nur wählbar, wenn „LED-Wand automatisch schwarz“ im Helper aktiviert ist)
//
//	GET /nova/mode?set=on|off|auto|next  -> Modus setzen (next = An → Aus → Auto → An), danach Stand
package main

import (
	"errors"
	"strings"
	"sync"
	"time"
)

var ledMode struct {
	sync.Mutex
	mode string // "", "on", "off", "auto" ("" = noch nicht gewählt: auto, wenn verfügbar, sonst on)
}

// autoAvail: „automatisch schwarz“ im Helper aktiviert und eine LED-Wand eingetragen
func autoAvail(c Config) bool {
	return c.AutoBlack && c.AutoBlackMin > 0 && strings.TrimSpace(c.NovaURL) != ""
}

// LedMode: wirksamer Modus (auto fällt auf on zurück, wenn „automatisch schwarz“ im Helper aus ist)
func LedMode(c Config) string {
	ledMode.Lock()
	m := ledMode.mode
	ledMode.Unlock()
	switch {
	case m == "off":
		return "off"
	case m == "on":
		return "on"
	case autoAvail(c):
		return "auto"
	}
	return "on"
}

func setLedMode(m string) {
	ledMode.Lock()
	ledMode.mode = m
	ledMode.Unlock()
}

// brightMode: Modus nach „wieder hell“ (Spielstart, alte Taste „Schwarz“): auto, wenn verfügbar
func brightMode(c Config) string {
	if autoAvail(c) {
		return "auto"
	}
	return "on"
}

// NextLedMode: An → Aus → Auto → An (Auto nur, wenn verfügbar)
func NextLedMode(c Config, cur string) string {
	switch cur {
	case "on":
		return "off"
	case "off":
		if autoAvail(c) {
			return "auto"
		}
		return "on"
	}
	return "on"
}

// resetAutoBlackPause: beim Wechsel auf „auto“ beginnt die Zeit neu
func resetAutoBlackPause() {
	autoBlack.Lock()
	autoBlack.done, autoBlack.doneAt, autoBlack.lastSeen = false, time.Time{}, time.Now()
	autoBlack.Unlock()
	clients.Lock()
	if len(clients.seen) == 0 {
		clients.started = time.Now()
	}
	clients.Unlock()
}

// ApplyLedMode setzt den Modus und schaltet die LED-Wand passend (off = schwarz, on/auto = hell)
func ApplyLedMode(c Config, want string) (NovaState, error) {
	if want == "next" {
		want = NextLedMode(c, LedMode(c))
	}
	switch want {
	case "on", "off":
	case "auto":
		if !autoAvail(c) {
			return NovaStatus(c.NovaURL, 3*time.Second), errors.New("„automatisch schwarz“ ist im PC-Helper nicht aktiviert")
		}
	default:
		return NovaStatus(c.NovaURL, 3*time.Second), errors.New("set muss on, off, auto oder next sein")
	}
	st, err := NovaBlack(c.NovaURL, want == "off", false)
	if err != nil {
		return st, err
	}
	setLedMode(want)
	if want == "auto" {
		resetAutoBlackPause()
	}
	return st, nil
}

// withMode: Modus und „automatisch schwarz“ zum Stand für App und ESP
func withMode(st NovaState, c Config) NovaState {
	st.Mode = LedMode(c)
	st.AutoAvail = autoAvail(c)
	if c.AutoBlackMin > 0 {
		st.AutoMin = c.AutoBlackMin
	}
	st.AutoLeft = -1
	if st.Mode == "auto" {
		st.AutoLeft = autoBlackLeft(c, time.Now())
	}
	return st
}

// LedModeLabel: Beschriftung der Taste, z. B. „Auto (15 Min.)“
func LedModeLabel(st NovaState) string {
	switch st.Mode {
	case "off":
		return "Aus"
	case "auto":
		return "Auto (" + itoa(st.AutoMin) + " Min.)"
	}
	return "An"
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	neg := n < 0
	if neg {
		n = -n
	}
	var b [12]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	if neg {
		i--
		b[i] = '-'
	}
	return string(b[i:])
}
