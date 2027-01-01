package main

import (
	"errors"
	"testing"
	"time"
)

func TestAutoBlack(t *testing.T) {
	now := time.Now()
	if autoBlackDue(now, now.Add(-14*time.Minute), 15, false) || !autoBlackDue(now, now.Add(-15*time.Minute), 15, false) {
		t.Fatal("Grenze 15 Min.")
	}
	if autoBlackDue(now, now.Add(-time.Hour), 15, true) || autoBlackDue(now, now.Add(-time.Hour), 0, false) {
		t.Fatal("schon geschaltet / aus")
	}
	// Ablauf: niemand da -> einmal schwarz; meldet sich jemand -> neue Pause
	clients.Lock()
	clients.seen = map[string]time.Time{"192.0.2.10": now.Add(-20 * time.Minute)}
	clients.Unlock()
	autoBlack.done, autoBlack.doneAt, autoBlack.lastSeen = false, time.Time{}, time.Time{}
	c := DefaultConfig()
	c.AutoBlack, c.AutoBlackMin, c.NovaURL = true, 15, "10.0.0.1"
	calls := 0
	black := func(string) error { calls++; return nil }
	autoBlackTick(c, black, nil)
	autoBlackTick(c, black, nil)
	if calls != 1 {
		t.Fatalf("calls=%d", calls)
	}
	noteClient("192.0.2.10") // Tablet meldet sich wieder
	autoBlackTick(c, black, nil)
	if calls != 1 || autoBlack.done {
		t.Fatalf("nach Rückkehr: calls=%d done=%v", calls, autoBlack.done)
	}
	// nicht erreichbar: beim nächsten Mal erneut versuchen
	clients.Lock()
	clients.seen["192.0.2.10"] = now.Add(-30 * time.Minute)
	clients.Unlock()
	autoBlack.lastSeen = time.Time{}
	autoBlackTick(c, func(string) error { calls++; return errors.New("VX400 (10.0.0.1) nicht erreichbar") }, nil)
	if autoBlack.done {
		t.Fatal("bei nicht erreichbar nicht als erledigt merken")
	}
	// dieser PC zählt nicht als Tablet/ESP
	noteClient("127.0.0.1")
	clients.Lock()
	_, local := clients.seen["127.0.0.1"]
	clients.Unlock()
	if local {
		t.Fatal("127.0.0.1 gezählt")
	}
}
