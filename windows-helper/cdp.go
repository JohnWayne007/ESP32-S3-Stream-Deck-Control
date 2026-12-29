// Fernsteuerung von ScoreIn Studio über das Chrome DevTools Protocol (CDP).
// ScoreIn wird mit --remote-debugging-port=<Port> gestartet (nur 127.0.0.1);
// am Programm selbst wird nichts verändert.
package main

import (
	"bufio"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// httpGetLocal holt eine kleine JSON-Antwort von 127.0.0.1:<port><path>
func httpGetLocal(port int, path string, timeout time.Duration) ([]byte, error) {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), timeout)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(timeout))
	fmt.Fprintf(c, "GET %s HTTP/1.1\r\nHost: 127.0.0.1:%d\r\nConnection: close\r\n\r\n", path, port)
	br := bufio.NewReader(c)
	status, err := br.ReadString('\n')
	if err != nil {
		return nil, err
	}
	if f := strings.Fields(status); len(f) < 2 || f[1] != "200" {
		return nil, fmt.Errorf("Antwort %s", strings.TrimSpace(status))
	}
	length, chunked := -1, false
	for {
		h, err := br.ReadString('\n')
		if err != nil {
			return nil, err
		}
		h = strings.TrimSpace(h)
		if h == "" {
			break
		}
		k, v, _ := strings.Cut(h, ":")
		switch strings.ToLower(strings.TrimSpace(k)) {
		case "content-length":
			length, _ = strconv.Atoi(strings.TrimSpace(v))
		case "transfer-encoding":
			chunked = strings.Contains(strings.ToLower(v), "chunked")
		}
	}
	var r io.Reader = br
	if chunked {
		r = &chunkReader{r: br}
	} else if length >= 0 {
		r = io.LimitReader(br, int64(length))
	}
	return io.ReadAll(io.LimitReader(r, 4<<20))
}

type cdpTarget struct {
	Type  string `json:"type"`
	URL   string `json:"url"`
	Title string `json:"title"`
	WS    string `json:"webSocketDebuggerUrl"`
}

// CDPAvailable: läuft ScoreIn mit Fernsteuer-Zugang?
func CDPAvailable(port int) bool {
	_, err := httpGetLocal(port, "/json/version", 1500*time.Millisecond)
	return err == nil
}

// studioTarget sucht das Hauptfenster von ScoreIn (nicht die Ausgabefenster der Videowand)
func studioTarget(port int) (cdpTarget, error) {
	b, err := httpGetLocal(port, "/json/list", 3*time.Second)
	if err != nil {
		return cdpTarget{}, fmt.Errorf("ScoreIn-Fernsteuerung nicht erreichbar: %v", err)
	}
	var list []cdpTarget
	if err := json.Unmarshal(b, &list); err != nil {
		return cdpTarget{}, err
	}
	for _, t := range list {
		if t.Type == "page" && t.WS != "" && isStudioMain(t.URL) {
			return t, nil
		}
	}
	return cdpTarget{}, errors.New("Hauptfenster von ScoreIn nicht gefunden")
}

// isStudioMain: Hauptfenster von ScoreIn. Ab ScoreIn 3 laufen auch die Ausgabefenster (Videowand,
// #/output/…), das Tablet (#/tablet/…) und das mobile Deck (#/deck) über dieselbe index.html –
// die dürfen nie ferngesteuert werden (sonst zeigt z. B. die LED-Wand „Seite nicht gefunden“).
func isStudioMain(raw string) bool {
	u := strings.ReplaceAll(raw, "%20", " ")
	if !strings.Contains(u, "/dist/index.html") {
		return false
	}
	_, frag, _ := strings.Cut(u, "#")
	for _, p := range []string{"/output/", "/tablet/", "/deck", "/remote-ended"} {
		if strings.HasPrefix(frag, p) {
			return false
		}
	}
	return true
}

// CDPEvaluate führt JavaScript im Hauptfenster aus und liefert das Ergebnis als JSON
func CDPEvaluate(port int, expr string, timeout time.Duration) (json.RawMessage, error) {
	t, err := studioTarget(port)
	if err != nil {
		return nil, err
	}
	ws, err := wsDial(t.WS, 5*time.Second)
	if err != nil {
		return nil, err
	}
	defer ws.Close()
	ws.c.SetDeadline(time.Now().Add(timeout))
	req, _ := json.Marshal(map[string]any{
		"id": 1, "method": "Runtime.evaluate",
		"params": map[string]any{"expression": expr, "awaitPromise": true, "returnByValue": true},
	})
	if err := ws.WriteText(req); err != nil {
		return nil, err
	}
	for {
		msg, err := ws.Read()
		if err != nil {
			return nil, err
		}
		var resp struct {
			ID     int `json:"id"`
			Result struct {
				Result struct {
					Value json.RawMessage `json:"value"`
				} `json:"result"`
				Exception *struct {
					Text      string `json:"text"`
					Exception struct {
						Description string `json:"description"`
					} `json:"exception"`
				} `json:"exceptionDetails"`
			} `json:"result"`
			Error *struct {
				Message string `json:"message"`
			} `json:"error"`
		}
		if json.Unmarshal(msg, &resp) != nil || resp.ID != 1 {
			continue // Ereignisse ignorieren
		}
		if resp.Error != nil {
			return nil, errors.New(resp.Error.Message)
		}
		if e := resp.Result.Exception; e != nil {
			d := e.Exception.Description
			if d == "" {
				d = e.Text
			}
			return nil, fmt.Errorf("Fehler in ScoreIn: %s", firstLine(d))
		}
		return resp.Result.Result.Value, nil
	}
}

func firstLine(s string) string {
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		return s[:i]
	}
	return s
}

// ---------- minimaler WebSocket-Client (RFC 6455) ----------

type wsConn struct {
	c  net.Conn
	br *bufio.Reader
}

func wsDial(raw string, timeout time.Duration) (*wsConn, error) {
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "ws" {
		return nil, fmt.Errorf("ungültige Adresse %q", raw)
	}
	c, err := net.DialTimeout("tcp", u.Host, timeout)
	if err != nil {
		return nil, err
	}
	c.SetDeadline(time.Now().Add(timeout))
	key := make([]byte, 16)
	rand.Read(key)
	fmt.Fprintf(c, "GET %s HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"+
		"Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n", u.RequestURI(), u.Host, base64.StdEncoding.EncodeToString(key))
	br := bufio.NewReader(c)
	status, err := br.ReadString('\n')
	if err != nil {
		c.Close()
		return nil, err
	}
	if f := strings.Fields(status); len(f) < 2 || f[1] != "101" {
		c.Close()
		return nil, fmt.Errorf("WebSocket abgelehnt: %s", strings.TrimSpace(status))
	}
	for {
		h, err := br.ReadString('\n')
		if err != nil {
			c.Close()
			return nil, err
		}
		if strings.TrimSpace(h) == "" {
			break
		}
	}
	c.SetDeadline(time.Time{})
	return &wsConn{c: c, br: br}, nil
}

func (w *wsConn) Close() { w.c.Close() }

func (w *wsConn) writeFrame(op byte, p []byte) error {
	hdr := []byte{0x80 | op}
	n := len(p)
	switch {
	case n < 126:
		hdr = append(hdr, 0x80|byte(n))
	case n < 65536:
		hdr = append(hdr, 0x80|126, byte(n>>8), byte(n))
	default:
		hdr = append(hdr, 0x80|127)
		var b [8]byte
		binary.BigEndian.PutUint64(b[:], uint64(n))
		hdr = append(hdr, b[:]...)
	}
	mask := make([]byte, 4)
	rand.Read(mask)
	hdr = append(hdr, mask...)
	buf := make([]byte, n)
	for i := range p {
		buf[i] = p[i] ^ mask[i%4]
	}
	_, err := w.c.Write(append(hdr, buf...))
	return err
}

func (w *wsConn) WriteText(p []byte) error { return w.writeFrame(0x1, p) }

// Read liefert die nächste vollständige Text-/Binärnachricht
func (w *wsConn) Read() ([]byte, error) {
	var msg []byte
	for {
		var h [2]byte
		if _, err := io.ReadFull(w.br, h[:]); err != nil {
			return nil, err
		}
		fin, op := h[0]&0x80 != 0, h[0]&0x0F
		masked := h[1]&0x80 != 0
		n := uint64(h[1] & 0x7F)
		switch n {
		case 126:
			var b [2]byte
			if _, err := io.ReadFull(w.br, b[:]); err != nil {
				return nil, err
			}
			n = uint64(binary.BigEndian.Uint16(b[:]))
		case 127:
			var b [8]byte
			if _, err := io.ReadFull(w.br, b[:]); err != nil {
				return nil, err
			}
			n = binary.BigEndian.Uint64(b[:])
		}
		if n > 64<<20 {
			return nil, errors.New("Nachricht zu groß")
		}
		var mask [4]byte
		if masked {
			if _, err := io.ReadFull(w.br, mask[:]); err != nil {
				return nil, err
			}
		}
		p := make([]byte, n)
		if _, err := io.ReadFull(w.br, p); err != nil {
			return nil, err
		}
		if masked {
			for i := range p {
				p[i] ^= mask[i%4]
			}
		}
		switch op {
		case 0x8:
			return nil, errors.New("Verbindung von ScoreIn geschlossen")
		case 0x9:
			w.writeFrame(0xA, p)
			continue
		case 0xA:
			continue
		}
		msg = append(msg, p...)
		if fin {
			return msg, nil
		}
	}
}

// ---------- Spiel starten ----------

// GameScript sucht das (nicht beendete) Spiel heim gegen gast, setzt die Halbzeitlänge
// über ScoreIns eigene Speicherfunktion (games.game_meta.rules.halfMinutes) und
// öffnet die Spielseite wie der Knopf „Spiel streamen“ (#/spiele/<ID>).
func GameScript(home, away string, halfMinutes int) string {
	return GameScriptID("", home, away, halfMinutes)
}

// GameScriptID: wie GameScript, aber bevorzugt das in den Einstellungen ausgewählte Spiel (ID)
func GameScriptID(id, home, away string, halfMinutes int) string {
	h, _ := json.Marshal(home)
	a, _ := json.Marshal(away)
	gid, _ := json.Marshal(id)
	return `(async () => {
  const norm = s => String(s || '').trim().toLowerCase();
  const wantH = norm(` + string(h) + `), wantA = norm(` + string(a) + `), half = ` + strconv.Itoa(halfMinutes) + `;
  const db = window.studioDb;
  if (!db || !db.games) return { ok: false, error: 'ScoreIn ist noch nicht bereit' };
  const games = await db.games.list('handball');
  const teams = await db.teams.list('handball').catch(() => []);
  const team = id => teams.find(t => t.id === id) || {};
  const homeName = g => team(g.homeTeamId).name || '?';
  const awayName = g => g.awayTeamName || team(g.awayTeamId).name || '?';
  const label = g => homeName(g) + ' gegen ' + awayName(g);
  const open = games.filter(g => g.status !== 'finished');
  const byId = open.filter(g => g.id === ` + string(gid) + `);
  const hit = byId.length ? byId : open.filter(g =>
    [norm(homeName(g)), norm(team(g.homeTeamId).shortName)].includes(wantH) &&
    [norm(awayName(g)), norm(team(g.awayTeamId).shortName)].includes(wantA));
  if (!hit.length) return { ok: false, error: 'not-found', games: open.map(label).slice(0, 15) };
  const now = Date.now();
  hit.sort((x, y) => Math.abs(Date.parse(x.scheduledAt) - now) - Math.abs(Date.parse(y.scheduledAt) - now));
  const g = await db.games.get(hit[0].id);
  if (half > 0) {
    const meta = Object.assign({}, g.meta || {});
    delete meta.effectiveRules;
    meta.rules = Object.assign({}, meta.rules || {}, { halfMinutes: String(half) });
    await db.games.update(g.id, { meta });
  }
  const after = await db.games.get(g.id);
  const eff = after && after.meta && after.meta.effectiveRules ? after.meta.effectiveRules.halfMinutes : null;
  location.hash = '#/spiele/' + g.id;
  return { ok: true, id: g.id, label: label(g), half: eff, status: g.status, hadLiveState: !!g.liveState };
})()`
}

// ReadyScript prüft, ob ScoreIn fertig gestartet ist und auf die Datenbank zugreifen kann
const ReadyScript = `(async () => {
  try {
    if (!window.studioDb || !window.studioDb.games || document.readyState !== 'complete') return false;
    await window.studioDb.games.list('handball');
    return true;
  } catch (e) { return false; }
})()`

type GameResult struct {
	OK           bool     `json:"ok"`
	Error        string   `json:"error"`
	ID           string   `json:"id"`
	Label        string   `json:"label"`
	Half         string   `json:"half"`
	Status       string   `json:"status"`
	HadLiveState bool     `json:"hadLiveState"`
	Games        []string `json:"games"`
}

// LeaveGameScript verlässt die Spielsteuerung (ScoreIn meldet das Spiel dann als nicht mehr geöffnet,
// erst dann lässt die Studio-API Änderungen am Spiel zu)
const LeaveGameScript = `(() => { if (String(location.hash).startsWith('#/spiele/')) { location.hash = '#/'; return true; } return false; })()`

// OpenGameScript öffnet die Spielsteuerung eines Spiels wie der Knopf „Spiel streamen“
func OpenGameScript(id string) string {
	if strings.TrimSpace(id) == "" {
		return `(() => { throw new Error('keine Spiel-ID'); })()`
	}
	j, _ := json.Marshal("#/spiele/" + id)
	return `(() => { location.hash = ` + string(j) + `; return true; })()`
}

// ResetGameScript setzt das offene Spiel zurück (Stand, Uhr, Abschnitt, Ereignisse, Zähler) – wie der
// Knopf „Reset“ neben der Uhr in der Spielsteuerung samt Bestätigung „Zurücksetzen“. Die Studio-API
// kann das (noch) nicht. Wartet bis zu 10 s, bis die Spielsteuerung aufgebaut ist.
const ResetGameScript = `(async () => {
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const find = () => [...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Reset' && !b.closest('[role=alertdialog]'));
  let b = null;
  for (let i = 0; i < 50 && !b; i++) { if (String(location.hash).startsWith('#/spiele/')) b = find(); if (!b) await sleep(200); }
  if (!b) return { ok: false, error: 'no-button' };
  if (b.disabled) return { ok: false, error: 'locked' };
  b.click();
  for (let i = 0; i < 25; i++) {
    await sleep(120);
    const d = document.querySelector('[role=alertdialog]');
    const c = d && [...d.querySelectorAll('button')].reverse().find(x => /^(Zurücksetzen|Reset)$/.test(x.textContent.trim()));
    if (c) {
      c.click();
      for (let j = 0; j < 25 && document.querySelector('[role=alertdialog]'); j++) await sleep(100);
      return { ok: true };
    }
  }
  return { ok: false, error: 'no-confirm' };
})()`

type ResetResult struct {
	OK    bool   `json:"ok"`
	Error string `json:"error"`
}

// BlackoutOffScript schaltet das Black-Out aller ScoreIn-Ausgaben aus (nur die, bei denen es an ist)
const BlackoutOffScript = `(async () => {
  const o = window.studioApi && window.studioApi.output;
  if (!o || !o.visual || !o.visual.listStates) return { ok: false, error: 'unsupported' };
  const st = await o.visual.listStates();
  let cleared = 0;
  for (const s of st || []) if (s && s.blackout) { await o.visual.setBlackout(s.outputId, false); cleared++; }
  return { ok: true, cleared, total: (st || []).length };
})()`

type BlackoutResult struct {
	OK      bool   `json:"ok"`
	Error   string `json:"error"`
	Cleared int    `json:"cleared"`
	Total   int    `json:"total"`
}

// GamesScript: nicht beendete Spiele für die Auswahl in den Einstellungen (ohne Studio-API)
const GamesScript = `(async () => {
  const db = window.studioDb;
  if (!db || !db.games) return [];
  const games = await db.games.list('handball');
  const teams = await db.teams.list('handball').catch(() => []);
  const team = id => teams.find(t => t.id === id) || {};
  const tn = t => (t.name || '?') + (t.teamNumber > 1 ? ' ' + t.teamNumber : '');
  return games.filter(g => g.status !== 'finished').map(g => {
    const home = team(g.homeTeamId).name || '?';
    const away = g.awayTeamName || team(g.awayTeamId).name || '?';
    const eff = g.meta && g.meta.effectiveRules ? g.meta.effectiveRules.halfMinutes : (g.meta && g.meta.rules ? g.meta.rules.halfMinutes : '');
    return { id: g.id, home, away, label: tn(team(g.homeTeamId)) + ' gegen ' + (g.awayTeamName || (g.awayTeamId ? tn(team(g.awayTeamId)) : '?')),
      scheduledAt: g.scheduledAt, status: g.status, half: eff ? String(eff) : '' };
  });
})()`
