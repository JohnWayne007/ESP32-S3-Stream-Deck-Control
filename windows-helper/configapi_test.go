package main

import (
	"net/url"
	"strings"
	"testing"
)

func TestRemoteConfig(t *testing.T) {
	s := NewServer(&fakeAudio{})
	c := DefaultConfig()
	c.Key = "k"
	s.cfg = c
	var saved Config
	s.Save = func(n Config) error { saved = n; s.cfg = n; return nil }
	code, body := s.Command("config/set", url.Values{"key": {"k"}, "gameMin": {"14"}, "studioToken": {"abcdefgh12"}, "nuligaUrl": {"http://pc:8777/"}}, "127.0.0.1")
	if code != "200 OK" || saved.CustomMin != 14 || saved.SIStudioToken != "abcdefgh12" || saved.NuligaURL != "http://pc:8777/" {
		t.Fatalf("%s %s %+v", code, body, saved)
	}
	if code, _ := s.Command("config/set", url.Values{"key": {"k"}, "gameMin": {"0"}}, "127.0.0.1"); code == "200 OK" {
		t.Fatal("gameMin 0 angenommen")
	}
	if code, _ := s.Command("config/set", url.Values{"key": {"k"}, "deckToken": {"a b"}}, "127.0.0.1"); code == "200 OK" {
		t.Fatal("ungültiger Token angenommen")
	}
	_, body = s.Command("config", url.Values{"key": {"k"}}, "127.0.0.1")
	if !strings.Contains(body, `"gameMin":14`) || !strings.Contains(body, `"studioToken":"abcdefgh12"`) {
		t.Fatal(body)
	}
	// INI: Schlüssel nicht im Klartext, Werte kommen zurück
	ini := saved.INI()
	if strings.Contains(ini, "abcdefgh12") {
		t.Fatal("Token im Klartext")
	}
	var d Config
	ParseINI(strings.NewReader(ini), &d)
	if d.CustomMin != 14 || d.SIStudioToken != "abcdefgh12" || d.SIPort != 5174 {
		t.Fatalf("%+v", d)
	}
}

func TestNovaService(t *testing.T) {
	vx, ftb, log := fakeVX400(t, "post")
	defer vx.Close()
	s := NewServer(&fakeAudio{})
	c := DefaultConfig()
	c.Key, c.NovaURL = "k", vx.URL
	s.cfg = c
	code, body := s.Command("nova/status", url.Values{"key": {"k"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(body, `"name":"HDMI IN"`) || !strings.Contains(body, `"black":1`) || !strings.Contains(body, `"reachable":true`) {
		t.Fatalf("%s %s", code, body)
	}
	code, body = s.Command("nova/black", url.Values{"key": {"k"}, "on": {"0"}}, "127.0.0.1")
	if code != "200 OK" || (*ftb)["wall"] != 0 || !strings.Contains(body, `"black":0`) {
		t.Fatalf("hell: %s %s", code, body)
	}
	code, body = s.Command("nova/black", url.Values{"key": {"k"}}, "127.0.0.1")
	if code != "200 OK" || (*ftb)["wall"] != 1 {
		t.Fatalf("umschalten: %s %s", code, body)
	}
	code, _ = s.Command("nova/preset", url.Values{"key": {"k"}, "serial": {"2"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(strings.Join(*log, ";"), "apply p1") {
		t.Fatalf("preset: %s %v", code, *log)
	}
	if code, _ := s.Command("nova/preset", url.Values{"key": {"k"}, "serial": {"9"}}, "127.0.0.1"); code == "200 OK" {
		t.Fatal("unbekanntes Preset angenommen")
	}
	// nicht erreichbar
	s.cfg.NovaURL = "127.0.0.1:1"
	code, body = s.Command("nova/status", url.Values{"key": {"k"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(body, `"reachable":false`) {
		t.Fatalf("%s %s", code, body)
	}
}

func TestWebFields(t *testing.T) {
	c := DefaultConfig()
	c, err := applyWebFields(c, "http://192.168.1.5:5180/?studioToken=AbCdEfGh123#/", "tok_deck_1234", "")
	if err != nil || c.SIStudioToken != "AbCdEfGh123" || c.SIDeckToken != "tok_deck_1234" || c.SIPort != 5180 {
		t.Fatalf("%v %+v", err, c)
	}
	c, err = applyWebFields(c, "AbCdEfGh123", "", "http://pc:8777/")
	if err != nil || c.SIStudioToken != "AbCdEfGh123" || c.SIDeckToken != "" || c.NuligaURL != "http://pc:8777/" {
		t.Fatalf("%v %+v", err, c)
	}
	if _, err := applyWebFields(c, "http://pc:5174/#/", "", ""); err == nil {
		t.Fatal("Link ohne Token angenommen")
	}
}
