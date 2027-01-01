// LED-Wand (Novastar VX400): „Schwarz“ (FTB) ausschalten – über die Schnittstelle der
// Weboberfläche „unico“ (Port 19999), wie Tablet-App und ESP-Firmware.
//
//	Kopfzeilen jeder Anfrage: ip: <IP des VX400>, port: 8088, protocol: http
//	GET /unico/v1/node/open-detail -> {"code":0,"data":{"sn","startTime"}}
//	Authorization = JWT HS256 {"SN":sn}, Schlüssel = startTime
//	GET /unico/v1/preset -> Bildschirme der LED-Wand (screens[].guid in den Presets)
//	GET /unico/v1/screen/list-detail -> je Bildschirm "ftb":{"enable":0|1,"time":…}
//	Schalten: {"screenGuidList":[…],"ftb":{"enable":0,"time":…}} an POST /unico/v1/ucenter/screen/ftb,
//	sonst PUT /unico/v1/screen/ftb
package main

import (
	"bytes"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

const novaNodePort = "8088"

type Novastar struct {
	Host    string
	WebPort int
	Client  *http.Client
	mu      sync.Mutex
	token   string
	Trace   func(line string)
}

// NewNovastar nimmt die Adresse der Weboberfläche (z. B. http://10.20.10.76:19999/web/…) oder nur die IP
func NewNovastar(addr string) (*Novastar, error) {
	addr = strings.TrimSpace(addr)
	if addr == "" {
		return nil, errors.New("keine Adresse des VX400 eingestellt")
	}
	if !strings.Contains(addr, "://") {
		addr = "http://" + addr
	}
	u, err := url.Parse(addr)
	if err != nil || u.Hostname() == "" {
		return nil, fmt.Errorf("ungültige Adresse des VX400: %q", addr)
	}
	port := 19999
	if p := u.Port(); p != "" {
		if n, e := strconv.Atoi(p); e == nil && n > 0 && n < 65536 {
			port = n
		}
	}
	return &Novastar{Host: u.Hostname(), WebPort: port, Client: &http.Client{Timeout: 4 * time.Second}}, nil
}

func b64url(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }

func novaJWT(sn, start string) string {
	h := b64url([]byte(`{"alg":"HS256","typ":"JWT"}`))
	p, _ := json.Marshal(map[string]string{"SN": sn})
	msg := h + "." + b64url(p)
	m := hmac.New(sha256.New, []byte(start))
	m.Write([]byte(msg))
	return msg + "." + b64url(m.Sum(nil))
}

type novaResp struct {
	Code    int             `json:"code"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data"`
}

type novaCodeErr struct{ code int }

func (e novaCodeErr) Error() string { return fmt.Sprintf("VX400 meldet Fehler %d", e.code) }

func (n *Novastar) raw(method, path, auth string, body any) (novaResp, error) {
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, "http://"+net.JoinHostPort(n.Host, strconv.Itoa(n.WebPort))+path, rd)
	if err != nil {
		return novaResp{}, err
	}
	req.Header.Set("ip", n.Host)
	req.Header.Set("port", novaNodePort)
	req.Header.Set("protocol", "http")
	if auth != "" {
		req.Header.Set("Authorization", auth)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if n.Trace != nil {
		line := fmt.Sprintf("→ %s %s   (Kopfzeilen ip: %s, port: %s, protocol: http%s)", method, req.URL.String(), n.Host, novaNodePort,
			map[bool]string{true: ", Authorization: JWT", false: ""}[auth != ""])
		if body != nil {
			bb, _ := json.Marshal(body)
			line += "\n   Inhalt: " + clip(string(bb), 300)
		}
		n.Trace(line)
	}
	resp, err := n.Client.Do(req)
	if err != nil {
		if n.Trace != nil {
			n.Trace("← keine Verbindung: " + err.Error())
		}
		return novaResp{}, fmt.Errorf("VX400 (%s) nicht erreichbar", n.Host)
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if n.Trace != nil {
		n.Trace(fmt.Sprintf("← %s   %s", resp.Status, clip(string(b), 400)))
	}
	if resp.StatusCode == 404 {
		return novaResp{}, errors.New("Schnittstelle nicht gefunden")
	}
	var r novaResp
	if err := json.Unmarshal(b, &r); err != nil {
		return novaResp{}, fmt.Errorf("Antwort des VX400 unlesbar (HTTP %d)", resp.StatusCode)
	}
	if r.Code != 0 {
		return r, novaCodeErr{r.Code}
	}
	return r, nil
}

func (n *Novastar) fetchToken() (string, error) {
	r, err := n.raw("GET", "/unico/v1/node/open-detail", "", nil)
	if err != nil {
		return "", err
	}
	var d struct {
		SN        string `json:"sn"`
		StartTime any    `json:"startTime"`
	}
	json.Unmarshal(r.Data, &d)
	if d.SN == "" || d.StartTime == nil {
		return "", errors.New("VX400 liefert keine Seriennummer")
	}
	st := fmt.Sprint(d.StartTime)
	if f, ok := d.StartTime.(float64); ok {
		st = strconv.FormatFloat(f, 'f', -1, 64)
	}
	return novaJWT(d.SN, st), nil
}

// call: mit Schlüssel; bei abgelehntem Schlüssel (z. B. nach Neustart des VX400) einmal neu holen
func (n *Novastar) call(method, path string, body any) (novaResp, error) {
	for try := 0; try < 2; try++ {
		n.mu.Lock()
		tok := n.token
		n.mu.Unlock()
		if tok == "" {
			t, err := n.fetchToken()
			if err != nil {
				return novaResp{}, err
			}
			n.mu.Lock()
			n.token, tok = t, t
			n.mu.Unlock()
		}
		r, err := n.raw(method, path, tok, body)
		var ce novaCodeErr
		if err != nil && errors.As(err, &ce) && try == 0 {
			n.mu.Lock()
			n.token = ""
			n.mu.Unlock()
			continue
		}
		return r, err
	}
	return novaResp{}, errors.New("VX400 nimmt den Schlüssel nicht an")
}

// collect sucht rekursiv alle Objekte, für die keep true liefert
func collect(v any, keep func(map[string]any) bool, out *[]map[string]any) {
	switch x := v.(type) {
	case map[string]any:
		if keep(x) {
			*out = append(*out, x)
		}
		for _, c := range x {
			collect(c, keep, out)
		}
	case []any:
		for _, c := range x {
			collect(c, keep, out)
		}
	}
}

func str(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	return ""
}

func num(v any) int {
	switch x := v.(type) {
	case float64:
		return int(x)
	case string:
		n, _ := strconv.Atoi(x)
		return n
	}
	return 0
}

// wallScreens: Bildschirme, die in Presets vorkommen (die LED-Wand)
func (n *Novastar) wallScreens() (map[string]bool, error) {
	r, err := n.call("GET", "/unico/v1/preset", nil)
	if err != nil {
		return nil, err
	}
	var v any
	json.Unmarshal(r.Data, &v)
	walls := map[string]bool{}
	var presets []map[string]any
	collect(v, func(m map[string]any) bool { _, ok := m["screens"]; return ok }, &presets)
	for _, p := range presets {
		if arr, ok := p["screens"].([]any); ok {
			for _, s := range arr {
				if m, ok := s.(map[string]any); ok && str(m["guid"]) != "" {
					walls[str(m["guid"])] = true
				}
			}
		}
	}
	return walls, nil
}

type novaScreen struct {
	GUID string
	Type int
	FTB  bool
	Time int
}

func (n *Novastar) screens() ([]novaScreen, error) {
	r, err := n.call("GET", "/unico/v1/screen/list-detail", nil)
	if err != nil {
		return nil, err
	}
	var v any
	json.Unmarshal(r.Data, &v)
	var objs []map[string]any
	collect(v, func(m map[string]any) bool { _, ok := m["ftb"].(map[string]any); return ok }, &objs)
	var out []novaScreen
	for _, o := range objs {
		s := novaScreen{GUID: str(o["guid"]), Type: num(o["type"])}
		if id, ok := o["screenIdObj"].(map[string]any); ok {
			if g := str(id["guid"]); g != "" {
				s.GUID = g
			}
			if t := num(id["type"]); t != 0 {
				s.Type = t
			}
		}
		f := o["ftb"].(map[string]any)
		s.FTB, s.Time = num(f["enable"]) == 1, num(f["time"])
		if s.GUID != "" {
			out = append(out, s)
		}
	}
	return out, nil
}

// wall: Bildschirme der LED-Wand samt FTB-Zustand
func (n *Novastar) wall() ([]novaScreen, error) {
	walls, err := n.wallScreens()
	if err != nil {
		return nil, err
	}
	all, err := n.screens()
	if err != nil {
		return nil, err
	}
	var out []novaScreen
	for _, s := range all {
		if (len(walls) > 0 && walls[s.GUID]) || (len(walls) == 0 && s.Type != 8 && s.Type != 0) {
			out = append(out, s)
		}
	}
	if len(out) == 0 {
		return nil, errors.New("kein Bildschirm der LED-Wand gefunden")
	}
	return out, nil
}

// Unblack schaltet „Schwarz“ an der LED-Wand aus, falls es an ist. changed = es war schwarz.
func (n *Novastar) Unblack() (changed bool, err error) {
	ws, err := n.wall()
	if err != nil {
		return false, err
	}
	var guids []string
	t := 0
	for _, s := range ws {
		if s.FTB {
			guids = append(guids, s.GUID)
		}
		if s.Time > t {
			t = s.Time
		}
	}
	if len(guids) == 0 {
		return false, nil
	}
	body := map[string]any{"screenGuidList": guids, "ftb": map[string]any{"enable": 0, "time": t}}
	var last error
	for _, k := range []struct{ m, p string }{{"POST", "/unico/v1/ucenter/screen/ftb"}, {"PUT", "/unico/v1/screen/ftb"}} {
		if _, err := n.call(k.m, k.p, body); err != nil {
			last = err
			continue
		}
		time.Sleep(400 * time.Millisecond)
		now, err := n.wall()
		if err != nil {
			return true, err
		}
		black := false
		for _, s := range now {
			black = black || s.FTB
		}
		if !black {
			return true, nil
		}
		last = errors.New("VX400 hat nicht umgeschaltet")
	}
	if last != nil && strings.Contains(last.Error(), "nicht gefunden") {
		last = errors.New("VX400 nimmt den Befehl „Schwarz aus“ nicht an")
	}
	return true, last
}

// NovaPreset: ein Preset des VX400 (Reihenfolge = serial)
type NovaPreset struct {
	Serial  int    `json:"serial"`
	GUID    string `json:"guid"`
	Name    string `json:"name"`
	Active  bool   `json:"active"`
	effType int
	effTime int
}

// Presets liest alle Presets mit Namen; Active = läuft gerade auf der LED-Wand (currentRegion Bit 2).
func (n *Novastar) Presets() ([]NovaPreset, error) {
	r, err := n.call("GET", "/unico/v1/preset", nil)
	if err != nil {
		return nil, err
	}
	var d struct {
		List []map[string]any `json:"list"`
	}
	json.Unmarshal(r.Data, &d)
	var out []NovaPreset
	for _, m := range d.List {
		p := NovaPreset{Serial: num(m["serial"]), GUID: str(m["guid"]), Name: strings.TrimSpace(str(m["name"]))}
		if p.GUID == "" {
			continue
		}
		if p.Name == "" {
			p.Name = fmt.Sprintf("Preset %d", p.Serial)
		}
		p.Active = num(m["currentRegion"])&2 != 0
		if e, ok := m["switchEffect"].(map[string]any); ok {
			p.effType, p.effTime = num(e["type"]), num(e["time"])
		}
		out = append(out, p)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Serial < out[j].Serial })
	return out, nil
}

// ApplyPreset lädt ein Preset auf die LED-Wand (wie die Weboberfläche).
func (n *Novastar) ApplyPreset(p NovaPreset) error {
	body := map[string]any{
		"auxiliary": map[string]any{"keyFrame": map[string]any{"enable": 1},
			"switchEffect": map[string]any{"type": p.effType, "time": p.effTime}, "swapEnable": 1, "effect": map[string]any{"enable": 1}},
		"serial": p.Serial, "targetRegion": 2, "presetId": p.GUID,
	}
	_, err := n.call("POST", "/unico/v1/preset/apply", body)
	return err
}

// Black: LED-Wand schwarz (FTB)? 1 ja, 0 nein
func (n *Novastar) Black() (int, error) {
	ws, err := n.wall()
	if err != nil {
		return -1, err
	}
	for _, s := range ws {
		if s.FTB {
			return 1, nil
		}
	}
	return 0, nil
}

// SetBlack schaltet die LED-Wand schwarz (on) oder wieder hell und prüft danach.
func (n *Novastar) SetBlack(on bool) error {
	if !on {
		_, err := n.Unblack()
		return err
	}
	ws, err := n.wall()
	if err != nil {
		return err
	}
	var guids []string
	t := 0
	for _, s := range ws {
		guids = append(guids, s.GUID)
		if s.Time > t {
			t = s.Time
		}
	}
	body := map[string]any{"screenGuidList": guids, "ftb": map[string]any{"enable": 1, "time": t}}
	var last error
	for _, k := range []struct{ m, p string }{{"POST", "/unico/v1/ucenter/screen/ftb"}, {"PUT", "/unico/v1/screen/ftb"}} {
		if _, err := n.call(k.m, k.p, body); err != nil {
			last = err
			continue
		}
		time.Sleep(400 * time.Millisecond)
		if b, err := n.Black(); err == nil && b == 1 {
			return nil
		}
		last = errors.New("VX400 hat nicht umgeschaltet")
	}
	if last != nil && strings.Contains(last.Error(), "nicht gefunden") {
		last = errors.New("VX400 nimmt den Befehl „Schwarz“ nicht an")
	}
	return last
}
