package main

import (
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestAutoBlackLeft(t *testing.T) {
	now := time.Now()
	c := DefaultConfig()
	c.NovaURL, c.AutoBlackMin = "10.0.0.1", 15
	if autoBlackLeft(c, now) != -1 || autoBlackText(c, now) != "" {
		t.Fatal("aus: -1 und keine Zeile")
	}
	c.AutoBlack = true
	clients.Lock()
	clients.seen = map[string]time.Time{"192.0.2.20": now.Add(-5 * time.Minute)}
	clients.Unlock()
	autoBlack.done, autoBlack.doneAt, autoBlack.lastSeen = false, time.Time{}, time.Time{}
	if l := autoBlackLeft(c, now); l < 599 || l > 600 {
		t.Fatalf("Rest %d", l)
	}
	if s := autoBlackText(c, now); !strings.Contains(s, "in 10:00 Min.") && !strings.Contains(s, "in 9:59 Min.") {
		t.Fatalf("Text %q", s)
	}
	autoBlack.done, autoBlack.doneAt = true, now
	clients.Lock()
	clients.seen["192.0.2.20"] = now.Add(-20 * time.Minute)
	clients.Unlock()
	if autoBlackLeft(c, now) != 0 || !strings.Contains(autoBlackText(c, now), "geschaltet") {
		t.Fatal("geschaltet")
	}
	autoBlack.done = false
	// /config/set
	n, ch, err := ApplyRemoteConfig(c, url.Values{"autoBlack": {"0"}, "autoBlackMin": {"30"}})
	if err != nil || n.AutoBlack || n.AutoBlackMin != 30 || len(ch) != 2 {
		t.Fatalf("set: %v %+v", err, ch)
	}
	if _, _, err := ApplyRemoteConfig(c, url.Values{"autoBlackMin": {"0"}}); err == nil {
		t.Fatal("0 Min. angenommen")
	}
	if !strings.Contains(configJSON(c), `"autoBlackMin":15`) {
		t.Fatal("configJSON ohne autoBlackMin")
	}
}

func TestNotifyMode(t *testing.T) {
	c := DefaultConfig()
	if NotifyMode(c) != "all" || !NotifyAllowed(c, false) {
		t.Fatal("Standard: alle")
	}
	c.Notify = "warn"
	if NotifyAllowed(c, false) || !NotifyAllowed(c, true) {
		t.Fatal("warn")
	}
	c.Notify = "off"
	if NotifyAllowed(c, true) {
		t.Fatal("off")
	}
	c.Notify = "quatsch"
	if NotifyMode(c) != "all" {
		t.Fatal("unbekannt")
	}
}

func TestNotifyINI(t *testing.T) {
	c := DefaultConfig()
	c.Notify = "warn"
	var n Config = DefaultConfig()
	if err := ParseINI(strings.NewReader(c.INI()), &n); err != nil || n.Notify != "warn" {
		t.Fatalf("INI: %v %q", err, n.Notify)
	}
}
