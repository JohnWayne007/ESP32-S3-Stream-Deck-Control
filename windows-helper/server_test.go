package main

import (
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

type fakeAudio struct {
	v int
	m bool
}

func (f *fakeAudio) Get() (int, bool, error) { return f.v, f.m, nil }
func (f *fakeAudio) SetVolume(v int) error   { f.v = v; return nil }
func (f *fakeAudio) SetMute(m bool) error    { f.m = m; return nil }

func get(t *testing.T, port int, path string) (int, string) {
	r, err := http.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, path))
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(r.Body)
	r.Body.Close()
	return r.StatusCode, string(b)
}

func TestCommands(t *testing.T) {
	a := &fakeAudio{v: 45}
	s := NewServer(a)
	c := DefaultConfig()
	c.Key = "abc123"
	c.Port = 18765
	if err := s.Apply(c); err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	cases := []struct {
		path string
		code int
		want string
	}{
		{"/status?key=abc123", 200, `{"ok":true,"volume":45,"muted":false}`},
		{"/status?key=falsch", 403, `falscher Schluessel`},
		{"/status", 403, `falscher Schluessel`},
		{"/mute?key=abc123", 200, `"muted":true`},
		{"/up?key=abc123", 200, `{"ok":true,"volume":50,"muted":false}`},
		{"/down?key=abc123", 200, `"volume":45`},
		{"/DOWN/?key=abc123", 200, `"volume":40`},
		{"/set?v=97&key=abc123", 200, `"volume":97`},
		{"/up?key=abc123", 200, `"volume":100`},
		{"/set?v=-5&key=abc123", 200, `"volume":0`},
		{"/down?key=abc123", 200, `"volume":0`},
		{"/mute?key=abc123", 200, `"muted":true`},
		{"/max?key=abc123", 200, `{"ok":true,"volume":100,"muted":false}`},
		{"/set?key=abc123", 400, `v fehlt`},
		{"/foo?key=abc123", 404, `unbekannter Befehl`},
	}
	for _, k := range cases {
		code, body := get(t, 18765, k.path)
		if code != k.code || !strings.Contains(body, k.want) {
			t.Errorf("%s: %d %s (erwartet %d %s)", k.path, code, body, k.code, k.want)
		}
	}
	// Port wechseln
	c.Port = 18766
	if err := s.Apply(c); err != nil {
		t.Fatal(err)
	}
	if code, _ := get(t, 18766, "/status?key=abc123"); code != 200 {
		t.Error("neuer Port antwortet nicht")
	}
	if _, err := net.Dial("tcp", "127.0.0.1:18765"); err == nil {
		t.Error("alter Port noch offen")
	}
}

func TestAllowed(t *testing.T) {
	s := NewServer(&fakeAudio{})
	c := DefaultConfig()
	c.Key = "k1234"
	c.Allowed = []string{"192.168.178.61"}
	s.cfg = c
	if code, _ := s.Command("status", map[string][]string{"key": {"k1234"}}, "192.168.178.61"); code != "200 OK" {
		t.Error("ESP abgelehnt")
	}
	if code, _ := s.Command("status", map[string][]string{"key": {"k1234"}}, "192.168.178.99"); code != "403 Forbidden" {
		t.Error("fremdes Gerät erlaubt")
	}
	if code, _ := s.Command("status", map[string][]string{"key": {"k1234"}}, "127.0.0.1"); code != "200 OK" {
		t.Error("localhost abgelehnt")
	}
	s.cfg.AllowAll = true
	if code, _ := s.Command("status", map[string][]string{"key": {"k1234"}}, "192.168.178.99"); code != "200 OK" {
		t.Error("allow_all wirkt nicht")
	}
	s.cfg.Key = ""
	if code, _ := s.Command("status", map[string][]string{"key": {""}}, "127.0.0.1"); code != "403 Forbidden" {
		t.Error("leerer Schlüssel darf nie gelten")
	}
}

func TestINI(t *testing.T) {
	c := DefaultConfig()
	c.Key, c.Port, c.Step, c.Allowed, c.AllowAll, c.Asked = "x-Y_z.9", 9000, 7, []string{"10.0.0.2", "10.0.0.3"}, true, true
	c.OutID, c.OutName = "{0.0.0.00000000}.{a1b2c3d4-0000-1111-2222-333344445555}", "Lautsprecher (Realtek(R) Audio)"
	c.ScoreInPath, c.CDPPort, c.GameHome, c.GameAway = `D:\Apps\ScoreIn Studio\ScoreIn Studio.exe`, 9333, "TSV Schwabmünchen", "TV Gast"
	var d Config = DefaultConfig()
	if err := ParseINI(strings.NewReader("\uFEFF"+c.INI()), &d); err != nil {
		t.Fatal(err)
	}
	if fmt.Sprint(c) != fmt.Sprint(d) {
		t.Errorf("%v != %v", c, d)
	}
	if err := c.Validate(); err != nil {
		t.Error(err)
	}
	c.Key = "ä-key"
	if c.Validate() == nil {
		t.Error("Umlaut im Schlüssel nicht erkannt")
	}
}

const espScript = "\uFEFF# Anleitung ...\r\n# $Allowed bitte nicht aendern\r\n" +
	"$Port    = 8765                         # muss im ESP genauso eingestellt sein\r\n" +
	"$Key     = \"k7mx2pq9rt4vw8ya\"                        # Schluessel, wie im Webinterface des ESP\r\n" +
	"$Step    = 5                                # Schrittweite\r\n" +
	"$Allowed = @(\"192.168.178.61\", \"127.0.0.1\")    # nur der ESP\r\n" +
	"$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)\r\n"

func TestParsePS1(t *testing.T) {
	c, err := ParsePS1(strings.NewReader(espScript))
	if err != nil || c.Key != "k7mx2pq9rt4vw8ya" || c.Port != 8765 || c.Step != 5 || len(c.Allowed) != 1 || c.Allowed[0] != "192.168.178.61" || c.AllowAll {
		t.Errorf("%+v %v", c, err)
	}
	// Skript aus der Tablet-App: leeres $Allowed = alle
	app := "$Port    = 9000\n$Key     = \"Halle-2026\"\n$Step    = 10\n$Allowed = @()    # leer = alle\n"
	c, err = ParsePS1(strings.NewReader(app))
	if err != nil || c.Port != 9000 || c.Key != "Halle-2026" || c.Step != 10 || !c.AllowAll {
		t.Errorf("%+v %v", c, err)
	}
	app2 := "$Allowed = @('192.168.178.61', '192.168.178.80')\n$Port = 8765\n$Key = 'a#b'\n"
	c, err = ParsePS1(strings.NewReader(app2))
	if err != nil || c.Key != "a#b" || len(c.Allowed) != 2 {
		t.Errorf("%+v %v", c, err)
	}
	if _, err := ParsePS1(strings.NewReader("$Key = \"@@KEY@@\"\n$Port = @@PORT@@\n")); err == nil {
		t.Error("Vorlage ohne Werte akzeptiert")
	}
	old := Config{Port: 1, Key: "x", Step: 5, Allowed: []string{"192.168.178.80"}}
	m := old.Merge(Config{Port: 8765, Key: "neu", Step: 5, Allowed: []string{"192.168.178.61"}, EspAddr: "192.168.178.61"})
	if m.Port != 8765 || m.Key != "neu" || len(m.Allowed) != 2 || m.EspAddr != "192.168.178.61" {
		t.Errorf("Merge %+v", m)
	}
}

func TestFetchFromESP(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/helper.ps1" {
			http.Redirect(w, r, "/", http.StatusFound)
			return
		}
		// in Stücken senden wie der ESP (chunked)
		f := w.(http.Flusher)
		for i := 0; i < len(espScript); i += 37 {
			e := i + 37
			if e > len(espScript) {
				e = len(espScript)
			}
			io.WriteString(w, espScript[i:e])
			f.Flush()
		}
	}))
	defer ts.Close()
	c, err := FetchFromESP(strings.TrimPrefix(ts.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	if c.Key != "k7mx2pq9rt4vw8ya" || c.Port != 8765 || len(c.Allowed) != 1 || c.EspAddr != "192.168.178.61" {
		t.Errorf("%+v", c)
	}
	if _, err := FetchFromESP("127.0.0.1:1"); err == nil {
		t.Error("Fehler erwartet")
	}
}

func TestFetchNotESP(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(404)
	}))
	defer ts.Close()
	if _, err := FetchFromESP(ts.URL); err == nil || !strings.Contains(err.Error(), "kein Helper-Skript") {
		t.Errorf("%v", err)
	}
}
