package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

// fakeStudio spielt die Studio-API nach (nur was der Helper braucht)
type fakeStudio struct {
	mu       sync.Mutex
	key      string
	rights   []string
	game     map[string]any
	active   string
	patches  []string
	triggers []string
	calls    []string
	running  bool // Spieluhr läuft
	stops    int
}

func newFakeStudio() *fakeStudio {
	return &fakeStudio{key: "geheim", rights: []string{"read", "write", "control"},
		game: map[string]any{"id": "g1", "sport": "handball", "homeTeamId": "t1", "awayTeamId": nil, "awayTeamName": "Gast",
			"scheduledAt": "2026-12-30T18:00:00+01:00", "status": "scheduled", "rules": map[string]any{"teamTimeouts": "3-per-game"},
			"effectiveRules": map[string]any{"halfMinutes": "30", "teamTimeouts": "3-per-game"}, "isOpen": false}}
}

func (f *fakeStudio) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.calls = append(f.calls, r.Method+" "+r.URL.Path)
	if r.Header.Get("Authorization") != "Bearer "+f.key {
		w.WriteHeader(401)
		io.WriteString(w, `{"error":{"code":"unauthorized","message":"Der API-Schlüssel ist unbekannt"}}`)
		return
	}
	f.game["isOpen"] = f.active == "g1"
	switch {
	case r.URL.Path == "/api/v1/status":
		var a any
		if f.active != "" {
			a = f.active
		}
		json.NewEncoder(w).Encode(map[string]any{"apiVersion": "1", "studioVersion": "3.1.0", "sports": []string{"handball"}, "rights": f.rights, "activeGameId": a})
	case r.URL.Path == "/api/v1/live" && r.Method == "GET":
		if f.active == "" {
			io.WriteString(w, `{"gameId":null,"game":null}`)
			return
		}
		json.NewEncoder(w).Encode(map[string]any{"gameId": f.active, "game": map[string]any{"clock": map[string]any{"seconds": 100, "running": f.running}}})
	case r.URL.Path == "/api/v1/live/commands" && r.Method == "POST":
		b, _ := io.ReadAll(r.Body)
		if strings.Contains(string(b), "clock.stop") {
			f.stops++
			f.running = false
		}
		w.WriteHeader(202)
		io.WriteString(w, `{"accepted":true}`)
	case r.URL.Path == "/api/v1/games/g1" && r.Method == "GET":
		json.NewEncoder(w).Encode(f.game)
	case r.URL.Path == "/api/v1/games/g1" && r.Method == "PATCH":
		if f.active == "g1" {
			w.WriteHeader(409)
			io.WriteString(w, `{"error":{"code":"conflict","message":"Das Spiel ist geöffnet"}}`)
			return
		}
		b, _ := io.ReadAll(r.Body)
		f.patches = append(f.patches, string(b))
		var p struct{ Rules map[string]string }
		json.Unmarshal(b, &p)
		f.game["rules"] = p.Rules
		eff := map[string]any{"halfMinutes": "30"}
		for k, v := range p.Rules {
			eff[k] = v
		}
		f.game["effectiveRules"] = eff
		io.WriteString(w, `{"game":"geändert"}`) // Antwort ohne id – darf den Ablauf nicht stören
	case r.URL.Path == "/api/v1/games/nix":
		w.WriteHeader(404)
		io.WriteString(w, `{"error":{"code":"not_found","message":"nicht gefunden"}}`)
	case r.URL.Path == "/api/v1/games":
		json.NewEncoder(w).Encode(map[string]any{"items": []any{f.game,
			map[string]any{"id": "g0", "homeTeamId": "t1", "awayTeamName": "Alt", "scheduledAt": "2026-01-01T10:00:00Z", "status": "finished"}}})
	case r.URL.Path == "/api/v1/teams":
		io.WriteString(w, `{"items":[{"id":"t1","name":"TSV Schwabmünchen","teamNumber":2}]}`)
	case r.URL.Path == "/api/v1/hotkeys":
		io.WriteString(w, `{"items":[{"id":"h1","sport":"handball","name":"Begrüßung","keys":null,"onlyWhenClockStopped":false,"processes":[{"id":"p1","name":"Intro"}]}]}`)
	case strings.HasPrefix(r.URL.Path, "/api/v1/live/hotkeys/") && r.Method == "POST":
		f.triggers = append(f.triggers, strings.Split(r.URL.Path, "/")[5])
		w.WriteHeader(202)
		io.WriteString(w, `{"accepted":true}`)
	default:
		w.WriteHeader(404)
		io.WriteString(w, `{"error":{"code":"not_found","message":"?"}}`)
	}
}

type fakeHost struct {
	cdp, running bool
	starts       int
	evals        []string
	studio       *fakeStudio
	blackouts    int
	resets       int    // Anzahl „Zurücksetzen“
	resetBefore  int    // ausgelöste Hotkeys zum Zeitpunkt des Zurücksetzens (-1 = nie)
	resetAnswer  string // Antwort des Reset-Skripts (leer = ok)
}

func (h *fakeHost) CDPAvailable() bool            { return h.cdp }
func (h *fakeHost) Running() bool                 { return h.running }
func (h *fakeHost) StartFresh() error             { h.starts++; h.cdp, h.running = true, true; return nil }
func (h *fakeHost) WaitReady(time.Duration) error { return nil }
func (h *fakeHost) Sleep(time.Duration)           {}
func (h *fakeHost) Note(string)                   {}
func (h *fakeHost) Log(string, ...any)            {}
func (h *fakeHost) Eval(js string, _ time.Duration) (json.RawMessage, error) {
	h.evals = append(h.evals, js)
	h.studio.mu.Lock()
	defer h.studio.mu.Unlock()
	switch {
	case js == LeaveGameScript:
		h.studio.active = ""
		return json.RawMessage(`true`), nil
	case strings.Contains(js, "#/spiele/g1"):
		h.studio.active = "g1"
		return json.RawMessage(`true`), nil
	case js == ResetGameScript:
		h.resets++
		h.resetBefore = len(h.studio.triggers)
		if h.resetAnswer != "" {
			return json.RawMessage(h.resetAnswer), nil
		}
		return json.RawMessage(`{"ok":true}`), nil
	case js == BlackoutOffScript:
		return json.RawMessage(`{"ok":true,"cleared":` + map[bool]string{true: "1", false: "0"}[h.blackouts > 0] + `,"total":2}`), nil
	}
	return json.RawMessage(`null`), nil
}

func apiCfg(url string) Config {
	c := DefaultConfig()
	c.Mode, c.APIURL, c.APIKey, c.GameID, c.GameLabel = "api", url, "geheim", "g1", "TSV gegen Gast"
	c.HotkeyID, c.HotkeyName = "h1", "Begrüßung"
	c.LedUnblack = false
	return c
}

func TestAPIStartNoRestartSetsHalfAndTriggers(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs, blackouts: 1}
	msg, ok := RunAPIStart(h, apiCfg(srv.URL), 20, nil)
	if !ok {
		t.Fatalf("nicht ok: %s", msg)
	}
	if h.starts != 0 || strings.Contains(msg, "ohne Neustart") {
		t.Errorf("sollte ohne Neustart gehen: %d %s", h.starts, msg)
	}
	if len(fs.patches) != 1 || !strings.Contains(fs.patches[0], `"halfMinutes":"20"`) || !strings.Contains(fs.patches[0], `"teamTimeouts":"3-per-game"`) {
		t.Errorf("PATCH falsch: %v", fs.patches)
	}
	if len(fs.triggers) != 1 || fs.triggers[0] != "h1" {
		t.Errorf("Hotkey nicht ausgelöst: %v", fs.triggers)
	}
	if !strings.Contains(msg, "Black-Out einer Ausgabe ausgeschaltet") || !strings.Contains(msg, "2 × 20") {
		t.Errorf("Meldung: %s", msg)
	}
}

func TestAPIStartLeavesOpenGameFirst(t *testing.T) {
	fs := newFakeStudio()
	fs.active = "g1"
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	msg, ok := RunAPIStart(h, apiCfg(srv.URL), 25, nil)
	if !ok {
		t.Fatalf("nicht ok: %s", msg)
	}
	if len(h.evals) < 2 || h.evals[0] != LeaveGameScript || !strings.Contains(h.evals[1], "#/spiele/g1") {
		t.Errorf("Spielsteuerung nicht verlassen bzw. falsch geöffnet: %v", h.evals)
	}
}

func TestAPIStartSameHalfNoPatch(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.HotkeyID = ""
	msg, ok := RunAPIStart(h, c, 30, nil)
	if !ok || len(fs.patches) != 0 || len(fs.triggers) != 0 {
		t.Fatalf("%v %s patches=%v triggers=%v", ok, msg, fs.patches, fs.triggers)
	}
}

func TestAPIStartRestartsWithoutPort(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: false, running: true, studio: fs}
	msg, ok := RunAPIStart(h, apiCfg(srv.URL), 20, nil)
	if !ok || h.starts != 1 || strings.Contains(msg, "ohne Neustart") {
		t.Fatalf("%v starts=%d %s", ok, h.starts, msg)
	}
}

func TestAPIStartErrors(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.APIKey = "falsch"
	if msg, ok := RunAPIStart(h, c, 20, nil); ok || !strings.Contains(msg, "API-Schlüssel") {
		t.Errorf("falscher Schlüssel: %s", msg)
	}
	c = apiCfg(srv.URL)
	c.GameID = "nix"
	if msg, ok := RunAPIStart(h, c, 20, nil); ok || !strings.Contains(msg, "gibt es in ScoreIn nicht mehr") {
		t.Errorf("fehlendes Spiel: %s", msg)
	}
	fs.rights = []string{"read"}
	if msg, ok := RunAPIStart(h, apiCfg(srv.URL), 20, nil); ok || !strings.Contains(msg, "write") {
		t.Errorf("fehlende Rechte: %s", msg)
	}
	c = apiCfg("http://127.0.0.1:1")
	if msg, ok := RunAPIStart(h, c, 20, nil); ok || !strings.Contains(msg, "nicht erreichbar") {
		t.Errorf("unerreichbar: %s", msg)
	}
}

func TestAPIGamesAndHotkeys(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	api := NewStudioAPI(srv.URL, "geheim")
	g, err := api.Games()
	if err != nil || len(g) != 1 || g[0].Label != "TSV Schwabmünchen 2 gegen Gast" || g[0].Half != "30" {
		t.Fatalf("%v %+v", err, g)
	}
	hk, err := api.Hotkeys()
	if err != nil || len(hk) != 1 || hk[0].Title() != "Begrüßung" || hk[0].Processes[0].Name != "Intro" {
		t.Fatalf("%v %+v", err, hk)
	}
}

func TestLEDUnblackSoft(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.LedUnblack, c.NovaURL, c.HotkeyID = true, "10.0.0.1", ""
	calls := 0
	led := func(string) (bool, error) { calls++; return true, nil }
	msg, ok := RunAPIStart(h, c, 30, led)
	if !ok || calls != 1 || !strings.Contains(msg, "LED-Wand wieder hell") {
		t.Fatalf("%v %d %s", ok, calls, msg)
	}
	led = func(string) (bool, error) { return false, errString("VX400 (10.0.0.1) nicht erreichbar") }
	if msg, ok = RunAPIStart(h, c, 30, led); !ok || !strings.Contains(msg, "LED-Wand nicht erreichbar") {
		t.Fatalf("unerreichbare LED-Wand: Start gilt, Hinweis in der Meldung: %s", msg)
	}
	if stageResults()["led"] != "fail" {
		t.Fatalf("LED-Schritt muss rot sein: %v", stageResults())
	}
}

type errString string

func (e errString) Error() string { return string(e) }

func TestConfigKeyRoundtrip(t *testing.T) {
	c := DefaultConfig()
	c.Key, c.APIKey, c.Mode, c.GameID, c.GameLabel, c.HotkeyID, c.HotkeyName = "abcd", "sk_123", "api", "g1", "A gegen B", "h1", "Begrüßung"
	c.ClearBlackout, c.LedUnblack = false, true
	ini := c.INI()
	if strings.Contains(ini, "sk_123") {
		t.Fatal("API-Schlüssel steht im Klartext in der INI")
	}
	var d Config = DefaultConfig()
	ParseINI(strings.NewReader(ini), &d)
	if d.APIKey != "sk_123" || d.Mode != "api" || d.GameID != "g1" || d.GameLabel != "A gegen B" || d.HotkeyName != "Begrüßung" || d.ClearBlackout || !d.LedUnblack {
		t.Fatalf("%+v", d)
	}
	if err := d.Validate(); err != nil {
		t.Fatal(err)
	}
}

func TestAPIStartResetBeforeHotkey(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs, resetBefore: -1}
	msg, ok := RunAPIStart(h, apiCfg(srv.URL), 20, nil)
	if !ok || h.resets != 1 || h.resetBefore != 0 || len(fs.triggers) != 1 {
		t.Fatalf("ok=%v resets=%d vorher=%d triggers=%v %s", ok, h.resets, h.resetBefore, fs.triggers, msg)
	}
	if !strings.Contains(msg, "Spiel zurückgesetzt") {
		t.Errorf("Meldung: %s", msg)
	}
}

func TestAPIStartOptionsOff(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.SetHalf, c.GameReset, c.HotkeyOn, c.ClearBlackout = false, false, false, false
	msg, ok := RunAPIStart(h, c, 20, nil)
	if !ok || len(fs.patches) != 0 || len(fs.triggers) != 0 || h.resets != 0 {
		t.Fatalf("ok=%v patches=%v triggers=%v resets=%d %s", ok, fs.patches, fs.triggers, h.resets, msg)
	}
	for _, js := range h.evals {
		if js == BlackoutOffScript {
			t.Error("Black-Out sollte nicht angefasst werden")
		}
	}
	if !strings.Contains(msg, "nicht geändert") {
		t.Errorf("Meldung: %s", msg)
	}
}

func TestAPIStartResetLocked(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs, resetAnswer: `{"ok":false,"error":"locked"}`}
	msg, ok := RunAPIStart(h, apiCfg(srv.URL), 20, nil)
	if ok || !strings.Contains(msg, "Uhr läuft") {
		t.Fatalf("ok=%v %s", ok, msg)
	}
}

func TestStartPlan(t *testing.T) {
	c := DefaultConfig()
	c.Mode, c.GameID, c.GameHome, c.GameAway, c.HotkeyID, c.HotkeyName = "api", "g", "A", "B", "h", "Begrüßung"
	var keys []string
	for _, s := range StartPlan(c, 20) {
		keys = append(keys, s.Key)
	}
	want := "scorein api clock half open reset blackout led hotkey"
	if strings.Join(keys, " ") != want {
		t.Fatalf("%v", keys)
	}
	c.SetHalf, c.GameReset, c.HotkeyOn = false, false, false
	keys = nil
	for _, s := range StartPlan(c, 0) {
		keys = append(keys, s.Key)
	}
	if strings.Join(keys, " ") != "scorein api clock open blackout led" {
		t.Fatalf("ohne Haken: %v", keys)
	}
}

func TestStageNow(t *testing.T) {
	c := DefaultConfig()
	c.Mode, c.HotkeyID, c.HotkeyName = "api", "h", "Begrüßung"
	if s := StageNow(c, "half", 20); s != "Spielzeit 2 × 20 Min. wird eingetragen …" {
		t.Fatal(s)
	}
	p := StartPlan(c, 20)
	if StageIndex(p, "reset") != 6 || StageIndex(p, "x") != 0 {
		t.Fatal(StageIndex(p, "reset"))
	}
}

func TestStageResults(t *testing.T) {
	setStageHalf(20)
	setStage("scorein")
	setStage("open")
	setStage("reset")
	markStep("reset", "fail")
	setStage("hotkey")
	finishStages(false)
	r := stageResults()
	if r["scorein"] != "ok" || r["open"] != "ok" || r["reset"] != "fail" || r["hotkey"] != "ok" {
		t.Fatalf("%v", r)
	}
	setStageHalf(20)
	setStage("scorein")
	finishStages(false)
	if stageResults()["scorein"] != "fail" {
		t.Fatal(stageResults())
	}
}

func TestAPIStartStopsRunningClock(t *testing.T) {
	fs := newFakeStudio()
	fs.active, fs.running = "g1", true
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.HotkeyID = ""
	RunAPIStart(h, c, 30, nil)
	if fs.stops != 1 || fs.running {
		t.Fatalf("Uhr nicht angehalten: stops=%d", fs.stops)
	}
	if stageResults()["clock"] != "ok" {
		t.Fatalf("%v", stageResults())
	}
}

func TestStartPresetStep(t *testing.T) {
	fs := newFakeStudio()
	srv := httptest.NewServer(fs)
	defer srv.Close()
	h := &fakeHost{cdp: true, running: true, studio: fs}
	c := apiCfg(srv.URL)
	c.HotkeyID, c.NovaURL, c.StartPreset, c.StartPresetName = "", "10.0.0.1", 3, "Spiel"
	old := ledPreset
	defer func() { ledPreset = old }()
	calls := 0
	ledPreset = func(addr string, serial int) (string, bool, error) { calls++; return "Spiel", serial == 3, nil }
	setStageHalf(30)
	msg, ok := RunAPIStart(h, c, 30, func(string) (bool, error) { return false, nil })
	finishStages(ok)
	if !ok || calls != 1 || !strings.Contains(msg, "Preset „Spiel“ geladen") || stageResults()["preset"] != "ok" {
		t.Fatalf("%v %d %s %v", ok, calls, msg, stageResults())
	}
	keys := []string{}
	for _, s := range StartPlan(c, 30) {
		keys = append(keys, s.Key)
	}
	if !strings.Contains(strings.Join(keys, " "), "preset") {
		t.Fatal(keys)
	}
}
