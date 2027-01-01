// HTTP-Server - gleiche Befehle und Antworten wie streamdeck-helper.ps1
package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ScoreInControl steuert ScoreIn Studio (Windows: über CDP, Tests: Attrappe)
type ScoreInControl interface {
	StartGame(halfMinutes int) error // startet im Hintergrund, Fehler nur bei "läuft schon"
	Quit() error                     // beendet ScoreIn im Hintergrund
	Focus() (string, error)          // ScoreIn nach vorne holen und die Spielsteuerung öffnen
	Status() string                  // JSON-Objekt mit Zustand und letztem Ergebnis
}

// Audio kapselt die Windows-Lautstärke (unter Linux in den Tests ersetzt)
type Audio interface {
	Get() (vol int, muted bool, err error)
	SetVolume(v int) error
	SetMute(m bool) error
}

type Server struct {
	mu    sync.RWMutex
	cfg   Config
	audio Audio
	ln    net.Listener
	// ScoreIn-Steuerung (nil = nicht verfügbar)
	ScoreIn ScoreInControl
	// Rückmeldung an die Oberfläche (Symbol aktualisieren, Protokoll)
	OnCommand func(cmd, peer string, vol int, muted bool)
	HallWait  func(i int)          // Pause zwischen den Abfragen nach einem Hallen-TV-Befehl
	Save      func(c Config) error // Einstellungen speichern und übernehmen (für /config/set)
	Log       func(format string, a ...any)
}

func NewServer(a Audio) *Server {
	return &Server{audio: a, Log: func(string, ...any) {}, HallWait: hallWait}
}

func (s *Server) Config() Config {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg
}

// Start (oder Neustart bei geändertem Port) des Listeners
func (s *Server) Apply(c Config) error {
	s.mu.Lock()
	old := s.cfg
	s.cfg = c
	ln := s.ln
	s.mu.Unlock()
	if ln != nil && old.Port == c.Port {
		return nil
	}
	if ln != nil {
		ln.Close()
	}
	nl, err := net.Listen("tcp", fmt.Sprintf(":%d", c.Port))
	if err != nil {
		s.mu.Lock()
		s.ln = nil
		s.mu.Unlock()
		return err
	}
	s.mu.Lock()
	s.ln = nl
	s.mu.Unlock()
	go s.serve(nl)
	return nil
}

func (s *Server) Running() bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.ln != nil
}

func (s *Server) Close() {
	s.mu.Lock()
	if s.ln != nil {
		s.ln.Close()
		s.ln = nil
	}
	s.mu.Unlock()
}

func (s *Server) serve(ln net.Listener) {
	for {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		go s.handle(c)
	}
}

func isLocal(ip net.IP) bool {
	if ip.IsLoopback() {
		return true
	}
	if addrs, err := net.InterfaceAddrs(); err == nil {
		for _, a := range addrs {
			if n, ok := a.(*net.IPNet); ok && n.IP.Equal(ip) {
				return true
			}
		}
	}
	return false
}

func (s *Server) allowed(peer string) bool {
	ip := net.ParseIP(peer)
	if ip == nil {
		return false
	}
	c := s.Config()
	if c.AllowAll || isLocal(ip) {
		return true
	}
	for _, a := range c.Allowed {
		if p := net.ParseIP(a); p != nil && p.Equal(ip) {
			return true
		}
	}
	return false
}

func reply(conn net.Conn, code string, json string) {
	fmt.Fprintf(conn, "HTTP/1.1 %s\r\nContent-Type: application/json\r\nContent-Length: %d\r\n"+
		"Access-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n%s", code, len(json), json)
}

func jsonErr(msg string) string {
	return `{"ok":false,"error":"` + strings.ReplaceAll(msg, `"`, `'`) + `"}`
}

func clamp(v int) int {
	if v < 0 {
		return 0
	}
	if v > 100 {
		return 100
	}
	return v
}

func (s *Server) handle(conn net.Conn) {
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(5 * time.Second))
	host, _, _ := net.SplitHostPort(conn.RemoteAddr().String())
	if ip := net.ParseIP(host); ip != nil && ip.To4() != nil {
		host = ip.To4().String()
	}
	br := bufio.NewReader(conn)
	line, err := br.ReadString('\n')
	if err != nil && line == "" {
		return
	}
	// restliche Kopfzeilen lesen (sonst bricht manche Gegenseite die Verbindung als Fehler ab)
	for {
		h, err := br.ReadString('\n')
		if err != nil || strings.TrimSpace(h) == "" {
			break
		}
	}
	parts := strings.Fields(line)
	if len(parts) < 2 {
		reply(conn, "400 Bad Request", jsonErr("ungültige Anfrage"))
		return
	}
	if parts[0] == "OPTIONS" {
		fmt.Fprintf(conn, "HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET\r\nConnection: close\r\n\r\n")
		return
	}
	target := parts[1]
	rawPath, rawQuery, _ := strings.Cut(target, "?")
	path := strings.ToLower(strings.Trim(rawPath, "/"))
	q, _ := url.ParseQuery(rawQuery)
	if strings.HasPrefix(path, "halltv") || strings.HasPrefix(path, "nova/") {
		conn.SetDeadline(time.Now().Add(15 * time.Second)) // Hallen-TV liegt im Internet, VX400 schaltet langsam
	}
	code, body := s.Command(path, q, host)
	reply(conn, code, body)
}

// Command führt einen Befehl aus und liefert HTTP-Status und JSON (wie das PowerShell-Skript)
func (s *Server) Command(path string, q url.Values, peer string) (string, string) {
	if !s.allowed(peer) {
		s.Log("abgelehnt: %s von %s (nicht erlaubt)", path, peer)
		return "403 Forbidden", jsonErr("nicht erlaubt")
	}
	c := s.Config()
	if q.Get("key") != c.Key || c.Key == "" {
		s.Log("abgelehnt: %s von %s (falscher Schlüssel)", path, peer)
		return "403 Forbidden", jsonErr("falscher Schluessel")
	}
	noteClient(peer) // Tablet/ESP verbunden (für „LED-Wand automatisch schwarz“)
	if strings.HasPrefix(path, "scorein") {
		return s.scoreinCommand(path, q, peer)
	}
	if strings.HasPrefix(path, "halltv") {
		return s.hallCommand(path, q, c, peer)
	}
	if strings.HasPrefix(path, "nova/") {
		return s.novaCommand(path, q, c, peer)
	}
	if path == "config" || path == "config/set" {
		return s.configCommand(path, q, c, peer)
	}
	a := s.audio
	var err error
	switch path {
	case "status":
	case "mute":
		var m bool
		if _, m, err = a.Get(); err == nil {
			err = a.SetMute(!m)
		}
	case "down":
		var v int
		if v, _, err = a.Get(); err == nil {
			err = a.SetVolume(clamp(v - c.Step))
		}
	case "up":
		var v int
		if v, _, err = a.Get(); err == nil {
			if err = a.SetMute(false); err == nil {
				err = a.SetVolume(clamp(v + c.Step))
			}
		}
	case "max":
		if err = a.SetMute(false); err == nil {
			err = a.SetVolume(100)
		}
	case "set":
		v, e := strconv.Atoi(strings.TrimSpace(q.Get("v")))
		if e != nil {
			return "400 Bad Request", jsonErr("v fehlt oder ist keine Zahl")
		}
		err = a.SetVolume(clamp(v))
	default:
		return "404 Not Found", jsonErr("unbekannter Befehl")
	}
	if err != nil {
		s.Log("Fehler bei %s: %v", path, err)
		return "500 Internal Server Error", jsonErr(err.Error())
	}
	vol, muted, err := a.Get()
	if err != nil {
		return "500 Internal Server Error", jsonErr(err.Error())
	}
	if path != "status" {
		s.Log("%s von %s -> %d %%%s", path, peer, vol, map[bool]string{true: " (stumm)", false: ""}[muted])
	}
	if s.OnCommand != nil {
		s.OnCommand(path, peer, vol, muted)
	}
	return "200 OK", fmt.Sprintf(`{"ok":true,"volume":%d,"muted":%t}`, vol, muted)
}

// FetchFromESP lädt das Helper-Skript (/helper.ps1) aus dem Webinterface des ESP und liest
// daraus Schlüssel, Port und die IP des ESP ("Vom ESP importieren"). Geht mit jeder Firmware ab 2.7.
func FetchFromESP(addr string) (Config, error) {
	addr = strings.TrimSpace(addr)
	addr = strings.TrimPrefix(strings.TrimPrefix(addr, "http://"), "https://")
	addr = strings.TrimRight(addr, "/")
	if addr == "" {
		return Config{}, fmt.Errorf("Bitte die Adresse des ESP eintragen (IP oder streamdeck-bridge).")
	}
	hostport := addr
	if _, _, err := net.SplitHostPort(addr); err != nil {
		hostport = net.JoinHostPort(addr, "80")
	}
	conn, err := net.DialTimeout("tcp", hostport, 4*time.Second)
	if err != nil {
		return Config{}, fmt.Errorf("ESP unter „%s“ nicht erreichbar (%v). IP-Adresse des ESP eintragen – sie steht auf Taste 3 am Stream Deck.", addr, err)
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(8 * time.Second))
	fmt.Fprintf(conn, "GET /helper.ps1 HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", addr)
	br := bufio.NewReader(conn)
	status, err := br.ReadString('\n')
	if err != nil {
		return Config{}, fmt.Errorf("keine Antwort vom ESP")
	}
	if f := strings.Fields(status); len(f) < 2 || f[1] != "200" {
		return Config{}, fmt.Errorf("„%s“ liefert kein Helper-Skript (%s) – ist das wirklich der ESP?", addr, strings.TrimSpace(status))
	}
	chunked := false
	for {
		h, err := br.ReadString('\n')
		if err != nil {
			return Config{}, fmt.Errorf("Antwort des ESP unvollständig")
		}
		h = strings.TrimSpace(h)
		if h == "" {
			break
		}
		if k, v, ok := strings.Cut(h, ":"); ok && strings.EqualFold(strings.TrimSpace(k), "Transfer-Encoding") &&
			strings.Contains(strings.ToLower(v), "chunked") {
			chunked = true
		}
	}
	var body io.Reader = br
	if chunked {
		body = &chunkReader{r: br}
	}
	c, err := ParsePS1(body)
	if err != nil {
		return Config{}, err
	}
	// die IP des ESP steht im Skript bei $Allowed - für spätere Importe merken
	c.EspAddr = addr
	if len(c.Allowed) > 0 {
		c.EspAddr = c.Allowed[0]
	}
	return c, nil
}

// chunkReader dekodiert "Transfer-Encoding: chunked" (so sendet der ESP das Skript)
type chunkReader struct {
	r    *bufio.Reader
	left int
	done bool
}

func (c *chunkReader) Read(p []byte) (int, error) {
	if c.done {
		return 0, io.EOF
	}
	for c.left == 0 {
		line, err := c.r.ReadString('\n')
		if err != nil {
			return 0, err
		}
		line = strings.TrimSpace(line)
		if line == "" {
			continue // CRLF nach einem Block
		}
		if i := strings.IndexByte(line, ';'); i >= 0 {
			line = line[:i]
		}
		n, err := strconv.ParseInt(line, 16, 32)
		if err != nil {
			return 0, fmt.Errorf("ungültige Antwort des ESP")
		}
		if n == 0 {
			c.done = true
			return 0, io.EOF
		}
		c.left = int(n)
	}
	if len(p) > c.left {
		p = p[:c.left]
	}
	n, err := c.r.Read(p)
	c.left -= n
	return n, err
}

// ImportFile liest ein Helper-Skript (.ps1) oder eine Einstellungsdatei (.ini)
func ImportFile(path string, data []byte) (Config, error) {
	if strings.HasSuffix(strings.ToLower(path), ".ini") {
		c := Config{}
		ParseINI(strings.NewReader(string(data)), &c)
		if c.Key == "" || c.Port == 0 {
			return c, fmt.Errorf("In der Datei steht kein Schlüssel.")
		}
		return c, nil
	}
	return ParsePS1(strings.NewReader(string(data)))
}

// Befehle für ScoreIn: /scorein/start?min=20, /scorein/quit, /scorein/status
func (s *Server) scoreinCommand(path string, q url.Values, peer string) (string, string) {
	if s.ScoreIn == nil {
		return "501 Not Implemented", jsonErr("ScoreIn-Steuerung nicht verfügbar")
	}
	switch path {
	case "scorein/start":
		m, err := strconv.Atoi(strings.TrimSpace(q.Get("min")))
		if err != nil || m < 1 || m > 99 {
			return "400 Bad Request", jsonErr("min fehlt oder ist ungültig (Halbzeit in Minuten, z.B. 20)")
		}
		if err := s.ScoreIn.StartGame(m); err != nil {
			return "409 Conflict", jsonErr(err.Error())
		}
		s.Log("ScoreIn-Spiel 2 x %d Min angefordert von %s", m, peer)
		return "202 Accepted", fmt.Sprintf(`{"ok":true,"started":true,"halfMinutes":%d}`, m)
	case "scorein/quit":
		if err := s.ScoreIn.Quit(); err != nil {
			return "409 Conflict", jsonErr(err.Error())
		}
		s.Log("ScoreIn beenden angefordert von %s", peer)
		return "202 Accepted", `{"ok":true}`
	case "scorein/status":
		return "200 OK", `{"ok":true,"scorein":` + s.ScoreIn.Status() + `}`
	case "scorein/focus":
		msg, err := s.ScoreIn.Focus()
		if err != nil {
			return "409 Conflict", jsonErr(err.Error())
		}
		s.Log("ScoreIn nach vorne geholt (von %s): %s", peer, msg)
		return "200 OK", fmt.Sprintf(`{"ok":true,"message":%q}`, msg)
	}
	return "404 Not Found", jsonErr("unbekannter Befehl")
}

// Befehle für das Hallen-TV: /halltv/status, /halltv/sprecher-off, /halltv/sprecher-on,
// /halltv/press?id=auto-off|auto-off-60|sprecher|musik|caches|restart-videodj|restart-desktop|reboot|tv-on|tv-off
// (caches, restart-*, reboot nur mit &confirm=1)
// Antwort: {"ok":true,"halltv":{"speaker":"on"|"off"|"unknown","states":{"Sprecher Off":true,…}}}
func (s *Server) hallCommand(path string, q url.Values, c Config, peer string) (string, string) {
	h := NewHallTV(c.HallURL, c.HallToken)
	if h.Base == "" || h.Token == "" {
		return "501 Not Implemented", jsonErr(ErrHallNotConfigured.Error())
	}
	var st map[string]bool
	var err error
	switch path {
	case "halltv/status":
		st, err = h.Status()
		noteHall(st, err)
	case "halltv/press":
		b, found := HallButtonByID(strings.TrimSpace(q.Get("id")))
		if !found {
			return "400 Bad Request", jsonErr("id fehlt oder unbekannt")
		}
		if b.Confirm && q.Get("confirm") != "1" {
			return "428 Precondition Required", jsonErr("„" + b.Action + "“ braucht confirm=1")
		}
		st, err = h.Press(b, s.HallWait)
		s.Log("Hallen-TV: „%s“ (von %s)%s", b.Action, peer, errSuffix(err))
		noteHall(st, err)
	case "halltv/sprecher-off", "halltv/sprecher-on":
		on := path == "halltv/sprecher-on"
		var sent bool
		st, sent, err = h.SetSpeaker(on, s.HallWait)
		if sent {
			s.Log("Hallen-TV: Sprecher %s (von %s)%s", map[bool]string{true: "an", false: "aus"}[on], peer, errSuffix(err))
		}
		noteHall(st, err)
	default:
		return "404 Not Found", jsonErr("unbekannter Befehl")
	}
	if err != nil {
		s.Log("Hallen-TV %s: %v", path, err)
		return "502 Bad Gateway", jsonErr(err.Error())
	}
	return "200 OK", `{"ok":true,"halltv":` + hallJSON(st) + `}`
}

func hallJSON(st map[string]bool) string {
	speaker := "unknown"
	if on, known := SpeakerOn(st); known {
		speaker = map[bool]string{true: "on", false: "off"}[on]
	}
	b, _ := json.Marshal(st)
	return fmt.Sprintf(`{"speaker":%q,"toggles":%s,"states":%s}`, speaker, hallTogglesJSON(st), b)
}

func errSuffix(err error) string {
	if err != nil {
		return " – " + err.Error()
	}
	return ""
}
