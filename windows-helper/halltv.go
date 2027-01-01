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

// SetSpeaker schaltet den Sprecher an oder aus (Knopf „Sprecher Off“).
func (h *HallTV) SetSpeaker(on bool, wait func(i int)) (map[string]bool, bool, error) {
	b, _ := HallButtonByID("sprecher")
	return h.SetToggle(b, on, wait)
}

// SetToggle bringt einen Umschalter in den gewünschten Zustand (grün = an, rot = aus). Die Knöpfe
// schalten bei jedem Druck um; deshalb wird nur gedrückt, wenn der Zustand nicht schon stimmt, und danach geprüft.
func (h *HallTV) SetToggle(b HallButton, on bool, wait func(i int)) (map[string]bool, bool, error) {
	st, err := h.Status()
	if err != nil {
		return nil, false, err
	}
	want := map[bool]int{true: 1, false: 0}[on]
	if ToggleState(st, b.Action) == want {
		return st, false, nil
	}
	if err := h.Action(b.Action); err != nil {
		return st, false, err
	}
	for i := 0; i < 5; i++ {
		if wait != nil {
			wait(i)
		}
		if st, err = h.Status(); err != nil {
			return nil, true, err
		}
		if ToggleState(st, b.Action) == want {
			return st, true, nil
		}
	}
	if ToggleState(st, b.Action) < 0 {
		return st, true, nil // Zustand nicht lesbar: Befehl ist gesendet
	}
	return st, true, fmt.Errorf("Hallen-TV hat nicht umgeschaltet (%s ist weiter %s)", b.Name, b.StateWord(!on))
}

func hallWait(i int) { time.Sleep(time.Duration(300+300*i) * time.Millisecond) }

// zuletzt bekannter Zustand (für das Menü am Symbol)
var hallCache struct {
	sync.Mutex
	speaker int // 1 an, 0 aus, -1 unbekannt
	states  map[string]bool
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
		hallCache.err, hallCache.speaker, hallCache.states = err.Error(), -1, nil
		return
	}
	hallCache.err = ""
	hallCache.states = st
	if on, known := SpeakerOn(st); known {
		hallCache.speaker = map[bool]int{true: 1, false: 0}[on]
	} else {
		hallCache.speaker = -1
	}
}

// hallAge: „gerade eben“, „vor 40 s“, „vor 3 Min.“, „vor 2 Std.“
func hallAge(d time.Duration) string {
	switch {
	case d < 5*time.Second:
		return "gerade eben"
	case d < time.Minute:
		return fmt.Sprintf("vor %d s", int(d.Seconds()))
	case d < time.Hour:
		return fmt.Sprintf("vor %d Min.", int(d.Minutes()))
	}
	return fmt.Sprintf("vor %d Std.", int(d.Hours()))
}

// hallStateText: Zeile für das Menü, z. B. „Sprecher ist AN (vor 12 s)“
func hallStateText() string {
	hallCache.Lock()
	defer hallCache.Unlock()
	if hallCache.at.IsZero() {
		return "Sprecher: wird abgefragt …"
	}
	ago := " (" + hallAge(time.Since(hallCache.at)) + ")"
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

// HallButton: eine Schaltfläche der Seite /service (Reihenfolge wie auf der Webseite)
type HallButton struct {
	ID      string // Kurzname für App/ESP (ohne Leerzeichen)
	Action  string // Wert für action=… (wie auf der Webseite)
	Toggle  bool   // Umschalter mit Zustand (grün = an, rot = aus)
	Confirm bool   // folgenreich: nur mit Bestätigung
	Name    string // Anzeige im Menü
	On, Off string // Zustandswörter (grün / rot)
}

var HallButtons = []HallButton{
	{"auto-off", "Auto Off", true, false, "Auto Off", "AKTIV", "INAKTIV"},
	{"auto-off-60", "Auto Off 60sek", true, false, "Auto Off 60 sek", "AKTIV", "INAKTIV"},
	{"sprecher", "Sprecher Off", true, false, "Sprecher", "AN", "AUS"},
	{"musik", "Musik Off", true, false, "Musik", "AN", "AUS"},
	{"caches", "Caches löschen", false, true, "Caches löschen", "", ""},
	{"restart-videodj", "Restart Videodj", false, true, "Restart Videodj", "", ""},
	{"restart-desktop", "Restart desktop", false, true, "Restart Desktop", "", ""},
	{"reboot", "Reboot", false, true, "Reboot", "", ""},
	{"tv-on", "TV On", false, false, "TV On", "", ""},
	{"tv-off", "TV Off", false, false, "TV Off", "", ""},
}

// StateWord: Zustand in Worten, z. B. „AN (grün)“
func (b HallButton) StateWord(on bool) string {
	if on {
		return b.On + " (grün)"
	}
	return b.Off + " (rot)"
}

// ActionWord: was ein Klick bewirkt
func (b HallButton) ActionWord(on bool) string {
	if b.On == "AN" {
		return map[bool]string{true: "ausschalten", false: "einschalten"}[on]
	}
	return map[bool]string{true: "deaktivieren", false: "aktivieren"}[on]
}

func HallButtonByID(id string) (HallButton, bool) {
	for _, b := range HallButtons {
		if b.ID == id {
			return b, true
		}
	}
	return HallButton{}, false
}

// ToggleState: 1 an (grün), 0 aus (rot), -1 nicht im Status
func ToggleState(st map[string]bool, action string) int {
	for k, v := range st {
		if strings.EqualFold(strings.TrimSpace(k), action) {
			if v {
				return 1
			}
			return 0
		}
	}
	return -1
}

// Press drückt eine Schaltfläche. Bei Umschaltern wird danach gewartet, bis der Zustand gewechselt hat.
func (h *HallTV) Press(b HallButton, wait func(i int)) (map[string]bool, error) {
	before := -1
	if b.Toggle {
		if st, err := h.Status(); err == nil {
			before = ToggleState(st, b.Action)
		}
	}
	if err := h.Action(b.Action); err != nil {
		return nil, err
	}
	var st map[string]bool
	var err error
	for i := 0; i < 5; i++ {
		if wait != nil {
			wait(i)
		}
		if st, err = h.Status(); err != nil {
			return nil, err
		}
		if !b.Toggle || before < 0 || ToggleState(st, b.Action) != before {
			break
		}
	}
	return st, nil
}

// hallTogglesJSON: {"auto-off":"on","sprecher":"off",…}
func hallTogglesJSON(st map[string]bool) string {
	var parts []string
	for _, b := range HallButtons {
		if !b.Toggle {
			continue
		}
		v := "unknown"
		switch ToggleState(st, b.Action) {
		case 1:
			v = "on"
		case 0:
			v = "off"
		}
		parts = append(parts, fmt.Sprintf("%q:%q", b.ID, v))
	}
	return "{" + strings.Join(parts, ",") + "}"
}
