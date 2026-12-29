package main

import (
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

type pageHost struct{ *fakeHost }

func (p pageHost) Eval(js string, d time.Duration) (json.RawMessage, error) {
	if strings.HasPrefix(js, "location.hash") || strings.HasPrefix(js, "document.title") {
		if p.studio.active == "g1" {
			return json.RawMessage(`"#/spiele/g1"`), nil
		}
		return json.RawMessage(`"#/"`), nil
	}
	return p.fakeHost.Eval(js, d)
}

func TestStepper(t *testing.T) {
	fs := newFakeStudio()
	fs.active = "g1"
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := pageHost{&fakeHost{cdp: true, running: true, studio: fs, blackouts: 1}}
	var trace []string
	st := &Stepper{H: h, C: apiCfg(srv.URL), LED: func(string, func(string)) (bool, error) { return true, nil }, Trace: func(l string) { trace = append(trace, l) }}
	steps := st.Steps()
	run := func(i, half int) (string, error) { return steps[i].Run(half) }
	if m, err := run(0, 0); err != nil || !strings.Contains(m, "ScoreIn 3.1.0") || !strings.Contains(m, "das gewählte Spiel") {
		t.Fatal(m, err)
	}
	if len(trace) < 2 || !strings.Contains(trace[0], "GET "+srv.URL+"/api/v1/status") || strings.Contains(strings.Join(trace, ""), "geheim") || !strings.Contains(trace[1], "200") {
		t.Fatalf("Mitschrift: %v", trace)
	}
	if !strings.Contains(steps[6].Desc, "PATCH "+srv.URL+"/api/v1/games/g1") {
		t.Fatal(steps[6].Desc)
	}
	if _, err := run(6, 20); err == nil || !strings.Contains(err.Error(), "Schritt 6") {
		t.Fatal("Spielzeit bei offenem Spiel müsste abgelehnt werden", err)
	}
	if m, err := run(5, 0); err != nil || !strings.Contains(m, "geschlossen") {
		t.Fatal(m, err)
	}
	if m, err := run(6, 20); err != nil || !strings.Contains(m, "2 × 30 → 2 × 20") {
		t.Fatal(m, err)
	}
	if m, err := run(7, 0); err != nil || !strings.Contains(m, "#/spiele/g1") {
		t.Fatal(m, err)
	}
	if m, err := run(8, 0); err != nil || !strings.HasPrefix(m, "ja") {
		t.Fatal(m, err)
	}
	if m, err := run(9, 0); err != nil || !strings.Contains(m, "1 von 2") {
		t.Fatal(m, err)
	}
	if m, err := run(10, 0); err != nil || !strings.Contains(m, "wieder hell") {
		t.Fatal(m, err)
	}
	if m, err := run(11, 0); err != nil || len(fs.triggers) != 1 {
		t.Fatal(m, err)
	}
	if m, err := run(3, 0); err != nil || !strings.Contains(m, "2 × 20") {
		t.Fatal(m, err)
	}
}

func TestStepperRunAll(t *testing.T) {
	fs := newFakeStudio()
	fs.active = "g1"
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := pageHost{&fakeHost{cdp: true, running: true, studio: fs}}
	c := apiCfg(srv.URL)
	c.LedUnblack = false
	st := &Stepper{H: h, C: c}
	var names []string
	st.RunAll(25, func(s Step, m string, err error) {
		if err != nil {
			t.Errorf("%s: %v", s.Name, err)
		}
		names = append(names, strings.Fields(s.Name)[0])
	})
	if strings.Join(names, ",") != "1,2,4,6,7,8,9,10,12" {
		t.Fatal(names)
	}
	if fs.game["effectiveRules"].(map[string]any)["halfMinutes"] != "25" || fs.active != "g1" || len(fs.triggers) != 1 {
		t.Fatal(fs.game, fs.active, fs.triggers)
	}
}
