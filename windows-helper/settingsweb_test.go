package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestSettingsWeb(t *testing.T) {
	fs := newFakeStudio()
	api := httptest.NewServer(fs)
	defer api.Close()
	cfg := DefaultConfig()
	cfg.Key = "abcd"
	var saved Config
	sw := &SettingsWeb{Get: func() Config { return cfg }, Save: func(c Config) error { saved, cfg = c, c; return nil },
		CDPGames: func() ([]GameChoice, error) { return []GameChoice{{ID: "x", Label: "A gegen B"}}, nil }}
	u, err := sw.URL()
	if err != nil {
		t.Fatal(err)
	}
	defer sw.Close()
	base := strings.TrimSuffix(u, "/")
	get := func(path string) (int, string) {
		r, err := http.Get(path)
		if err != nil {
			t.Fatal(err)
		}
		b, _ := io.ReadAll(r.Body)
		return r.StatusCode, string(b)
	}
	post := func(path string, body any, origin string) (int, map[string]any) {
		b, _ := json.Marshal(body)
		req, _ := http.NewRequest("POST", path, strings.NewReader(string(b)))
		req.Header.Set("Content-Type", "application/json")
		if origin != "" {
			req.Header.Set("Origin", origin)
		}
		r, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		var m map[string]any
		json.NewDecoder(r.Body).Decode(&m)
		return r.StatusCode, m
	}
	if c, body := get(u); c != 200 || !strings.Contains(body, "ScoreIn-Steuerung") {
		t.Fatalf("Seite: %d", c)
	}
	host := strings.TrimPrefix(strings.SplitN(u, "/", 4)[2], "")
	if c, _ := get("http://" + host + "/falsch/"); c != 404 {
		t.Fatalf("ohne Kennwort: %d", c)
	}
	if c, _ := post(base+"/save", map[string]any{"mode": "api"}, "http://evil.example"); c != 403 {
		t.Fatalf("fremde Herkunft: %d", c)
	}
	// Laden über die API
	_, r := post(base+"/load", map[string]any{"mode": "api", "apiUrl": api.URL, "apiKey": "geheim"}, "")
	if r["ok"] != true || len(r["games"].([]any)) != 1 || len(r["hotkeys"].([]any)) != 1 {
		t.Fatalf("load: %v", r)
	}
	// ohne Spiel speichern geht im API-Modus nicht
	_, r = post(base+"/save", map[string]any{"mode": "api", "apiUrl": api.URL, "apiKey": "geheim"}, "")
	if r["ok"] != false || !strings.Contains(r["error"].(string), "Spiel") {
		t.Fatalf("save ohne Spiel: %v", r)
	}
	_, r = post(base+"/save", map[string]any{"mode": "api", "apiUrl": api.URL, "apiKey": "geheim", "gameId": "g1", "gameLabel": "TSV gegen Gast",
		"hotkeyId": "h1", "hotkeyName": "Begrüßung", "clearBlackout": true, "ledUnblack": true, "novaUrl": "10.20.10.76"}, "")
	if r["ok"] != true || saved.APIKey != "geheim" || saved.GameID != "g1" || saved.HotkeyName != "Begrüßung" || !saved.APIMode() {
		t.Fatalf("save: %v %+v", r, saved)
	}
	st := r["state"].(map[string]any)
	if st["hasKey"] != true {
		t.Fatal("hasKey")
	}
	if _, has := st["apiKey"]; has {
		t.Fatal("Schlüssel darf nicht zurückgegeben werden")
	}
	// leerer Schlüssel = behalten
	_, r = post(base+"/save", map[string]any{"mode": "api", "apiUrl": api.URL, "gameId": "g1", "gameLabel": "TSV gegen Gast", "novaUrl": "x"}, "")
	if r["ok"] != true || saved.APIKey != "geheim" {
		t.Fatalf("behalten: %v", r)
	}
	// Fernsteuer-Port: Spiele über CDP
	_, r = post(base+"/load", map[string]any{"mode": "cdp"}, "")
	if r["ok"] != true || r["source"] != "cdp" {
		t.Fatalf("cdp: %v", r)
	}
	_ = httptest.NewRecorder
}
