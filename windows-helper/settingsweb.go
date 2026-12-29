// Einstellungen „ScoreIn-Steuerung“ als lokale Webseite (nur dieser PC, 127.0.0.1, zufälliger Port
// und geheimes Kennwort in der Adresse). Dort: Steuerungsart, API-Schlüssel, Spiel (Auswahlliste),
// Hotkey nach dem Spielstart (Ziehen & Ablegen), Black-Out-Optionen.
package main

import (
	"crypto/rand"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

//go:embed scorein-settings.html
var settingsHTML string

type SettingsWeb struct {
	Get      func() Config
	Save     func(Config) error
	CDPGames func() ([]GameChoice, error) // Spiele über den Fernsteuer-Port (ohne API)
	LED      func(addr string) (string, error)
	Log      func(format string, a ...any)

	mu    sync.Mutex
	token string
	addr  string
	ln    net.Listener
}

// URL startet den Server bei Bedarf und liefert die Adresse der Seite
func (s *SettingsWeb) URL() (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ln == nil {
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return "", err
		}
		b := make([]byte, 16)
		rand.Read(b)
		s.token, s.ln, s.addr = hex.EncodeToString(b), ln, ln.Addr().String()
		go (&http.Server{Handler: s, ReadHeaderTimeout: 10 * time.Second}).Serve(ln)
	}
	return "http://" + s.addr + "/" + s.token + "/", nil
}

func (s *SettingsWeb) Close() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ln != nil {
		s.ln.Close()
		s.ln = nil
	}
}

type webState struct {
	Mode          string `json:"mode"`
	APIURL        string `json:"apiUrl"`
	HasKey        bool   `json:"hasKey"`
	GameID        string `json:"gameId"`
	GameLabel     string `json:"gameLabel"`
	Home          string `json:"home"`
	Away          string `json:"away"`
	HotkeyID      string `json:"hotkeyId"`
	HotkeyName    string `json:"hotkeyName"`
	ClearBlackout bool   `json:"clearBlackout"`
	LedUnblack    bool   `json:"ledUnblack"`
	NovaURL       string `json:"novaUrl"`
	Version       string `json:"version"`
}

type webSave struct {
	webState
	APIKey   string `json:"apiKey"`   // leer = gespeicherten behalten
	ClearKey bool   `json:"clearKey"` // gespeicherten Schlüssel löschen
}

func stateOf(c Config) webState {
	return webState{Mode: c.Mode, APIURL: c.APIURL, HasKey: c.APIKey != "", GameID: c.GameID, GameLabel: c.GameLabel,
		Home: c.GameHome, Away: c.GameAway, HotkeyID: c.HotkeyID, HotkeyName: c.HotkeyName,
		ClearBlackout: c.ClearBlackout, LedUnblack: c.LedUnblack, NovaURL: c.NovaURL, Version: appVersion}
}

// ApplyWebSave übernimmt die Angaben der Seite in die Einstellungen und prüft sie
func ApplyWebSave(c Config, w webSave) (Config, error) {
	if w.Mode != "api" && w.Mode != "cdp" {
		return c, errors.New("Bitte die Art der Steuerung wählen.")
	}
	c.Mode = w.Mode
	c.APIURL = strings.TrimSpace(w.APIURL)
	if c.APIURL == "" {
		c.APIURL = DefaultAPIURL
	}
	if k := strings.TrimSpace(w.APIKey); k != "" {
		c.APIKey = k
	} else if w.ClearKey {
		c.APIKey = ""
	}
	c.GameID, c.GameLabel = strings.TrimSpace(w.GameID), strings.TrimSpace(w.GameLabel)
	if h := strings.TrimSpace(w.Home); h != "" {
		c.GameHome = h
	}
	if a := strings.TrimSpace(w.Away); a != "" {
		c.GameAway = a
	}
	c.HotkeyID, c.HotkeyName = strings.TrimSpace(w.HotkeyID), strings.TrimSpace(w.HotkeyName)
	if c.HotkeyID == "" {
		c.HotkeyName = ""
	}
	c.ClearBlackout, c.LedUnblack, c.NovaURL = w.ClearBlackout, w.LedUnblack, strings.TrimSpace(w.NovaURL)
	if c.Mode == "api" {
		if c.APIKey == "" {
			return c, errors.New("Für die Studio-API bitte den API-Schlüssel aus ScoreIn eintragen.")
		}
		if c.GameID == "" {
			return c, errors.New("Bitte das ScoreIn-Spiel aus der Liste wählen („Verbindung prüfen und laden“).")
		}
	}
	if c.LedUnblack && c.NovaURL == "" {
		return c, errors.New("Für die LED-Wand bitte die Adresse des VX400 eintragen.")
	}
	return c, c.Validate()
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func (s *SettingsWeb) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	token, addr := s.token, s.addr
	s.mu.Unlock()
	// nur unsere Adresse (Schutz gegen DNS-Rebinding) und nur mit Kennwort
	if r.Host != addr {
		http.Error(w, "verboten", 403)
		return
	}
	rest, ok := strings.CutPrefix(r.URL.Path, "/"+token+"/")
	if !ok || token == "" {
		http.Error(w, "Diese Seite über das Helper-Symbol öffnen: Einstellungen → ScoreIn-Steuerung.", 404)
		return
	}
	if r.Method == "POST" {
		if o := r.Header.Get("Origin"); o != "" && o != "http://"+addr {
			http.Error(w, "verboten", 403)
			return
		}
		if !strings.HasPrefix(r.Header.Get("Content-Type"), "application/json") {
			http.Error(w, "verboten", 403)
			return
		}
	}
	var body webSave
	if r.Method == "POST" {
		json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&body)
	}
	switch {
	case rest == "" && r.Method == "GET":
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'")
		io.WriteString(w, settingsHTML)
	case rest == "state" && r.Method == "GET":
		writeJSON(w, 200, stateOf(s.Get()))
	case rest == "load" && r.Method == "POST":
		writeJSON(w, 200, s.load(body))
	case rest == "led" && r.Method == "POST":
		if s.LED == nil {
			writeJSON(w, 200, map[string]any{"ok": false, "error": "nicht verfügbar"})
			return
		}
		msg, err := s.LED(body.NovaURL)
		if err != nil {
			writeJSON(w, 200, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		writeJSON(w, 200, map[string]any{"ok": true, "message": msg})
	case rest == "save" && r.Method == "POST":
		c, err := ApplyWebSave(s.Get(), body)
		if err == nil {
			err = s.Save(c)
		}
		if err != nil {
			writeJSON(w, 200, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		if s.Log != nil {
			s.Log("ScoreIn-Steuerung gespeichert: %s, Spiel %s, Hotkey %q, Black-Out aus: ScoreIn %v / LED-Wand %v",
				map[bool]string{true: "Studio-API", false: "Fernsteuer-Port"}[c.APIMode()], c.GameText(), c.HotkeyName, c.ClearBlackout, c.LedUnblack)
		}
		writeJSON(w, 200, map[string]any{"ok": true, "state": stateOf(c)})
	default:
		http.Error(w, "nicht gefunden", 404)
	}
}

type loadResult struct {
	OK       bool         `json:"ok"`
	Error    string       `json:"error,omitempty"`
	Source   string       `json:"source"`
	Version  string       `json:"version,omitempty"`
	Rights   []string     `json:"rights,omitempty"`
	Games    []GameChoice `json:"games"`
	Hotkeys  []hotkeyItem `json:"hotkeys"`
	HKError  string       `json:"hotkeyError,omitempty"`
	ActiveID string       `json:"activeId,omitempty"`
}

type hotkeyItem struct {
	ID        string   `json:"id"`
	Name      string   `json:"name"`
	Keys      string   `json:"keys"`
	Processes []string `json:"processes"`
}

// load: Spiele (und im API-Modus Hotkeys) für die Auswahl holen
func (s *SettingsWeb) load(b webSave) loadResult {
	c := s.Get()
	key := strings.TrimSpace(b.APIKey)
	if key == "" && !b.ClearKey {
		key = c.APIKey
	}
	if b.Mode == "api" {
		if key == "" {
			return loadResult{Error: "Bitte zuerst den API-Schlüssel eintragen."}
		}
		api := NewStudioAPI(b.APIURL, key)
		st, err := api.Status()
		if err != nil {
			return loadResult{Error: err.Error()}
		}
		games, err := api.Games()
		if err != nil {
			return loadResult{Error: "Spiele lesen: " + err.Error()}
		}
		res := loadResult{OK: true, Source: "api", Version: st.StudioVersion, Rights: st.Rights, Games: games, ActiveID: st.Active(), Hotkeys: []hotkeyItem{}}
		hks, err := api.Hotkeys()
		if err != nil {
			res.HKError = err.Error()
		}
		for _, h := range hks {
			it := hotkeyItem{ID: h.ID, Name: h.Title(), Processes: []string{}}
			if h.Keys != nil {
				it.Keys = *h.Keys
			}
			for _, p := range h.Processes {
				it.Processes = append(it.Processes, p.Name)
			}
			res.Hotkeys = append(res.Hotkeys, it)
		}
		return res
	}
	if s.CDPGames == nil {
		return loadResult{Error: "nicht verfügbar"}
	}
	games, err := s.CDPGames()
	if err != nil {
		return loadResult{Error: fmt.Sprintf("Spieleliste nur bei laufendem ScoreIn mit Fernsteuer-Port (Helper-Menü → ScoreIn → „ScoreIn starten“): %v", err)}
	}
	sortGames(games, time.Now())
	return loadResult{OK: true, Source: "cdp", Games: games, Hotkeys: []hotkeyItem{}}
}
