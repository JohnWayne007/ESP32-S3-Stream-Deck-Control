// LED-Wand für App und ESP: der Helper fragt den VX400 ab und steuert ihn; App und ESP sprechen nur mit dem Helper.
//
//	GET /nova/status             -> {"ok":true,"nova":{...}}
//	GET /nova/preset?serial=N    -> Preset laden, danach Stand
//	GET /nova/black?on=1|0       -> Schwarz an/aus (ohne on: umschalten), danach Stand
//	GET /nova/mode?set=on|off|auto|next -> Modus der Taste „Schwarz“ (ab 3.1, siehe ledmode.go)
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

// NovaState: was App und ESP anzeigen
type NovaState struct {
	Configured bool         `json:"configured"`
	Reachable  bool         `json:"reachable"`
	Host       string       `json:"host"`
	Black      int          `json:"black"` // 1 schwarz, 0 hell, -1 unbekannt
	Presets    []NovaPreset `json:"presets"`
	Error      string       `json:"error,omitempty"`
	Age        int          `json:"age"` // Sekunden seit der Abfrage
	// ab Helper 3.1: Modus der Taste „Schwarz“ (on/off/auto) und „automatisch schwarz“ aus dem Helper
	Mode      string `json:"mode,omitempty"`
	AutoAvail bool   `json:"autoAvail"`
	AutoMin   int    `json:"autoMin,omitempty"`
	AutoLeft  int    `json:"autoLeft"` // Sekunden bis schwarz (nur bei auto), -1 = –, 0 = geschaltet
}

var novaSvc struct {
	sync.Mutex
	url   string
	dev   *Novastar
	state NovaState
	at    time.Time
}

// novaDevice: ein Gerät je Adresse (hält den Schlüssel des VX400 zwischen den Abfragen)
func novaDevice(addr string) (*Novastar, error) {
	if novaSvc.dev != nil && novaSvc.url == addr {
		return novaSvc.dev, nil
	}
	d, err := NewNovastar(addr)
	if err != nil {
		return nil, err
	}
	novaSvc.url, novaSvc.dev, novaSvc.at = addr, d, time.Time{}
	return d, nil
}

// NovaStatus: Stand der LED-Wand, höchstens maxAge alt
func NovaStatus(addr string, maxAge time.Duration) NovaState {
	novaSvc.Lock()
	defer novaSvc.Unlock()
	return novaStatusLocked(addr, maxAge)
}

func novaStatusLocked(addr string, maxAge time.Duration) NovaState {
	addr = strings.TrimSpace(addr)
	if addr == "" {
		return NovaState{Black: -1, Presets: []NovaPreset{}, Error: "keine Adresse des VX400 im Helper eingestellt"}
	}
	d, err := novaDevice(addr)
	if err != nil {
		return NovaState{Configured: true, Black: -1, Presets: []NovaPreset{}, Error: err.Error()}
	}
	if !novaSvc.at.IsZero() && time.Since(novaSvc.at) < maxAge {
		s := novaSvc.state
		s.Age = int(time.Since(novaSvc.at).Seconds())
		return s
	}
	s := NovaState{Configured: true, Host: d.Host, Black: -1, Presets: []NovaPreset{}}
	if ps, err := d.Presets(); err != nil {
		s.Error = err.Error()
		if len(novaSvc.state.Presets) > 0 && novaSvc.state.Host == d.Host {
			s.Presets = novaSvc.state.Presets // letzte bekannte Liste behalten (Tasten bleiben beschriftet)
			for i := range s.Presets {
				s.Presets[i].Active = false
			}
		}
	} else {
		s.Reachable, s.Presets = true, ps
		if b, err := d.Black(); err == nil {
			s.Black = b
		}
	}
	novaSvc.state, novaSvc.at = s, time.Now()
	return s
}

// NovaApply lädt das Preset mit der Nummer serial
func NovaApply(addr string, serial int) (NovaState, error) {
	novaSvc.Lock()
	defer novaSvc.Unlock()
	s := novaStatusLocked(addr, 3*time.Second)
	if !s.Reachable {
		return s, errors.New(nz(s.Error, "LED-Wand nicht erreichbar"))
	}
	for _, p := range s.Presets {
		if p.Serial == serial {
			if err := novaSvc.dev.ApplyPreset(p); err != nil {
				return s, err
			}
			time.Sleep(300 * time.Millisecond)
			novaSvc.at = time.Time{}
			return novaStatusLocked(addr, 0), nil
		}
	}
	return s, fmt.Errorf("Preset %d gibt es am VX400 nicht", serial)
}

// NovaBlack schaltet schwarz (on) bzw. hell; toggle = umschalten
func NovaBlack(addr string, on, toggle bool) (NovaState, error) {
	novaSvc.Lock()
	defer novaSvc.Unlock()
	s := novaStatusLocked(addr, 0)
	if !s.Reachable {
		return s, errors.New(nz(s.Error, "LED-Wand nicht erreichbar"))
	}
	if toggle {
		on = s.Black != 1
	}
	if err := novaSvc.dev.SetBlack(on); err != nil {
		novaSvc.at = time.Time{}
		return novaStatusLocked(addr, 0), err
	}
	novaSvc.at = time.Time{}
	return novaStatusLocked(addr, 0), nil
}

func nz(s, def string) string {
	if s != "" {
		return s
	}
	return def
}

func novaJSON(s NovaState) string {
	b, _ := json.Marshal(s)
	return string(b)
}

func (s *Server) novaCommand(path string, q url.Values, c Config, peer string) (string, string) {
	var st NovaState
	var err error
	switch path {
	case "nova/status":
		st = NovaStatus(c.NovaURL, 3*time.Second)
	case "nova/preset":
		n, e := strconv.Atoi(strings.TrimSpace(q.Get("serial")))
		if e != nil {
			return "400 Bad Request", jsonErr("serial fehlt oder ist keine Zahl")
		}
		st, err = NovaApply(c.NovaURL, n)
		s.Log("LED-Wand: Preset %d (von %s)%s", n, peer, errSuffix(err))
	case "nova/black": // ältere App/Firmware: schwarz = Modus „Aus“, hell = „Auto“ (wenn verfügbar) bzw. „An“
		v := strings.TrimSpace(q.Get("on"))
		want := map[string]string{"1": "off", "0": brightMode(c)}[v]
		if v == "" {
			if LedMode(c) == "off" {
				want = brightMode(c)
			} else {
				want = "off"
			}
		}
		st, err = ApplyLedMode(c, want)
		s.Log("LED-Wand: Schwarz %s (von %s)%s", map[string]string{"1": "an", "0": "aus", "": "umschalten"}[v], peer, errSuffix(err))
	case "nova/mode":
		v := strings.TrimSpace(q.Get("set"))
		st, err = ApplyLedMode(c, v)
		s.Log("LED-Wand: Modus %s → %s (von %s)%s", v, LedModeLabel(withMode(st, c)), peer, errSuffix(err))
	default:
		return "404 Not Found", jsonErr("unbekannter Befehl")
	}
	st = withMode(st, c)
	if err != nil {
		return "502 Bad Gateway", fmt.Sprintf(`{"ok":false,"error":%q,"nova":%s}`, err.Error(), novaJSON(st))
	}
	return "200 OK", `{"ok":true,"nova":` + novaJSON(st) + `}`
}
