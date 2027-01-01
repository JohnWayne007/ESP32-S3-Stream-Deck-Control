// ScoreIn Studio beenden und mit Fernsteuer-Zugang (CDP) starten, Spiel öffnen
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"
)

var (
	pEnumWindows      = user32.NewProc("EnumWindows")
	pIsWindowVisible  = user32.NewProc("IsWindowVisible")
	pGetWindowLongPtr = user32.NewProc("GetWindowLongPtrW")
	pGetWindow        = user32.NewProc("GetWindow")
	pTerminateProcess = kernel32.NewProc("TerminateProcess")
)

type scoreIn struct {
	mu     sync.Mutex
	state  string // "" | "starting" | "quitting"
	last   string
	lastOK bool
	lastAt time.Time
}

var scorein = &scoreIn{}

// ---------- Prozesse ----------

func scoreInPIDs() map[uint32]bool {
	tab := map[uint32]procInfo{}
	snap, err := syscall.CreateToolhelp32Snapshot(syscall.TH32CS_SNAPPROCESS, 0)
	if err != nil {
		return map[uint32]bool{}
	}
	defer syscall.CloseHandle(snap)
	var pe syscall.ProcessEntry32
	pe.Size = uint32(unsafe.Sizeof(pe))
	for err = syscall.Process32First(snap, &pe); err == nil; err = syscall.Process32Next(snap, &pe) {
		tab[pe.ProcessID] = procInfo{ppid: pe.ParentProcessID, name: syscall.UTF16ToString(pe.ExeFile[:])}
	}
	return scoreInPIDsFrom(tab)
}

func processPath(pid uint32) string {
	h, _, _ := pOpenProcess.Call(0x1000, 0, uintptr(pid))
	if h == 0 {
		return ""
	}
	defer pCloseHandle.Call(h)
	buf := make([]uint16, 1024)
	n := uint32(len(buf))
	if r, _, _ := pQueryFullProcessImageNameW.Call(h, 0, uintptr(unsafe.Pointer(&buf[0])), uintptr(unsafe.Pointer(&n))); r == 0 {
		return ""
	}
	return syscall.UTF16ToString(buf[:n])
}

// findScoreInExe: eingestellter Pfad, laufendes ScoreIn oder übliche Installationsorte
func findScoreInExe(cfgPath string) (string, error) {
	var cand []string
	if cfgPath != "" {
		cand = append(cand, cfgPath)
	}
	for pid := range scoreInPIDs() {
		if p := processPath(pid); p != "" {
			cand = append(cand, p)
		}
	}
	for _, env := range []string{"ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"} {
		if d := os.Getenv(env); d != "" {
			cand = append(cand, filepath.Join(d, "ScoreIn Studio", scoreInExeName))
		}
	}
	if d := os.Getenv("LOCALAPPDATA"); d != "" {
		cand = append(cand, filepath.Join(d, "Programs", "ScoreIn Studio", scoreInExeName),
			filepath.Join(d, "Programs", "scorein-studio-v2", scoreInExeName))
	}
	for _, p := range cand {
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			return p, nil
		}
	}
	return "", errors.New("ScoreIn Studio nicht gefunden – Pfad in streamdeck-helper.ini bei scorein_path eintragen")
}

// mainWindows: sichtbare Hauptfenster von ScoreIn (Ausgabefenster der Videowand haben
// keinen Taskleisten-Eintrag = WS_EX_TOOLWINDOW bzw. einen Besitzer)
func scoreInMainWindows(pids map[uint32]bool) []uintptr {
	var out []uintptr
	cb := syscall.NewCallback(func(h, _ uintptr) uintptr {
		var pid uint32
		pGetWindowThreadProcessId.Call(h, uintptr(unsafe.Pointer(&pid)))
		if !pids[pid] {
			return 1
		}
		if v, _, _ := pIsWindowVisible.Call(h); v == 0 {
			return 1
		}
		ex, _, _ := pGetWindowLongPtr.Call(h, uintptr(0xFFFFFFEC)) // GWL_EXSTYLE (-20)
		owner, _, _ := pGetWindow.Call(h, 4)                       // GW_OWNER
		if ex&0x80 == 0 && owner == 0 {                            // kein WS_EX_TOOLWINDOW
			out = append(out, h)
		}
		return 1
	})
	pEnumWindows.Call(cb, 0)
	return out
}

func waitGone(d time.Duration) bool {
	end := time.Now().Add(d)
	for time.Now().Before(end) {
		if len(scoreInPIDs()) == 0 {
			return true
		}
		time.Sleep(300 * time.Millisecond)
	}
	return len(scoreInPIDs()) == 0
}

func killScoreIn() {
	for pid := range scoreInPIDs() {
		h, _, _ := pOpenProcess.Call(0x0001, 0, uintptr(pid)) // PROCESS_TERMINATE
		if h != 0 {
			pTerminateProcess.Call(h, 1)
			pCloseHandle.Call(h)
		}
	}
}

// quitScoreIn schließt ScoreIn wie über das X (inkl. Rückfrage von ScoreIn bei laufendem Spiel).
// interactive: bei Hängen nachfragen, ob hart beendet werden soll.
func quitScoreIn(interactive bool) error {
	pids := scoreInPIDs()
	if len(pids) == 0 {
		return nil
	}
	wins := scoreInMainWindows(pids)
	if len(wins) == 0 {
		// kein Fenster: übrig gebliebene Hintergrundprozesse (z.B. nach einem Absturz) –
		// sie würden einen Neustart blockieren (ScoreIn erlaubt nur eine Instanz)
		logf("ScoreIn läuft ohne Fenster (%d Hintergrundprozesse) – werden beendet", len(pids))
		killScoreIn()
		if waitGone(10 * time.Second) {
			return nil
		}
		return errors.New("übrig gebliebene ScoreIn-Prozesse ließen sich nicht beenden")
	}
	for _, h := range wins {
		postMsg(h, WM_CLOSE, 0, 0)
	}
	if waitGone(20 * time.Second) {
		return nil
	}
	if !interactive {
		return errors.New("ScoreIn hat sich nicht beendet – evtl. wartet ScoreIn am PC auf eine Bestätigung (laufendes Spiel)")
	}
	if msgBox(0, "ScoreIn hat sich nach 20 Sekunden nicht beendet.\n\nVielleicht wartet ScoreIn auf eine Bestätigung "+
		"(z.B. weil ein Spiel läuft) – dann bitte dort antworten.\n\nScoreIn jetzt hart beenden? "+
		"(Nicht gespeicherte Änderungen in ScoreIn gehen verloren.)", appTitle, MB_YESNO|MB_ICONWARNING) != IDYES {
		return errors.New("ScoreIn läuft weiter (abgebrochen)")
	}
	killScoreIn()
	if waitGone(10 * time.Second) {
		logf("ScoreIn hart beendet")
		return nil
	}
	return errors.New("ScoreIn ließ sich nicht beenden")
}

// restartQuit beendet ScoreIn für den Neustart ohne Rückfrage: erst wie über das X,
// nach 8 Sekunden (z.B. Rückfrage von ScoreIn wegen laufendem Spiel) hart.
func restartQuit() error {
	pids := scoreInPIDs()
	if wins := scoreInMainWindows(pids); len(wins) > 0 {
		for _, h := range wins {
			postMsg(h, WM_CLOSE, 0, 0)
		}
		if waitGone(8 * time.Second) {
			return nil
		}
		logf("ScoreIn beendet sich nicht von selbst – wird hart beendet")
	} else if len(pids) > 0 {
		logf("ScoreIn läuft ohne Fenster (%d Hintergrundprozesse) – werden beendet", len(pids))
	}
	killScoreIn()
	if waitGone(10 * time.Second) {
		return nil
	}
	return errors.New("ScoreIn ließ sich nicht beenden")
}

// freshStart: läuft ScoreIn (mit oder ohne Fenster), wird es ohne Rückfrage beendet;
// danach startet ScoreIn neu mit Fernsteuer-Zugang.
func freshStart(c Config) error {
	if len(scoreInPIDs()) > 0 {
		balloonKind("ScoreIn", "ScoreIn läuft – wird beendet und neu gestartet …", NIIF_INFO)
		if err := restartQuit(); err != nil {
			return err
		}
		time.Sleep(time.Second)
	}
	return startScoreIn(c)
}

func startScoreIn(c Config) error {
	exe, err := findScoreInExe(c.ScoreInPath)
	if err != nil {
		return err
	}
	cmd := exec.Command(exe, fmt.Sprintf("--remote-debugging-port=%d", c.CDPPort))
	cmd.Dir = filepath.Dir(exe)
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("ScoreIn konnte nicht gestartet werden: %v", err)
	}
	cmd.Process.Release()
	logf("ScoreIn gestartet: %s (Fernsteuer-Port %d)", exe, c.CDPPort)
	return nil
}

func waitReady(port int, d time.Duration) error {
	end := time.Now().Add(d)
	for time.Now().Before(end) {
		if CDPAvailable(port) {
			if v, err := CDPEvaluate(port, ReadyScript, 5*time.Second); err == nil && string(v) == "true" {
				return nil
			}
		}
		time.Sleep(time.Second)
	}
	return errors.New("ScoreIn ist nach 90 Sekunden nicht bereit (Anmeldung/Update-Dialog offen?)")
}

// ---------- Aufträge ----------

func (s *scoreIn) begin(state string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.state != "" {
		return fmt.Errorf("ScoreIn wird gerade schon %s", map[string]string{"starting": "gestartet", "quitting": "beendet"}[s.state])
	}
	s.state = state
	return nil
}

func (s *scoreIn) finish(ok bool, msg string) {
	s.mu.Lock()
	s.state, s.last, s.lastOK, s.lastAt = "", msg, ok, time.Now()
	s.mu.Unlock()
	finishStages(ok)
	logf("ScoreIn: %s", msg)
	kind := uint32(NIIF_INFO)
	if !ok {
		kind = NIIF_WARNING
	}
	balloonKind("ScoreIn", msg, kind)
}

// Quit (Stream Deck/HTTP): ohne Rückfrage
func (s *scoreIn) Quit() error { return s.quit(false) }

func (s *scoreIn) quit(interactive bool) error {
	if len(scoreInPIDs()) == 0 {
		return errors.New("ScoreIn läuft nicht")
	}
	if err := s.begin("quitting"); err != nil {
		return err
	}
	go func() {
		if err := quitScoreIn(interactive); err != nil {
			s.finish(false, err.Error())
			return
		}
		s.finish(true, "ScoreIn beendet")
	}()
	return nil
}

func (s *scoreIn) StartGame(half int) error { return s.startGame(half, false) }

// winHost: ScoreIn auf diesem PC für den Spielstart im API-Modus
type winHost struct{ c Config }

func (h winHost) CDPAvailable() bool { return len(scoreInPIDs()) > 0 && CDPAvailable(h.c.CDPPort) }
func (h winHost) Running() bool      { return len(scoreInPIDs()) > 0 }
func (h winHost) StartFresh() error  { return freshStart(h.c) }
func (h winHost) WaitReady(d time.Duration) error {
	return waitReady(h.c.CDPPort, d)
}
func (h winHost) Eval(js string, d time.Duration) (json.RawMessage, error) {
	return CDPEvaluate(h.c.CDPPort, js, d)
}
func (h winHost) Sleep(d time.Duration)  { time.Sleep(d) }
func (h winHost) Note(msg string)        { balloonKind("ScoreIn", msg, NIIF_INFO); logf("ScoreIn: %s", msg) }
func (h winHost) Log(f string, a ...any) { logf(f, a...) }

// ledStatus: Zustand der LED-Wand für „Prüfen“ in den Einstellungen
func ledStatus(addr string) (string, error) {
	n, err := NewNovastar(addr)
	if err != nil {
		return "", err
	}
	ws, err := n.wall()
	if err != nil {
		return "", err
	}
	black := 0
	for _, s := range ws {
		if s.FTB {
			black++
		}
	}
	if black > 0 {
		return fmt.Sprintf("VX400 erreichbar – LED-Wand ist gerade SCHWARZ (%d von %d Bildschirmen)", black, len(ws)), nil
	}
	return fmt.Sprintf("VX400 erreichbar – LED-Wand ist hell (%d Bildschirm%s)", len(ws), map[bool]string{true: "", false: "e"}[len(ws) == 1]), nil
}

// cdpGames: Spieleliste über den Fernsteuer-Port (Einstellungen, ohne Studio-API)
func cdpGames() ([]GameChoice, error) {
	c := srv.Config()
	if len(scoreInPIDs()) == 0 || !CDPAvailable(c.CDPPort) {
		return nil, errors.New("ScoreIn läuft nicht mit Fernsteuer-Port")
	}
	raw, err := CDPEvaluate(c.CDPPort, GamesScript, 15*time.Second)
	if err != nil {
		return nil, err
	}
	var g []GameChoice
	if err := json.Unmarshal(raw, &g); err != nil {
		return nil, err
	}
	return g, nil
}

// startGame: ScoreIn (falls nötig) mit Fernsteuer-Zugang neu starten, Spielzeit setzen, Spiel öffnen
func (s *scoreIn) startGame(half int, interactive bool) error {
	c := srv.Config()
	if err := s.begin("starting"); err != nil {
		return err
	}
	setStageHalf(half)
	go func() {
		defer setStage("")
		if c.APIMode() {
			msg, ok := RunAPIStart(winHost{c}, c, half, novaUnblack)
			s.finish(ok, msg)
			return
		}
		setStage("scorein")
		if err := freshStart(c); err != nil {
			s.finish(false, err.Error())
			return
		}
		if err := waitReady(c.CDPPort, 90*time.Second); err != nil {
			s.finish(false, err.Error())
			return
		}
		setHalf := half
		if !c.SetHalf {
			setHalf = 0
		}
		setStage("open")
		raw, err := CDPEvaluate(c.CDPPort, GameScriptID(c.GameID, c.GameHome, c.GameAway, setHalf), 20*time.Second)
		if err != nil {
			s.finish(false, "Spiel starten fehlgeschlagen: "+err.Error())
			return
		}
		var r GameResult
		json.Unmarshal(raw, &r)
		switch {
		case r.OK:
			okHalf := r.Half == fmt.Sprint(half) || !c.SetHalf
			msg := fmt.Sprintf("%s geöffnet, Spielzeit 2 × %s Min.", r.Label, r.Half)
			if !c.SetHalf {
				msg += " (Spielzeit nicht geändert)"
			} else if !okHalf {
				msg = fmt.Sprintf("%s geöffnet, aber ScoreIn meldet Spielzeit 2 × %s Min. statt %d", r.Label, r.Half, half)
			}
			if c.SetHalf {
				if okHalf {
					markStep("half", "ok")
				} else {
					markStep("half", "fail")
				}
			}
			time.Sleep(2 * time.Second) // Spielsteuerung und Ausgaben fertig laden lassen
			var extra []string
			if c.GameReset {
				setStage("reset")
				if f := resetGame(winHost{c}); f != "" {
					markStep("reset", "fail")
					extra, okHalf = append(extra, f), false
				} else {
					extra = append(extra, "Spiel zurückgesetzt")
				}
			}
			extra = append(extra, afterOpen(winHost{c}, c, novaUnblack)...)
			if len(extra) > 0 {
				msg += " · " + strings.Join(extra, " · ")
			}
			s.finish(okHalf, msg)
		case r.Error == "not-found":
			msg := fmt.Sprintf("Kein offenes Spiel „%s“ gefunden.", c.GameText())
			if len(r.Games) > 0 {
				msg += " Offene Spiele: " + strings.Join(r.Games, "; ")
			}
			s.finish(false, msg)
		default:
			s.finish(false, "Spiel starten fehlgeschlagen: "+r.Error)
		}
	}()
	return nil
}

func (s *scoreIn) Status() string {
	c := srv.Config()
	gh := GameHalf(c) // vor der Sperre: fragt ggf. die Studio-API
	s.mu.Lock()
	defer s.mu.Unlock()
	pids := scoreInPIDs()
	windows := len(scoreInMainWindows(pids))
	running := windows > 0
	remote := len(pids) > 0 && CDPAvailable(c.CDPPort)
	half := planHalf(s.state)
	plan, sk := StartPlan(c, half), stageKey(s.state)
	b, _ := json.Marshal(map[string]any{
		"running": running, "remote": remote, "busy": s.state,
		"processes": len(pids), "windows": windows,
		"last": s.last, "lastOk": s.lastOK, "lastAt": s.lastAt.Format(time.RFC3339),
		"game": c.GameText(), "mode": c.Mode,
		"plan": plan, "stage": sk, "stageText": StageNow(c, sk, half), "step": StageIndex(plan, sk), "steps": len(plan),
		"results": stageResults(), "gameHalf": gh,
	})
	return string(b)
}

// statusText für das Menü
func (s *scoreIn) statusText() string {
	s.mu.Lock()
	st := s.state
	s.mu.Unlock()
	switch st {
	case "starting":
		return "ScoreIn: wird gestartet …"
	case "quitting":
		return "ScoreIn: wird beendet …"
	}
	pids := scoreInPIDs()
	if len(pids) == 0 {
		return "ScoreIn: nicht gestartet"
	}
	if len(scoreInMainWindows(pids)) == 0 && !CDPAvailable(srv.Config().CDPPort) {
		return "ScoreIn: nur Hintergrundprozesse (ohne Fenster)"
	}
	if CDPAvailable(srv.Config().CDPPort) {
		return "ScoreIn: läuft (fernsteuerbar)"
	}
	return "ScoreIn: läuft (ohne Fernsteuerung)"
}

var (
	pIsIconic   = user32.NewProc("IsIconic")
	pKeybdEvent = user32.NewProc("keybd_event")
	pBringToTop = user32.NewProc("BringWindowToTop")
)

// Focus (Tablet-App „ScoreIn starten“): ScoreIn-Hauptfenster nach vorne holen und – wenn der
// Fernsteuer-Port offen ist und ein Spiel eingestellt ist – die Spielsteuerung dieses Spiels öffnen.
func (s *scoreIn) Focus() (string, error) {
	pids := scoreInPIDs()
	if len(pids) == 0 {
		return "", errors.New("ScoreIn läuft nicht – zuerst ein Spiel starten")
	}
	wins := scoreInMainWindows(pids)
	if len(wins) == 0 {
		return "", errors.New("kein ScoreIn-Fenster gefunden")
	}
	h := wins[0]
	if ic, _, _ := pIsIconic.Call(h); ic != 0 {
		pShowWindow.Call(h, 9) // SW_RESTORE
	}
	// Windows erlaubt SetForegroundWindow nur nach einer Eingabe: kurz ALT „drücken“
	pKeybdEvent.Call(0x12, 0, 0, 0)
	pKeybdEvent.Call(0x12, 0, 2, 0) // KEYEVENTF_KEYUP
	pSetForegroundWindow.Call(h)
	pBringToTop.Call(h)
	c := srv.Config()
	msg := "ScoreIn ist vorne"
	if c.GameID != "" && CDPAvailable(c.CDPPort) {
		if _, err := CDPEvaluate(c.CDPPort, OpenGameScript(c.GameID), 8*time.Second); err == nil {
			msg = "Spielsteuerung „" + c.GameText() + "“ geöffnet"
		} else {
			msg += " (Spielsteuerung nicht geöffnet: " + err.Error() + ")"
		}
	} else if c.GameID != "" {
		msg += " (Spielsteuerung bitte selbst öffnen – Fernsteuer-Port nicht offen)"
	}
	return msg, nil
}

func planHalf(state string) int {
	if state == "" {
		return 0
	}
	_, h := curStage()
	return h
}

func stageKey(state string) string {
	if state == "" {
		return ""
	}
	k, _ := curStage()
	return k
}
