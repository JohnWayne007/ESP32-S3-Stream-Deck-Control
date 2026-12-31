package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"
)

// fakeHall: Attrappe des Hallen-TV (Bearer-Token, POST /play_service_action, GET /api/toggle_status)
type fakeHall struct {
	mu      sync.Mutex
	speaker bool
	actions []string
	nested  bool
}

func (f *fakeHall) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.Header.Get("Authorization") != "Bearer geheim" {
		http.Error(w, "Unauthorized", 401)
		return
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	switch {
	case r.Method == "POST" && r.URL.Path == "/play_service_action":
		r.ParseForm()
		a := r.PostForm.Get("action")
		f.actions = append(f.actions, a)
		if a == "Sprecher Off" {
			f.speaker = !f.speaker // Umschalter
		}
		http.Redirect(w, r, "/service", http.StatusFound)
	case r.URL.Path == "/service":
		w.Write([]byte("<html>ok</html>"))
	case r.URL.Path == "/api/toggle_status" && r.URL.Query().Get("source") == "service":
		w.Header().Set("Content-Type", "application/json")
		if f.nested {
			w.Write([]byte(`{"ok":true,"status":[{"action":"Sprecher Off","state":` + map[bool]string{true: "true", false: "false"}[f.speaker] + `},{"action":"TV On","state":true}]}`))
		} else {
			w.Write([]byte(`{"Auto Off":true,"Sprecher Off":` + map[bool]string{true: "true", false: "false"}[f.speaker] + `,"Musik Off":true}`))
		}
	default:
		http.NotFound(w, r)
	}
}

func TestHallTV(t *testing.T) {
	for _, nested := range []bool{false, true} {
		fh := &fakeHall{speaker: true, nested: nested}
		srv := httptest.NewServer(fh)
		h := NewHallTV(srv.URL+"/service/", "geheim")
		st, err := h.Status()
		if on, known := SpeakerOn(st); err != nil || !known || !on {
			t.Fatalf("nested=%v: %v %v", nested, st, err)
		}
		if err := h.Action(HallSpeakerOff); err != nil {
			t.Fatal(err)
		}
		st, _ = h.Status()
		if on, _ := SpeakerOn(st); on || len(fh.actions) != 1 || fh.actions[0] != "Sprecher Off" {
			t.Fatalf("nach Off: %v %v", st, fh.actions)
		}
		if _, err := NewHallTV(srv.URL, "falsch").Status(); err == nil || !strings.Contains(err.Error(), "Token") {
			t.Errorf("falscher Token: %v", err)
		}
		srv.Close()
	}
	if _, err := NewHallTV("", "x").Status(); err != ErrHallNotConfigured {
		t.Errorf("leer: %v", err)
	}
}

func TestServerHallTV(t *testing.T) {
	fh := &fakeHall{speaker: true}
	hs := httptest.NewServer(fh)
	defer hs.Close()
	s := NewServer(&fakeAudio{})
	c := DefaultConfig()
	c.Key, c.HallURL, c.HallToken = "k", hs.URL, "geheim"
	s.cfg = c
	code, body := s.Command("halltv/status", url.Values{"key": {"k"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(body, `"speaker":"on"`) {
		t.Fatalf("%s %s", code, body)
	}
	s.HallWait = nil
	for i := 0; i < 2; i++ { // zweimal „aus“: nur einmal drücken
		code, body = s.Command("halltv/sprecher-off", url.Values{"key": {"k"}}, "127.0.0.1")
		if code != "200 OK" || !strings.Contains(body, `"speaker":"off"`) || len(fh.actions) != 1 {
			t.Fatalf("%s %s %v", code, body, fh.actions)
		}
	}
	code, body = s.Command("halltv/sprecher-on", url.Values{"key": {"k"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(body, `"speaker":"on"`) || len(fh.actions) != 2 {
		t.Fatalf("an: %s %s %v", code, body, fh.actions)
	}
	c.HallToken = ""
	s.cfg = c
	if code, _ = s.Command("halltv/status", url.Values{"key": {"k"}}, "127.0.0.1"); code != "501 Not Implemented" {
		t.Errorf("ohne Token: %s", code)
	}
}

func TestHallConfigRoundtrip(t *testing.T) {
	c := DefaultConfig()
	c.Key, c.HallURL, c.HallToken = "k", "https://handballtv.mbtec.de", "tok123"
	ini := c.INI()
	if strings.Contains(ini, "tok123") {
		t.Fatal("Token steht im Klartext in der INI")
	}
	var d Config
	ParseINI(strings.NewReader(ini), &d)
	if d.HallURL != c.HallURL || d.HallToken != "tok123" {
		t.Fatalf("%q %q", d.HallURL, d.HallToken)
	}
}

func TestHallPress(t *testing.T) {
	fh := &fakeHall{speaker: true}
	hs := httptest.NewServer(fh)
	defer hs.Close()
	s := NewServer(&fakeAudio{})
	s.HallWait = nil
	c := DefaultConfig()
	c.Key, c.HallURL, c.HallToken = "k", hs.URL, "geheim"
	s.cfg = c
	code, body := s.Command("halltv/press", url.Values{"key": {"k"}, "id": {"sprecher"}}, "127.0.0.1")
	if code != "200 OK" || !strings.Contains(body, `"sprecher":"off"`) || !strings.Contains(body, `"toggles"`) {
		t.Fatalf("%s %s", code, body)
	}
	if code, _ = s.Command("halltv/press", url.Values{"key": {"k"}, "id": {"reboot"}}, "127.0.0.1"); code != "428 Precondition Required" {
		t.Fatalf("reboot ohne confirm: %s", code)
	}
	code, _ = s.Command("halltv/press", url.Values{"key": {"k"}, "id": {"reboot"}, "confirm": {"1"}}, "127.0.0.1")
	if code != "200 OK" || fh.actions[len(fh.actions)-1] != "Reboot" {
		t.Fatalf("reboot: %s %v", code, fh.actions)
	}
	if code, _ = s.Command("halltv/press", url.Values{"key": {"k"}, "id": {"x"}}, "127.0.0.1"); code != "400 Bad Request" {
		t.Fatalf("unbekannt: %s", code)
	}
}
