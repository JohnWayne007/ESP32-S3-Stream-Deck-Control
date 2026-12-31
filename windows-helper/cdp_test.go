package main

import (
	"bufio"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"
)

// fakeCDP spielt das DevTools-Protokoll von ScoreIn nach
func fakeCDP(t *testing.T, answer func(expr string) string) (int, func()) {
	var srv *httptest.Server
	srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		host := strings.TrimPrefix(srv.URL, "http://")
		switch r.URL.Path {
		case "/json/version":
			io.WriteString(w, `{"Browser":"Chrome/140"}`)
		case "/json/list":
			fmt.Fprintf(w, `[{"type":"page","url":"file:///C:/Program%%20Files/ScoreIn%%20Studio/resources/app/dist/output.html","webSocketDebuggerUrl":"ws://%s/devtools/page/OUT"},
			{"type":"page","url":"file:///C:/Program%%20Files/ScoreIn%%20Studio/resources/app/dist/index.html#/output/abc","webSocketDebuggerUrl":"ws://%s/devtools/page/OUT2"},
			{"type":"page","url":"file:///C:/Program%%20Files/ScoreIn%%20Studio/resources/app/dist/index.html#/tablet/g1","webSocketDebuggerUrl":"ws://%s/devtools/page/TAB"},
			{"type":"page","url":"file:///C:/Program%%20Files/ScoreIn%%20Studio/resources/app/dist/index.html#/","webSocketDebuggerUrl":"ws://%s/devtools/page/MAIN"}]`, host, host, host, host)
		case "/devtools/page/MAIN":
			key := r.Header.Get("Sec-WebSocket-Key")
			h := sha1.Sum([]byte(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"))
			hj, _ := w.(http.Hijacker)
			c, brw, _ := hj.Hijack()
			defer c.Close()
			fmt.Fprintf(brw, "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: %s\r\n\r\n", base64.StdEncoding.EncodeToString(h[:]))
			brw.Flush()
			msg := readClientFrame(t, brw.Reader)
			var req struct {
				ID     int
				Params struct{ Expression string }
			}
			json.Unmarshal(msg, &req)
			// erst ein Ereignis, dann eine große Antwort (>64 KB, 127er-Länge)
			writeServerFrame(c, []byte(`{"method":"Runtime.consoleAPICalled","params":{}}`))
			writeServerFrame(c, []byte(fmt.Sprintf(`{"id":%d,"result":{"result":{"type":"object","value":%s}}}`, req.ID, answer(req.Params.Expression))))
			time.Sleep(50 * time.Millisecond)
		default:
			w.WriteHeader(404)
		}
	}))
	_, p, _ := net.SplitHostPort(strings.TrimPrefix(srv.URL, "http://"))
	port, _ := strconv.Atoi(p)
	return port, srv.Close
}

func readClientFrame(t *testing.T, br *bufio.Reader) []byte {
	var h [2]byte
	io.ReadFull(br, h[:])
	if h[1]&0x80 == 0 {
		t.Error("Client-Frame nicht maskiert")
	}
	n := uint64(h[1] & 0x7F)
	if n == 126 {
		var b [2]byte
		io.ReadFull(br, b[:])
		n = uint64(binary.BigEndian.Uint16(b[:]))
	} else if n == 127 {
		var b [8]byte
		io.ReadFull(br, b[:])
		n = binary.BigEndian.Uint64(b[:])
	}
	var m [4]byte
	io.ReadFull(br, m[:])
	p := make([]byte, n)
	io.ReadFull(br, p)
	for i := range p {
		p[i] ^= m[i%4]
	}
	return p
}

func writeServerFrame(c net.Conn, p []byte) {
	hdr := []byte{0x81}
	n := len(p)
	switch {
	case n < 126:
		hdr = append(hdr, byte(n))
	case n < 65536:
		hdr = append(hdr, 126, byte(n>>8), byte(n))
	default:
		var b [8]byte
		binary.BigEndian.PutUint64(b[:], uint64(n))
		hdr = append(append(hdr, 127), b[:]...)
	}
	c.Write(append(hdr, p...))
}

func TestCDPEvaluate(t *testing.T) {
	big := strings.Repeat("x", 70000)
	var got string
	port, stop := fakeCDP(t, func(expr string) string {
		got = expr
		return `{"ok":true,"id":"3f2b","label":"Heim gegen Gast","half":"20","pad":"` + big + `"}`
	})
	defer stop()
	if !CDPAvailable(port) {
		t.Fatal("nicht verfügbar")
	}
	raw, err := CDPEvaluate(port, GameScript("Heim", "Gast", 20), 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	var r GameResult
	json.Unmarshal(raw, &r)
	if !r.OK || r.ID != "3f2b" || r.Half != "20" || r.Label != "Heim gegen Gast" {
		t.Errorf("%+v", r)
	}
	if !strings.Contains(got, `halfMinutes: String(half)`) || !strings.Contains(got, `norm("Heim")`) || !strings.Contains(got, `half = 20`) {
		t.Errorf("Skript falsch: %.200s", got)
	}
	if CDPAvailable(1) {
		t.Error("Port 1 darf nicht verfügbar sein")
	}
}

type fakeScoreIn struct {
	started int
	quit    bool
	busy    bool
}

func (f *fakeScoreIn) StartGame(m int) error {
	if f.busy {
		return fmt.Errorf("läuft schon")
	}
	f.started = m
	return nil
}
func (f *fakeScoreIn) Quit() error            { f.quit = true; return nil }
func (f *fakeScoreIn) Focus() (string, error) { return "vorne", nil }
func (f *fakeScoreIn) Status() string         { return `{"state":"running"}` }

func TestScoreInCommands(t *testing.T) {
	s := NewServer(&fakeAudio{})
	s.cfg = DefaultConfig()
	s.cfg.Key = "k1234"
	k := map[string][]string{"key": {"k1234"}}
	if c, _ := s.Command("scorein/start", map[string][]string{"key": {"k1234"}, "min": {"20"}}, "127.0.0.1"); c != "501 Not Implemented" {
		t.Error(c)
	}
	f := &fakeScoreIn{}
	s.ScoreIn = f
	if c, b := s.Command("scorein/start", map[string][]string{"key": {"k1234"}, "min": {"25"}}, "127.0.0.1"); c != "202 Accepted" || f.started != 25 {
		t.Error(c, b)
	}
	if c, _ := s.Command("scorein/start", k, "127.0.0.1"); c != "400 Bad Request" {
		t.Error(c)
	}
	if c, _ := s.Command("scorein/start", map[string][]string{"key": {"falsch"}, "min": {"20"}}, "127.0.0.1"); c != "403 Forbidden" {
		t.Error(c)
	}
	f.busy = true
	if c, _ := s.Command("scorein/start", map[string][]string{"key": {"k1234"}, "min": {"20"}}, "127.0.0.1"); c != "409 Conflict" {
		t.Error(c)
	}
	if c, _ := s.Command("scorein/quit", k, "127.0.0.1"); c != "202 Accepted" || !f.quit {
		t.Error(c)
	}
	if c, b := s.Command("scorein/status", k, "127.0.0.1"); c != "200 OK" || !strings.Contains(b, `"state":"running"`) {
		t.Error(c, b)
	}
}

func TestIsStudioMain(t *testing.T) {
	base := "file:///C:/Program%20Files/ScoreIn%20Studio/resources/app/dist/index.html"
	for u, want := range map[string]bool{base: true, base + "#/": true, base + "#/spiele/x": true, base + "#/output/1": false,
		base + "#/tablet/g": false, base + "#/deck?token=1": false, "file:///x/dist/output.html": false} {
		if isStudioMain(u) != want {
			t.Errorf("%s: %v", u, !want)
		}
	}
}
