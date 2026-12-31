// Hallen-TV („Handball Display System“, z. B. https://handballtv.mbtec.de): Service-Befehle wie
// „Sprecher Off“ senden und den Zustand der Knöpfe lesen. Anmeldung nur per Bearer-Token im Header.
//
//	POST /play_service_action        Formularfeld action=<Name>      → 200 = angenommen
//	GET  /api/toggle_status?source=service                           → JSON, je Aktion true (grün) / false (rot)
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	DefaultHallTVURL = "https://handballtv.mbtec.de"
	HallSpeakerOff   = "Sprecher Off"
)

var ErrHallNotConfigured = errors.New("Hallen-TV ist nicht eingerichtet (Adresse und Token in den Einstellungen)")

type HallTV struct {
	Base   string // z. B. https://handballtv.mbtec.de (ohne /service)
	Token  string
	Client *http.Client
}

func NewHallTV(base, token string) *HallTV {
	base = strings.TrimSpace(base)
	if base != "" && !strings.Contains(base, "://") {
		base = "https://" + base
	}
	base = strings.TrimRight(base, "/")
	for _, suf := range []string{"/service", "/musik", "/anzeigetafelsetup"} {
		base = strings.TrimSuffix(base, suf)
	}
	return &HallTV{Base: base, Token: strings.TrimSpace(token), Client: &http.Client{Timeout: 4 * time.Second}}
}

func (h *HallTV) do(method, path string, form url.Values) ([]byte, error) {
	if h.Base == "" || h.Token == "" {
		return nil, ErrHallNotConfigured
	}
	var body io.Reader
	if form != nil {
		body = strings.NewReader(form.Encode())
	}
	req, err := http.NewRequest(method, h.Base+path, body)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+h.Token)
	req.Header.Set("Accept", "application/json, text/html")
	if form != nil {
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	}
	resp, err := h.Client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("Hallen-TV nicht erreichbar (%v)", shortNetErr(err))
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	switch {
	case resp.StatusCode == 401 || resp.StatusCode == 403:
		return b, errors.New("Hallen-TV lehnt den Token ab")
	case resp.StatusCode == 404:
		return b, fmt.Errorf("Hallen-TV: %s nicht gefunden – Adresse prüfen", path)
	case resp.StatusCode >= 300:
		return b, fmt.Errorf("Hallen-TV antwortet mit HTTP %d", resp.StatusCode)
	}
	return b, nil
}

func shortNetErr(err error) string {
	s := err.Error()
	if i := strings.LastIndex(s, ": "); i >= 0 {
		s = s[i+2:]
	}
	return s
}

// Status liest den Zustand aller Service-Knöpfe: true = grün (an), false = rot (aus).
func (h *HallTV) Status() (map[string]bool, error) {
	b, err := h.do("GET", "/api/toggle_status?source=service", nil)
	if err != nil {
		return nil, err
	}
	var v any
	if err := json.Unmarshal(b, &v); err != nil {
		return nil, errors.New("Hallen-TV liefert keinen Status (Token gültig?)")
	}
	out := map[string]bool{}
	collectStates(v, out)
	return out, nil
}

// collectStates sucht Zustände in beliebiger Form: {"Sprecher Off":true}, {"status":{…}},
// [{"action":"Sprecher Off","state":true}, …]
func collectStates(v any, out map[string]bool) {
	switch t := v.(type) {
	case map[string]any:
		name := ""
		for _, k := range []string{"action", "name", "label"} {
			if s, ok := t[k].(string); ok {
				name = s
				break
			}
		}
		if name != "" {
			for _, k := range []string{"state", "status", "active", "on", "value", "enabled"} {
				if b, ok := t[k].(bool); ok {
					out[name] = b
					return
				}
			}
		}
		for k, x := range t {
			if b, ok := x.(bool); ok {
				if k != "ok" && k != "success" {
					out[k] = b
				}
			} else {
				collectStates(x, out)
			}
		}
	case []any:
		for _, x := range t {
			collectStates(x, out)
		}
	}
}

// Action sendet einen Service-Befehl (z. B. „Sprecher Off“).
func (h *HallTV) Action(name string) error {
	_, err := h.do("POST", "/play_service_action", url.Values{"action": {name}})
	return err
}

// SpeakerOn: Zustand des Sprechers (Knopf „Sprecher Off“ grün = an). known=false: nicht im Status.
func SpeakerOn(st map[string]bool) (on, known bool) {
	for k, v := range st {
		if strings.EqualFold(strings.TrimSpace(k), HallSpeakerOff) {
			return v, true
		}
	}
	return false, false
}

// SetSpeaker schaltet den Sprecher an oder aus. Der Knopf „Sprecher Off“ ist ein Umschalter (grün = an,
// rot = aus); deshalb wird nur gedrückt, wenn der Zustand nicht schon stimmt, und danach geprüft.
func (h *HallTV) SetSpeaker(on bool, wait func(i int)) (map[string]bool, bool, error) {
	st, err := h.Status()
	if err != nil {
		return nil, false, err
	}
	if cur, known := SpeakerOn(st); known && cur == on {
		return st, false, nil
	}
	if err := h.Action(HallSpeakerOff); err != nil {
		return st, false, err
	}
	for i := 0; i < 5; i++ {
		if wait != nil {
			wait(i)
		}
		if st, err = h.Status(); err != nil {
			return nil, true, err
		}
		if cur, known := SpeakerOn(st); known && cur == on {
			return st, true, nil
		}
	}
	if _, known := SpeakerOn(st); !known {
		return st, true, nil // Zustand nicht lesbar: Befehl ist gesendet
	}
	return st, true, fmt.Errorf("Hallen-TV hat nicht umgeschaltet (Sprecher ist weiter %s)", map[bool]string{true: "aus", false: "an"}[on])
}

func hallWait(i int) { time.Sleep(time.Duration(300+300*i) * time.Millisecond) }

// zuletzt bekannter Zustand (für das Menü am Symbol)
var hallCache struct {
	sync.Mutex
	speaker int // 1 an, 0 aus, -1 unbekannt
	err     string
	at      time.Time
	busy    bool
}

func init() { hallCache.speaker = -1 }

func noteHall(st map[string]bool, err error) {
	hallCache.Lock()
	defer hallCache.Unlock()
	hallCache.at = time.Now()
	if err != nil {
		hallCache.err, hallCache.speaker = err.Error(), -1
		return
	}
	hallCache.err = ""
	if on, known := SpeakerOn(st); known {
		hallCache.speaker = map[bool]int{true: 1, false: 0}[on]
	} else {
		hallCache.speaker = -1
	}
}

// hallStateText: Zeile für das Menü, z. B. „Sprecher ist an (vor 12 s)“
func hallStateText() string {
	hallCache.Lock()
	defer hallCache.Unlock()
	if hallCache.at.IsZero() {
		return "Sprecher: wird abgefragt …"
	}
	age := time.Since(hallCache.at).Round(time.Second)
	ago := " (gerade eben)"
	if age >= 5*time.Second {
		ago = fmt.Sprintf(" (vor %s)", age.String())
	}
	switch {
	case hallCache.err != "":
		return "Fehler: " + hallCache.err
	case hallCache.speaker == 1:
		return "Sprecher ist AN" + ago
	case hallCache.speaker == 0:
		return "Sprecher ist AUS" + ago
	}
	return "Sprecher: Zustand unbekannt" + ago
}
