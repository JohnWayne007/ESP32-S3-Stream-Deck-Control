// Studio-API von ScoreIn Studio (ab 3.1, Add-on „Studio-API“): http://127.0.0.1:7710/api/v1
// Anmeldung mit API-Schlüssel (Authorization: Bearer …), Rechte read / write / control.
package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"time"
)

const DefaultAPIURL = "http://127.0.0.1:7710"

type StudioAPI struct {
	Base   string // z. B. http://127.0.0.1:7710 (ohne /api/v1)
	Key    string
	Client *http.Client
	Trace  func(line string) // optional: jede Anfrage und Antwort mitschreiben (Einzelschritte-Fenster)
}

func clip(s string, n int) string {
	s = strings.TrimSpace(s)
	if len([]rune(s)) > n {
		return string([]rune(s)[:n]) + " …"
	}
	return s
}

func maskKey(k string) string {
	if len(k) <= 4 {
		return "****"
	}
	return "****" + k[len(k)-4:]
}

func NewStudioAPI(base, key string) *StudioAPI {
	base = strings.TrimRight(strings.TrimSpace(base), "/")
	if base == "" {
		base = DefaultAPIURL
	}
	if !strings.Contains(base, "://") {
		base = "http://" + base
	}
	base = strings.TrimSuffix(base, "/api/v1")
	return &StudioAPI{Base: base, Key: strings.TrimSpace(key), Client: &http.Client{Timeout: 6 * time.Second}}
}

// APIError: Fehlerantwort der Studio-API ({"error":{"code","message"}}) oder Verbindungsfehler
type APIError struct {
	Status  int
	Code    string
	Message string
}

func (e *APIError) Error() string {
	if e.Message != "" {
		return e.Message
	}
	return fmt.Sprintf("Studio-API: %s (%d)", e.Code, e.Status)
}

// ErrAPIUnreachable: nichts antwortet unter der Adresse (ScoreIn zu oder API ausgeschaltet)
var ErrAPIUnreachable = errors.New("Studio-API nicht erreichbar – läuft ScoreIn und ist die API in den ScoreIn-Einstellungen eingeschaltet?")

func (a *StudioAPI) do(method, path string, body any, out any) error {
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, a.Base+"/api/v1"+path, rd)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+a.Key)
	req.Header.Set("Accept", "application/json")
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if a.Trace != nil {
		line := fmt.Sprintf("→ %s %s   (Authorization: Bearer %s)", method, req.URL.String(), maskKey(a.Key))
		if body != nil {
			b, _ := json.Marshal(body)
			line += "\n   Inhalt: " + clip(string(b), 400)
		}
		a.Trace(line)
	}
	resp, err := a.Client.Do(req)
	if err != nil {
		if a.Trace != nil {
			a.Trace("← keine Verbindung: " + err.Error())
		}
		return ErrAPIUnreachable
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if a.Trace != nil {
		a.Trace(fmt.Sprintf("← %s   %s", resp.Status, clip(string(raw), 600)))
	}
	if resp.StatusCode >= 300 {
		var e struct {
			Error struct {
				Code    string `json:"code"`
				Message string `json:"message"`
			} `json:"error"`
		}
		json.Unmarshal(raw, &e)
		ae := &APIError{Status: resp.StatusCode, Code: e.Error.Code, Message: e.Error.Message}
		switch {
		case resp.StatusCode == 401:
			ae.Message = "API-Schlüssel unbekannt oder entzogen – in den Helper-Einstellungen einen gültigen Schlüssel eintragen."
		case resp.StatusCode == 403 && ae.Message == "":
			ae.Message = "Der API-Schlüssel hat dafür keine Rechte."
		case ae.Message == "":
			ae.Message = fmt.Sprintf("Studio-API antwortet %d", resp.StatusCode)
		}
		return ae
	}
	if out != nil && len(raw) > 0 {
		if err := json.Unmarshal(raw, out); err != nil {
			return fmt.Errorf("Antwort der Studio-API unlesbar: %v", err)
		}
	}
	return nil
}

type APIStatus struct {
	APIVersion    string   `json:"apiVersion"`
	StudioVersion string   `json:"studioVersion"`
	Sports        []string `json:"sports"`
	Rights        []string `json:"rights"`
	ActiveGameID  *string  `json:"activeGameId"`
}

func (s APIStatus) Has(right string) bool {
	for _, r := range s.Rights {
		if r == right {
			return true
		}
	}
	return false
}

func (s APIStatus) Active() string {
	if s.ActiveGameID == nil {
		return ""
	}
	return *s.ActiveGameID
}

func (a *StudioAPI) Status() (APIStatus, error) {
	var s APIStatus
	err := a.do("GET", "/status", nil, &s)
	return s, err
}

type APIGame struct {
	ID             string            `json:"id"`
	Sport          string            `json:"sport"`
	HomeTeamID     string            `json:"homeTeamId"`
	AwayTeamID     *string           `json:"awayTeamId"`
	AwayTeamName   *string           `json:"awayTeamName"`
	ScheduledAt    string            `json:"scheduledAt"`
	Status         string            `json:"status"`
	Rules          map[string]string `json:"rules"`
	EffectiveRules map[string]any    `json:"effectiveRules"`
	IsOpen         bool              `json:"isOpen"`
}

// HalfMinutes: tatsächlich geltende Halbzeitdauer ("" = unbekannt)
func (g APIGame) HalfMinutes() string {
	if v, ok := g.EffectiveRules["halfMinutes"]; ok && v != nil {
		return fmt.Sprint(v)
	}
	return ""
}

type APITeam struct {
	ID         string `json:"id"`
	Name       string `json:"name"`
	TeamNumber *int   `json:"teamNumber"`
}

// listOf liest Listen-Antworten: entweder [...] oder {"items"|"data": [...]}
func listOf[T any](raw json.RawMessage) ([]T, error) {
	var arr []T
	if err := json.Unmarshal(raw, &arr); err == nil {
		return arr, nil
	}
	var obj map[string]json.RawMessage
	if err := json.Unmarshal(raw, &obj); err != nil {
		return nil, err
	}
	for _, k := range []string{"items", "data", "games", "hotkeys", "teams"} {
		if v, ok := obj[k]; ok {
			if err := json.Unmarshal(v, &arr); err == nil {
				return arr, nil
			}
		}
	}
	return nil, errors.New("Liste in der Antwort nicht gefunden")
}

func (a *StudioAPI) Game(id string) (APIGame, error) {
	var g APIGame
	err := a.do("GET", "/games/"+url.PathEscape(id), nil, &g)
	return g, err
}

func (a *StudioAPI) Teams() ([]APITeam, error) {
	var raw json.RawMessage
	if err := a.do("GET", "/teams?sport=handball", nil, &raw); err != nil {
		return nil, err
	}
	return listOf[APITeam](raw)
}

// GameChoice: Eintrag der Spiel-Auswahl
type GameChoice struct {
	ID          string `json:"id"`
	Label       string `json:"label"`
	Home        string `json:"home"`
	Away        string `json:"away"`
	ScheduledAt string `json:"scheduledAt"`
	Status      string `json:"status"`
	Half        string `json:"half"`
	IsOpen      bool   `json:"isOpen"`
}

// Games: alle nicht beendeten Handballspiele, nächstes zuerst
func (a *StudioAPI) Games() ([]GameChoice, error) {
	var raw json.RawMessage
	if err := a.do("GET", "/games?sport=handball&status=scheduled,live", nil, &raw); err != nil {
		return nil, err
	}
	games, err := listOf[APIGame](raw)
	if err != nil {
		return nil, err
	}
	teams, _ := a.Teams()
	name := map[string]string{}
	for _, t := range teams {
		n := t.Name
		if t.TeamNumber != nil && *t.TeamNumber > 1 {
			n = fmt.Sprintf("%s %d", n, *t.TeamNumber)
		}
		name[t.ID] = n
	}
	var out []GameChoice
	for _, g := range games {
		if g.Status == "finished" {
			continue
		}
		home := name[g.HomeTeamID]
		if home == "" {
			home = "?"
		}
		away := "?"
		if g.AwayTeamName != nil && *g.AwayTeamName != "" {
			away = *g.AwayTeamName
		} else if g.AwayTeamID != nil && name[*g.AwayTeamID] != "" {
			away = name[*g.AwayTeamID]
		}
		out = append(out, GameChoice{ID: g.ID, Home: home, Away: away, ScheduledAt: g.ScheduledAt, Status: g.Status,
			Half: g.HalfMinutes(), IsOpen: g.IsOpen, Label: home + " gegen " + away})
	}
	sortGames(out, time.Now())
	return out, nil
}

// sortGames: kommende Spiele zuerst (nächstes oben), danach vergangene (jüngstes oben)
func sortGames(g []GameChoice, now time.Time) {
	t := func(s string) time.Time { x, _ := time.Parse(time.RFC3339, s); return x }
	sort.SliceStable(g, func(i, j int) bool {
		a, b := t(g[i].ScheduledAt), t(g[j].ScheduledAt)
		fa, fb := !a.Before(now.Add(-3*time.Hour)), !b.Before(now.Add(-3*time.Hour))
		if fa != fb {
			return fa
		}
		if fa {
			return a.Before(b)
		}
		return a.After(b)
	})
}

// SetHalfMinutes setzt die Halbzeitdauer als eigene Regel des Spiels (übrige Regeln bleiben).
// Geht nur, solange das Spiel nicht in der Spielsteuerung geöffnet ist.
func (a *StudioAPI) SetHalfMinutes(g APIGame, half int) (APIGame, error) {
	rules := map[string]string{}
	for k, v := range g.Rules {
		rules[k] = v
	}
	rules["halfMinutes"] = fmt.Sprint(half)
	if g.ID == "" {
		return APIGame{}, errors.New("Spiel ohne Kennung")
	}
	var out APIGame
	err := a.do("PATCH", "/games/"+url.PathEscape(g.ID), map[string]any{"rules": rules}, &out)
	return out, err
}

type APIHotkey struct {
	ID        string  `json:"id"`
	Name      string  `json:"name"`
	Label     string  `json:"label"`
	Sport     string  `json:"sport"`
	Keys      *string `json:"keys"`
	Processes []struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	} `json:"processes"`
}

func (h APIHotkey) Title() string {
	if h.Name != "" {
		return h.Name
	}
	if h.Label != "" {
		return h.Label
	}
	return h.ID
}

func (a *StudioAPI) Hotkeys() ([]APIHotkey, error) {
	var raw json.RawMessage
	if err := a.do("GET", "/hotkeys?sport=handball", nil, &raw); err != nil {
		return nil, err
	}
	return listOf[APIHotkey](raw)
}

func (a *StudioAPI) TriggerHotkey(id string) error {
	return a.do("POST", "/live/hotkeys/"+url.PathEscape(id)+"/trigger", nil, nil)
}

// LiveState: Stand des Spiels, das in der Spielsteuerung geöffnet ist (GET /live)
type LiveState struct {
	GameID string `json:"gameId"`
	Game   *struct {
		Clock struct {
			Seconds int  `json:"seconds"`
			Running bool `json:"running"`
		} `json:"clock"`
	} `json:"game"`
}

// Running: läuft die Spieluhr des geöffneten Spiels?
func (l LiveState) Running() bool { return l.GameID != "" && l.Game != nil && l.Game.Clock.Running }

func (a *StudioAPI) Live() (LiveState, error) {
	var l LiveState
	err := a.do("GET", "/live", nil, &l)
	return l, err
}

// StopClock hält die Spieluhr des geöffneten Spiels an (Recht „control“).
func (a *StudioAPI) StopClock(gameID string) error {
	return a.do("POST", "/live/commands", map[string]any{"type": "clock.stop", "gameId": gameID}, nil)
}
