// LED-Wand automatisch schwarz: Fragt eine einstellbare Zeit lang weder Tablet-App noch ESP beim Helper an,
// schaltet der Helper die LED-Wand (Novastar VX400) schwarz. Einmal je Pause; meldet sich wieder jemand,
// beginnt die Zeit neu (hell geschaltet wird nicht automatisch – das macht der Spielstart oder die Taste „Schwarz“).
package main

import (
	"fmt"
	"net"
	"sort"
	"strings"
	"sync"
	"time"
)

var clients struct {
	sync.Mutex
	seen    map[string]time.Time // Absender (IP) -> letzte Anfrage
	started time.Time
}

func init() { clients.seen, clients.started = map[string]time.Time{}, time.Now() }

// noteClient: Anfrage eines Tablets/ESP (nicht dieser PC) mit gültigem Schlüssel
func noteClient(peer string) {
	ip := net.ParseIP(peer)
	if ip == nil || isLocal(ip) {
		return
	}
	clients.Lock()
	clients.seen[peer] = time.Now()
	clients.Unlock()
}

// lastClient: letzte Anfrage irgendeines Tablets/ESP; ohne Anfrage seit dem Start: Startzeit des Helpers
func lastClient() (time.Time, bool) {
	clients.Lock()
	defer clients.Unlock()
	var last time.Time
	for _, t := range clients.seen {
		if t.After(last) {
			last = t
		}
	}
	if last.IsZero() {
		return clients.started, false
	}
	return last, true
}

// clientsText: „192.168.178.61 vor 2 s, 192.168.178.40 vor 5 Min.“ (für Menü und Einstellungen)
func clientsText() string {
	clients.Lock()
	defer clients.Unlock()
	type e struct {
		ip string
		t  time.Time
	}
	var l []e
	for ip, t := range clients.seen {
		if time.Since(t) < 24*time.Hour {
			l = append(l, e{ip, t})
		}
	}
	sort.Slice(l, func(i, j int) bool { return l[i].t.After(l[j].t) })
	var out []string
	for i, x := range l {
		if i == 4 {
			break
		}
		out = append(out, x.ip+" "+hallAge(time.Since(x.t)))
	}
	if len(out) == 0 {
		return "seit dem Start kein Tablet/ESP"
	}
	return strings.Join(out, ", ")
}

// autoBlackDue: soll jetzt schwarz geschaltet werden? done = in dieser Pause schon geschaltet
func autoBlackDue(now, last time.Time, minutes int, done bool) bool {
	if minutes <= 0 || done {
		return false
	}
	return now.Sub(last) >= time.Duration(minutes)*time.Minute
}

var autoBlack struct {
	sync.Mutex
	done     bool
	doneAt   time.Time
	lastSeen time.Time
}

// autoBlackTick: alle 30 s aus der Hintergrund-Schleife
func autoBlackTick(c Config, black func(addr string) error, note func(msg string)) {
	if !c.AutoBlack || strings.TrimSpace(c.NovaURL) == "" || LedMode(c) != "auto" {
		return // nur im Modus „Auto“ der Taste „Schwarz“
	}
	last, _ := lastClient()
	autoBlack.Lock()
	if last.After(autoBlack.lastSeen) { // jemand hat sich (wieder) gemeldet: neue Pause
		autoBlack.lastSeen = last
		if last.After(autoBlack.doneAt) {
			autoBlack.done = false
		}
	}
	due := autoBlackDue(time.Now(), last, c.AutoBlackMin, autoBlack.done)
	autoBlack.Unlock()
	if !due {
		return
	}
	err := black(c.NovaURL)
	autoBlack.Lock()
	if err == nil || !strings.Contains(err.Error(), "nicht erreichbar") {
		autoBlack.done, autoBlack.doneAt = true, time.Now() // nicht erreichbar: beim nächsten Mal erneut versuchen
	}
	autoBlack.Unlock()
	if note != nil {
		if err != nil {
			note(fmt.Sprintf("LED-Wand automatisch schwarz (seit %d Min. kein Tablet/ESP) – nicht möglich: %v", c.AutoBlackMin, err))
		} else {
			note(fmt.Sprintf("LED-Wand automatisch schwarz geschaltet – seit %d Min. kein Tablet/ESP verbunden", c.AutoBlackMin))
		}
	}
}

// autoBlackLeft: Sekunden bis zum automatischen Schwarzschalten; -1 = aus/nicht eingerichtet, 0 = schon schwarz geschaltet
func autoBlackLeft(c Config, now time.Time) int {
	if !c.AutoBlack || strings.TrimSpace(c.NovaURL) == "" || c.AutoBlackMin <= 0 || LedMode(c) != "auto" {
		return -1
	}
	last, _ := lastClient()
	autoBlack.Lock()
	done := autoBlack.done && !last.After(autoBlack.doneAt)
	autoBlack.Unlock()
	if done {
		return 0
	}
	left := time.Duration(c.AutoBlackMin)*time.Minute - now.Sub(last)
	if left < time.Second {
		return 0 // wird beim nächsten Durchlauf (alle 30 s) geschaltet
	}
	return int(left / time.Second)
}

// autoBlackText: Zeile für das Menü unter der Lautstärke, "" wenn die Funktion aus ist
func autoBlackText(c Config, now time.Time) string {
	left := autoBlackLeft(c, now)
	switch {
	case left < 0:
		return ""
	case left == 0:
		autoBlack.Lock()
		done, at := autoBlack.done, autoBlack.doneAt
		autoBlack.Unlock()
		if done {
			return "LED-Wand automatisch schwarz geschaltet (" + hallAge(now.Sub(at)) + ")"
		}
		return "LED-Wand wird gleich automatisch schwarz (kein Tablet/ESP)"
	case left < 60:
		return fmt.Sprintf("LED-Wand schwarz in %d s (ohne Tablet/ESP, %d Min.)", left, c.AutoBlackMin)
	}
	return fmt.Sprintf("LED-Wand schwarz in %d:%02d Min. (ohne Tablet/ESP, %d Min.)", left/60, left%60, c.AutoBlackMin)
}
