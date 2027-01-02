package main

import (
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestLedModeCycle(t *testing.T) {
	c := DefaultConfig()
	c.NovaURL, c.AutoBlackMin = "10.0.0.1", 15
	setLedMode("")
	if LedMode(c) != "on" {
		t.Fatal("ohne automatisch schwarz: An")
	}
	if NextLedMode(c, "on") != "off" || NextLedMode(c, "off") != "on" {
		t.Fatal("ohne Auto: An ↔ Aus")
	}
	c.AutoBlack = true
	if LedMode(c) != "auto" {
		t.Fatal("Standard mit automatisch schwarz: Auto")
	}
	if NextLedMode(c, "on") != "off" || NextLedMode(c, "off") != "auto" || NextLedMode(c, "auto") != "on" {
		t.Fatal("An → Aus → Auto → An")
	}
	setLedMode("auto")
	c2 := c
	c2.AutoBlack = false
	if LedMode(c2) != "on" {
		t.Fatal("Auto ohne Freigabe im Helper = An")
	}
	if LedModeLabel(withMode(NovaState{}, c)) != "Auto (15 Min.)" {
		t.Fatalf("Beschriftung %q", LedModeLabel(withMode(NovaState{}, c)))
	}
	setLedMode("on")
	if autoBlackLeft(c, time.Now()) != -1 {
		t.Fatal("Modus An: keine Restzeit")
	}
	setLedMode("off")
	if LedModeLabel(withMode(NovaState{}, c)) != "Aus" {
		t.Fatal("Aus")
	}
	setLedMode("")
}

func TestNovaModeCommand(t *testing.T) {
	dev, _, _ := fakeVX400(t, "post")
	defer dev.Close()
	c := DefaultConfig()
	c.NovaURL, c.AutoBlack, c.AutoBlackMin = dev.URL, true, 20
	setLedMode("")
	s := NewServer(&fakeAudio{})
	for _, step := range []struct {
		set, want string
		black     bool
	}{
		{"next", "on", false}, // Auto → An
		{"next", "off", true}, // An → Aus (schwarz)
		{"next", "auto", false},
		{"off", "off", true},
		{"on", "on", false},
	} {
		code, body := s.novaCommand("nova/mode", url.Values{"set": {step.set}}, c, "192.0.2.5")
		if code != "200 OK" || !strings.Contains(body, `"mode":"`+step.want+`"`) {
			t.Fatalf("set=%s: %s %s", step.set, code, body)
		}
		if step.black != strings.Contains(body, `"black":1`) {
			t.Fatalf("set=%s: schwarz erwartet %v: %s", step.set, step.black, body)
		}
	}
	c.AutoBlack = false
	if code, _ := s.novaCommand("nova/mode", url.Values{"set": {"auto"}}, c, "192.0.2.5"); code == "200 OK" {
		t.Fatal("auto ohne Freigabe angenommen")
	}
	setLedMode("")
}
