// Stream-Deck-Helper für Windows: Symbol im Infobereich, nimmt Lautstärke-Befehle vom
// ESP32-Stream-Deck-Dock und von der Tablet-App an (gleiche Befehle wie streamdeck-helper.ps1).
package main

import (
	"crypto/rand"
	"fmt"
	"os"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unsafe"
)

const appTitle = "Stream-Deck-Helper"

const (
	wmTray        = WM_APP + 1
	wmRefresh     = WM_APP + 2
	wmShowSetting = WM_APP + 3
	wmEspResult   = WM_APP + 4
	wmImportDone  = WM_APP + 5
	wmBalloon     = WM_APP + 6

	idTimerState = 1
	idTimerRetry = 2

	cmdMute = 10 + iota
	cmdDown
	cmdUp
	cmdMax
	cmdSettings
	cmdAutostart
	cmdNotifyAll
	cmdNotifyWarn
	cmdNotifyOff
	cmdFirewall
	cmdLog
	cmdQuit
	cmdImportEsp
	cmdImportFile
)

var (
	srv        *Server
	audio      *winAudio
	trayHwnd   uintptr
	taskbarMsg uint32
	iconOn     uintptr
	iconMute   uintptr
	iconOff    uintptr
	stateMu    sync.Mutex
	lastVol    = -1
	lastMuted  bool
	lastErr    string
	shownIcon  uintptr
	portBusy   bool
)

func init() { runtime.LockOSThread() }

func main() {
	h, _, _ := pGetModuleHandleW.Call(0)
	hInstance = h

	// nur einmal starten - eine zweite Instanz öffnet die Einstellungen der ersten
	_, _, e := pCreateMutexW.Call(0, 0, uintptr(unsafe.Pointer(u16("Local\\StreamDeckHelper"))))
	if e == syscall.Errno(ERROR_ALREADY_EXISTS) {
		if !takeOverRunning() {
			return
		}
	}

	cfg, found := LoadConfig()
	openLog()
	logf("Start %s %s, Einstellungen: %s (%s)", appTitle, appVersion, cfgPath, map[bool]string{true: "vorhanden", false: "neu"}[found])
	if replacedExe != "" {
		logf("Vorherigen Helper beendet: %s", replacedExe)
	}

	small := sysMetric(SM_CXSMICON)
	iconOn, iconMute, iconOff = loadIcon(1, small), loadIcon(2, small), loadIcon(3, small)

	audio = newWinAudio()
	srv = NewServer(audio)
	srv.Log = logf
	srv.ScoreIn = scorein
	srv.Save = func(c Config) error {
		if err := SaveConfig(c); err != nil {
			return err
		}
		return srv.Apply(c)
	}
	srv.OnCommand = func(cmd, peer string, vol int, muted bool) {
		stateMu.Lock()
		lastVol, lastMuted, lastErr = vol, muted, ""
		stateMu.Unlock()
		postMsg(trayHwnd, wmRefresh, 0, 0)
	}

	createTrayWindow()
	addTrayIcon()

	// Autostart-Eintrag nachziehen, falls die .exe verschoben wurde
	if p := AutostartPath(); p != "" && !strings.EqualFold(strings.Trim(p, `"`), exePath()) {
		SetAutostart(true)
	}

	if !cfg.Asked {
		firstRun(&cfg)
	}
	startServer(cfg)
	go func() { // Hallen-TV-Zustand aktuell halten (für das Menü am Symbol)
		for {
			hallRefresh(true)
			novaRefresh()
			autoBlackTick(srv.Config(), func(addr string) error { _, err := NovaBlack(addr, true, false); return err },
				func(msg string) { logf("%s", msg); balloonKind("LED-Wand", msg, NIIF_INFO) })
			time.Sleep(30 * time.Second)
		}
	}()
	if cfg.Key == "" {
		// noch nicht eingerichtet: Einstellungen öffnen (Schlüssel wie im ESP und in der Tablet-App)
		showSettings("Bitte den Schlüssel eintragen (derselbe wie im ESP und in der Tablet-App) und speichern.")
	}
	pSetTimer.Call(trayHwnd, idTimerState, 2000, 0)
	refreshState()

	var m MSG
	for {
		r, _, _ := pGetMessageW.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(r) <= 0 {
			break
		}
		if settingsHwnd != 0 {
			if r, _, _ := pIsDialogMessageW.Call(settingsHwnd, uintptr(unsafe.Pointer(&m))); r != 0 {
				continue
			}
		}
		pTranslateMessage.Call(uintptr(unsafe.Pointer(&m)))
		pDispatchMessageW.Call(uintptr(unsafe.Pointer(&m)))
	}
	removeTrayIcon()
	srv.Close()
	logf("Beendet")
}

func firstRun(cfg *Config) {
	if msgBox(0, "Soll der Stream-Deck-Helper automatisch mit Windows starten?\n\n"+
		"(Lässt sich später über das Symbol neben der Uhr ändern.)", appTitle, MB_YESNO|MB_ICONQUESTION) == IDYES {
		if err := SetAutostart(true); err != nil {
			msgBox(0, err.Error(), appTitle, MB_ICONWARNING)
		}
	}
	if !FirewallRuleExists() {
		if msgBox(0, "Damit der ESP und das Tablet den Helper erreichen, muss er in der Windows-Firewall "+
			"freigegeben werden.\n\nJetzt freigeben? Windows fragt dafür einmal nach Administratorrechten.",
			appTitle, MB_YESNO|MB_ICONQUESTION) == IDYES {
			if err := AddFirewallRule(trayHwnd); err != nil {
				logf("Firewall-Freigabe abgebrochen: %v", err)
			} else {
				logf("Firewall-Regel angelegt")
			}
		}
	}
	cfg.Asked = true
	if err := SaveConfig(*cfg); err != nil {
		logf("Einstellungen speichern: %v", err)
	}
}

func startServer(c Config) {
	err := srv.Apply(c)
	if err != nil {
		if !portBusy {
			logf("Port %d nicht verfügbar: %v", c.Port, err)
			balloon("Port belegt", fmt.Sprintf("Port %d wird schon benutzt – läuft noch das PowerShell-Skript? "+
				"Bitte beenden; der Helper versucht es alle 10 Sekunden erneut.", c.Port), NIIF_WARNING)
		}
		portBusy = true
		pSetTimer.Call(trayHwnd, idTimerRetry, 10000, 0)
	} else {
		if portBusy {
			balloon("Bereit", fmt.Sprintf("Der Helper nimmt jetzt Befehle auf Port %d an.", c.Port), NIIF_INFO)
		}
		portBusy = false
		logf("Nimmt Befehle auf Port %d an, erlaubt: %s", c.Port, allowedText(c))
	}
	updateTray()
}

func allowedText(c Config) string {
	if c.AllowAll {
		return "alle Geräte im Netz"
	}
	if len(c.Allowed) == 0 {
		return "nur dieser PC"
	}
	return strings.Join(c.Allowed, ", ") + " und dieser PC"
}

// ---------- Fenster für das Symbol ----------

func createTrayWindow() {
	cls := u16("StreamDeckHelperTray")
	wc := WNDCLASSEX{
		WndProc:   syscall.NewCallback(trayProc),
		Instance:  hInstance,
		ClassName: cls,
		Icon:      loadIcon(1, sysMetric(SM_CXICON)),
	}
	wc.Size = uint32(unsafe.Sizeof(wc))
	pRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))
	trayHwnd, _, _ = pCreateWindowExW.Call(0, uintptr(unsafe.Pointer(cls)), uintptr(unsafe.Pointer(u16(appTitle))),
		0, 0, 0, 0, 0, 0, 0, hInstance, 0)
	r, _, _ := pRegisterWindowMessageW.Call(uintptr(unsafe.Pointer(u16("TaskbarCreated"))))
	taskbarMsg = uint32(r)
}

func nid() NOTIFYICONDATA {
	n := NOTIFYICONDATA{HWnd: trayHwnd, UID: 1}
	n.CbSize = uint32(unsafe.Sizeof(n))
	return n
}

func addTrayIcon() {
	n := nid()
	n.UFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP
	n.UCallbackMessage = wmTray
	n.HIcon = iconOff
	shownIcon = iconOff
	copyU16(n.SzTip[:], appTitle)
	pShellNotifyIconW.Call(NIM_ADD, uintptr(unsafe.Pointer(&n)))
}

func removeTrayIcon() {
	n := nid()
	pShellNotifyIconW.Call(NIM_DELETE, uintptr(unsafe.Pointer(&n)))
}

func balloon(title, text string, kind uint32) {
	if srv != nil && !NotifyAllowed(srv.Config(), kind != NIIF_INFO) {
		return // im Menü „Meldungen neben der Uhr“ abgeschaltet (Protokoll schreibt weiter)
	}
	n := nid()
	n.UFlags = NIF_INFO
	copyU16(n.SzInfoTitle[:], title)
	copyU16(n.SzInfo[:], text)
	n.DwInfoFlags = kind
	pShellNotifyIconW.Call(NIM_MODIFY, uintptr(unsafe.Pointer(&n)))
}

func stateText() string {
	stateMu.Lock()
	defer stateMu.Unlock()
	if lastErr != "" {
		return "Ton: " + lastErr
	}
	if lastVol < 0 {
		return "Lautstärke: –"
	}
	if lastMuted {
		return fmt.Sprintf("Lautstärke %d %% · STUMM", lastVol)
	}
	return fmt.Sprintf("Lautstärke %d %%", lastVol)
}

func updateTray() {
	c := srv.Config()
	stateMu.Lock()
	icon := iconOn
	if lastMuted {
		icon = iconMute
	}
	if portBusy || lastErr != "" || c.Key == "" {
		icon = iconOff
	}
	stateMu.Unlock()
	tip := appTitle + "\n"
	switch {
	case portBusy:
		tip += fmt.Sprintf("Port %d belegt!", c.Port)
	case c.Key == "":
		tip += "kein Schlüssel – bitte einrichten"
	default:
		tip += fmt.Sprintf("Port %d · %s", c.Port, stateText())
	}
	n := nid()
	n.UFlags = NIF_ICON | NIF_TIP
	n.HIcon = icon
	shownIcon = icon
	copyU16(n.SzTip[:], tip)
	pShellNotifyIconW.Call(NIM_MODIFY, uintptr(unsafe.Pointer(&n)))
}

var outBusy int32
var outMissingLogged string

// findPreferred sucht das bevorzugte Gerät (zuerst per ID, sonst per Name)
func findPreferred(c Config, list []AudioDevice) *AudioDevice {
	for i := range list {
		if c.OutID != "" && list[i].ID == c.OutID {
			return &list[i]
		}
	}
	for i := range list {
		if c.OutName != "" && list[i].Name == c.OutName {
			return &list[i]
		}
	}
	return nil
}

// enforceOutput stellt das bevorzugte Ausgabegerät wieder her, falls Windows umgestellt wurde
func enforceOutput() {
	c := srv.Config()
	if c.OutID == "" && c.OutName == "" {
		return
	}
	if !atomic.CompareAndSwapInt32(&outBusy, 0, 1) {
		return
	}
	go func() {
		defer atomic.StoreInt32(&outBusy, 0)
		list, def, err := audio.Devices()
		if err != nil {
			return
		}
		p := findPreferred(c, list)
		if p == nil {
			if outMissingLogged != c.OutName {
				logf("Bevorzugtes Ausgabegerät „%s“ ist nicht angeschlossen – warte darauf", c.OutName)
				outMissingLogged = c.OutName
			}
			return
		}
		outMissingLogged = ""
		if p.ID == def {
			return
		}
		from := def
		for _, d := range list {
			if d.ID == def {
				from = d.Name
			}
		}
		if err := audio.SetDefault(p.ID); err != nil {
			logf("Zurückschalten auf „%s“ fehlgeschlagen: %v", p.Name, err)
			return
		}
		logf("Ausgabe war „%s“ – zurück auf „%s“ gestellt", from, p.Name)
		balloonAsync("Ausgabe zurückgestellt", "Wieder auf „"+p.Name+"“ (war: "+from+").")
		refreshState()
	}()
}

var pendingBalloon struct {
	sync.Mutex
	title, text string
	kind        uint32
}

func balloonAsync(title, text string) { balloonKind(title, text, NIIF_INFO) }

func balloonKind(title, text string, kind uint32) {
	pendingBalloon.Lock()
	pendingBalloon.title, pendingBalloon.text, pendingBalloon.kind = title, text, kind
	pendingBalloon.Unlock()
	postMsg(trayHwnd, wmBalloon, 0, 0)
}

// Lautstärke abfragen (auch Änderungen, die am PC selbst gemacht wurden)
func refreshState() {
	go func() {
		v, m, err := audio.Get()
		stateMu.Lock()
		if err != nil {
			lastErr = err.Error()
		} else {
			lastVol, lastMuted, lastErr = v, m, ""
		}
		stateMu.Unlock()
		postMsg(trayHwnd, wmRefresh, 0, 0)
	}()
}

func localCommand(cmd string) {
	go func() {
		c := srv.Config()
		srv.Command(cmd, map[string][]string{"key": {c.Key}}, "127.0.0.1")
		refreshState()
	}()
}

func addItem(m uintptr, flags uint32, id int, text string) {
	pAppendMenuW.Call(m, uintptr(flags), uintptr(id), uintptr(unsafe.Pointer(u16(text))))
}

func showMenu() {
	c := srv.Config()
	m, _, _ := pCreatePopupMenu.Call()
	head := fmt.Sprintf("%s %s – Port %d", appTitle, appVersion, c.Port)
	if portBusy {
		head = fmt.Sprintf("%s – Port %d BELEGT", appTitle, c.Port)
	}
	addItem(m, MF_GRAYED, 1, head)
	addItem(m, MF_GRAYED, 2, stateText())
	if s := autoBlackText(c, time.Now()); s != "" {
		addItem(m, MF_GRAYED, 3, s) // Restzeit bis „LED-Wand automatisch schwarz“
	}
	addItem(m, MF_SEPARATOR, 0, "")
	addOutputMenu(m)
	addNovaMenu(m)
	addHallMenu(m)
	addItem(m, MF_SEPARATOR, 0, "")
	addItem(m, MF_STRING, cmdSettings, "Einstellungen …")
	var chk uint32
	if AutostartPath() != "" {
		chk = MF_CHECKED
	}
	addItem(m, MF_STRING|chk, cmdAutostart, "Mit Windows starten")
	addNotifyMenu(m, c)
	addItem(m, MF_STRING, cmdFirewall, "Windows-Firewall freigeben …")
	addItem(m, MF_STRING, cmdLog, "Protokoll öffnen")
	addItem(m, MF_SEPARATOR, 0, "")
	addItem(m, MF_STRING, cmdQuit, "Beenden")
	pSetMenuDefaultItem.Call(m, cmdSettings, 0)

	var pt POINT
	pGetCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	pSetForegroundWindow.Call(trayHwnd)
	cmd, _, _ := pTrackPopupMenu.Call(m, TPM_RETURNCMD|TPM_NONOTIFY|TPM_RIGHTBUTTON, uintptr(pt.X), uintptr(pt.Y), 0, trayHwnd, 0)
	postMsg(trayHwnd, WM_NULL, 0, 0)
	pDestroyMenu.Call(m)
	onCommand(int(cmd))
}

const (
	cmdSIQuit     = 300
	cmdSIStart    = 301
	cmdSISettings = 302
	cmdSIGame     = 310 // + Halbzeitminuten
)

// openScoreInSettings: ScoreIn-Steuerung steht im Einstellungsfenster (rechte Spalte)
func openScoreInSettings() { showSettings("") }

var gameHalves = []int{15, 20, 25, 30}

func addScoreInMenu(m uintptr) {
	c := srv.Config()
	sub, _, _ := pCreatePopupMenu.Call()
	addItem(sub, MF_GRAYED, 0, scorein.statusText())
	addItem(sub, MF_SEPARATOR, 0, "")
	games, _, _ := pCreatePopupMenu.Call()
	for _, h := range gameHalves {
		addItem(games, MF_STRING, cmdSIGame+h, fmt.Sprintf("2 × %d Min.", h))
	}
	pAppendMenuW.Call(sub, MF_POPUP, games, uintptr(unsafe.Pointer(u16(fmt.Sprintf("ScoreIn mit Spiel „%s“ starten", c.GameText())))))
	addItem(sub, MF_STRING, cmdSIStart, "ScoreIn starten (ohne Spiel)")
	addItem(sub, MF_STRING, cmdSIQuit, "ScoreIn beenden")
	addItem(sub, MF_SEPARATOR, 0, "")
	addItem(sub, MF_STRING, cmdSISettings, "ScoreIn-Steuerung einstellen …")
	pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16("ScoreIn"))))
}

func scoreInMenuCommand(cmd int) bool {
	switch {
	case cmd == cmdSIQuit:
		if err := scorein.quit(true); err != nil {
			balloonKind("ScoreIn", err.Error(), NIIF_WARNING)
		}
	case cmd == cmdSISettings:
		openScoreInSettings()
	case cmd == cmdSIStart:
		go func() {
			if err := freshStart(srv.Config()); err != nil {
				balloonKind("ScoreIn", err.Error(), NIIF_WARNING)
			}
		}()
	case cmd > cmdSIGame && cmd <= cmdSIGame+45:
		if err := scorein.startGame(cmd-cmdSIGame, true); err != nil {
			balloonKind("ScoreIn", err.Error(), NIIF_WARNING)
		}
	default:
		return false
	}
	return true
}

const cmdOutNone = 200
const cmdOutFirst = 201

var menuDevices []AudioDevice

func addOutputMenu(m uintptr) {
	c := srv.Config()
	list, def, err := audio.Devices()
	menuDevices = list
	sub, _, _ := pCreatePopupMenu.Call()
	title := "Ausgabegerät: Windows entscheidet"
	if c.OutName != "" {
		title = "Ausgabegerät: " + c.OutName
	}
	if err != nil {
		addItem(sub, MF_GRAYED, 0, "Geräte nicht lesbar: "+err.Error())
	}
	pref := findPreferred(c, list)
	for i, d := range list {
		var fl uint32 = MF_STRING
		if pref != nil && pref.ID == d.ID {
			fl |= MF_CHECKED
		}
		name := d.Name
		if d.ID == def {
			name += "   (gerade aktiv)"
		}
		addItem(sub, fl, cmdOutFirst+i, name)
	}
	if c.OutName != "" && pref == nil {
		addItem(sub, MF_GRAYED|MF_CHECKED, 0, c.OutName+"   (nicht angeschlossen)")
	}
	addItem(sub, MF_SEPARATOR, 0, "")
	var fl uint32 = MF_STRING
	if c.OutName == "" && c.OutID == "" {
		fl |= MF_CHECKED
	}
	addItem(sub, fl, cmdOutNone, "Keine Vorgabe (Windows entscheidet)")
	pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16(title))))
}

// setPreferredOutput speichert die Vorgabe und schaltet sofort um
func setPreferredOutput(d *AudioDevice) {
	c := srv.Config()
	if d == nil {
		c.OutID, c.OutName = "", ""
		logf("Bevorzugtes Ausgabegerät: keine Vorgabe")
	} else {
		c.OutID, c.OutName = d.ID, d.Name
		logf("Bevorzugtes Ausgabegerät: %s", d.Name)
	}
	if err := SaveConfig(c); err != nil {
		msgBox(trayHwnd, "Einstellungen konnten nicht gespeichert werden:\n"+err.Error(), appTitle, MB_ICONERROR)
	}
	srv.Apply(c)
	enforceOutput()
}

func onCommand(cmd int) {
	switch cmd {
	case cmdMute:
		localCommand("mute")
	case cmdDown:
		localCommand("down")
	case cmdUp:
		localCommand("up")
	case cmdMax:
		localCommand("max")
	case cmdSettings:
		showSettings("")
	case cmdNotifyAll, cmdNotifyWarn, cmdNotifyOff:
		c := srv.Config()
		c.Notify = map[int]string{cmdNotifyAll: "all", cmdNotifyWarn: "warn", cmdNotifyOff: "off"}[cmd]
		if err := SaveConfig(c); err != nil {
			msgBox(trayHwnd, "Speichern fehlgeschlagen: "+err.Error(), appTitle, MB_ICONERROR)
		} else {
			srv.Apply(c)
			logf("Meldungen neben der Uhr: %s", notifyNames[c.Notify])
			balloon("Meldungen", "Meldungen neben der Uhr: "+notifyNames[c.Notify], NIIF_INFO)
		}
	case cmdAutostart:
		on := AutostartPath() == ""
		if err := SetAutostart(on); err != nil {
			msgBox(trayHwnd, err.Error(), appTitle, MB_ICONERROR)
		} else {
			logf("Autostart %s", map[bool]string{true: "ein", false: "aus"}[on])
		}
	case cmdFirewall:
		if FirewallRuleExists() {
			msgBox(trayHwnd, "Die Firewall-Regel „"+fwRuleName+"“ ist bereits vorhanden.\n\n"+
				"Erreicht der ESP den Helper trotzdem nicht: Schlüssel, Port und erlaubte Geräte in den Einstellungen prüfen.",
				appTitle, MB_ICONINFORMATION)
		} else if err := AddFirewallRule(trayHwnd); err != nil {
			msgBox(trayHwnd, "Firewall-Freigabe abgebrochen oder fehlgeschlagen.", appTitle, MB_ICONWARNING)
		}
	case cmdLog:
		logMu.Lock()
		if logFile != nil {
			logFile.Sync()
		}
		logMu.Unlock()
		shellExecute(trayHwnd, "open", logPath(), "", SW_SHOWNORMAL)
	case cmdQuit:
		pDestroyWindow.Call(trayHwnd)
	case cmdImportEsp:
		importFromESP(false)
	case cmdImportFile:
		importFromFile(trayHwnd)
	case cmdOutNone:
		setPreferredOutput(nil)
	default:
		if scoreInMenuCommand(cmd) || hallMenuCommand(cmd) || novaMenuCommand(cmd) {
			return
		}
		if i := cmd - cmdOutFirst; cmd >= cmdOutFirst && i < len(menuDevices) {
			d := menuDevices[i]
			setPreferredOutput(&d)
		}
	}
}

func trayProc(hwnd uintptr, msg uint32, wp, lp uintptr) uintptr {
	switch msg {
	case wmTray:
		switch lp & 0xFFFF {
		case WM_LBUTTONUP, WM_RBUTTONUP:
			showMenu()
		case WM_LBUTTONDBLCLK:
			showSettings("")
		}
		return 0
	case wmRefresh:
		updateTray()
		return 0
	case wmShowSetting:
		showSettings("")
		return 0
	case wmImportDone:
		importDone()
		return 0
	case wmBalloon:
		pendingBalloon.Lock()
		t, x, k := pendingBalloon.title, pendingBalloon.text, pendingBalloon.kind
		pendingBalloon.Unlock()
		if k == 0 {
			k = NIIF_INFO
		}
		balloon(t, x, k)
		return 0
	case WM_TIMER:
		switch wp {
		case idTimerState:
			refreshState()
			enforceOutput()
		case idTimerRetry:
			if portBusy {
				startServer(srv.Config())
			}
			if !portBusy {
				killTimer(hwnd, idTimerRetry)
			}
		}
		return 0
	case WM_DESTROY:
		pPostQuitMessage.Call(0)
		return 0
	}
	if taskbarMsg != 0 && msg == taskbarMsg {
		// Explorer wurde neu gestartet -> Symbol neu anlegen
		addTrayIcon()
		updateTray()
		return 0
	}
	r, _, _ := pDefWindowProcW.Call(hwnd, uintptr(msg), wp, lp)
	return r
}

var (
	pKillTimer                  = user32.NewProc("KillTimer")
	pGetWindowThreadProcessId   = user32.NewProc("GetWindowThreadProcessId")
	pOpenProcess                = kernel32.NewProc("OpenProcess")
	pCloseHandle                = kernel32.NewProc("CloseHandle")
	pQueryFullProcessImageNameW = kernel32.NewProc("QueryFullProcessImageNameW")
	pSleep                      = kernel32.NewProc("Sleep")
)

func findTray() uintptr {
	w, _, _ := pFindWindowW.Call(uintptr(unsafe.Pointer(u16("StreamDeckHelperTray"))), 0)
	return w
}

func windowExe(w uintptr) string {
	var pid uint32
	pGetWindowThreadProcessId.Call(w, uintptr(unsafe.Pointer(&pid)))
	h, _, _ := pOpenProcess.Call(0x1000, 0, uintptr(pid)) // PROCESS_QUERY_LIMITED_INFORMATION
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

// Läuft der Helper schon? Gleiche .exe -> deren Einstellungen öffnen und selbst beenden.
// Andere .exe (z.B. neue Version) -> die alte sauber beenden und übernehmen.
func takeOverRunning() bool {
	w := findTray()
	if w == 0 {
		return true // gerade beim Beenden
	}
	other := windowExe(w)
	if other == "" || strings.EqualFold(other, exePath()) {
		postMsg(w, wmShowSetting, 0, 0)
		return false
	}
	postMsg(w, WM_CLOSE, 0, 0)
	for i := 0; i < 50 && findTray() != 0; i++ {
		pSleep.Call(100)
	}
	if findTray() != 0 {
		msgBox(0, "Ein anderer Stream-Deck-Helper läuft noch und ließ sich nicht beenden:\n"+other, appTitle, MB_ICONWARNING)
		return false
	}
	pSleep.Call(300) // Port freigeben lassen
	replacedExe = other
	return true
}

var replacedExe string

func killTimer(h, id uintptr) { pKillTimer.Call(h, id) }

func randomKey() string {
	const abc = "abcdefghjkmnpqrstuvwxyz23456789"
	b := make([]byte, 16)
	rand.Read(b)
	for i := range b {
		b[i] = abc[int(b[i])%len(abc)]
	}
	return string(b)
}

var _ = os.Getpid

// ---------- Import der Einstellungen ----------

var imp struct {
	c        Config
	err      error
	src      string
	firstRun bool
	busy     bool
}

// importFromESP holt das Helper-Skript aus dem Webinterface des ESP und übernimmt
// Schlüssel, Port, Schrittweite und die IP des ESP.
func importFromESP(firstRun bool) {
	if imp.busy {
		return
	}
	addr := srv.Config().EspAddr
	if addr == "" {
		addr = "streamdeck-bridge"
	}
	imp.busy, imp.firstRun, imp.src = true, firstRun, "ESP "+addr
	go func() {
		c, err := FetchFromESP(addr)
		imp.c, imp.err = c, err
		postMsg(trayHwnd, wmImportDone, 0, 0)
	}()
}

func importFromFile(owner uintptr) {
	dir := os.Getenv("USERPROFILE")
	if dir != "" {
		dir += `\Downloads`
	}
	path, ok := openFileDialog(owner, "Helper-Skript oder Einstellungsdatei wählen",
		"Helper-Skript oder Einstellungen (*.ps1;*.ini)\x00*.ps1;*.ini\x00Alle Dateien\x00*.*\x00", dir)
	if !ok {
		return
	}
	data, err := os.ReadFile(path)
	if err == nil {
		var c Config
		c, err = ImportFile(path, data)
		if err == nil {
			if owner == settingsHwnd && settingsHwnd != 0 {
				// im Einstellungsfenster: nur die Felder füllen, gespeichert wird mit „Speichern“
				espRes.c, espRes.err = c, nil
				espDone()
				setText(stStatus, "Werte aus „"+path+"“ gelesen – jetzt „Speichern“ klicken.")
				return
			}
			applyImport(c, path)
			return
		}
	}
	msgBox(owner, "Import fehlgeschlagen:\n"+err.Error(), appTitle, MB_ICONWARNING)
}

func importDone() {
	imp.busy = false
	if imp.err != nil {
		logf("Import vom %s fehlgeschlagen: %v", imp.src, imp.err)
		hint := "Import vom " + imp.src + " fehlgeschlagen: " + imp.err.Error()
		if imp.firstRun {
			hint = "Noch nicht eingerichtet. Automatischer Import vom " + imp.src + " ging nicht: " + imp.err.Error()
		}
		showSettings(hint)
		return
	}
	applyImport(imp.c, imp.src)
}

func applyImport(im Config, src string) {
	c := srv.Config().Merge(im)
	if err := c.Validate(); err != nil {
		msgBox(trayHwnd, "Die importierten Werte sind ungültig:\n"+err.Error(), appTitle, MB_ICONWARNING)
		return
	}
	if err := SaveConfig(c); err != nil {
		msgBox(trayHwnd, "Einstellungen konnten nicht gespeichert werden:\n"+err.Error(), appTitle, MB_ICONERROR)
		return
	}
	logf("Einstellungen importiert aus %s: Port %d, Schrittweite %d, erlaubt: %s", src, c.Port, c.Step, allowedText(c))
	if c.Port != srv.Config().Port {
		portBusy = false
	}
	startServer(c)
	if settingsHwnd != 0 {
		closeSettings()
	}
	if !portBusy {
		balloon("Einstellungen importiert", fmt.Sprintf("Aus %s: Port %d, erlaubt: %s", src, c.Port, allowedText(c)), NIIF_INFO)
	}
	refreshState()
}

// ---------- Hallen-TV ----------

const (
	cmdHallSettings = 402
	cmdHallBtnFirst = 410 // 410..419: Schaltflächen der Seite /service
)

// hallRefresh fragt den Zustand im Hintergrund ab (höchstens alle 5 s)
func hallRefresh(force bool) {
	c := srv.Config()
	h := NewHallTV(c.HallURL, c.HallToken)
	if h.Token == "" {
		return
	}
	hallCache.Lock()
	if hallCache.busy || (!force && time.Since(hallCache.at) < 5*time.Second) {
		hallCache.Unlock()
		return
	}
	hallCache.busy = true
	hallCache.Unlock()
	go func() {
		st, err := h.Status()
		noteHall(st, err)
		hallCache.Lock()
		hallCache.busy = false
		hallCache.Unlock()
	}()
}

func addHallMenu(m uintptr) {
	c := srv.Config()
	sub, _, _ := pCreatePopupMenu.Call()
	if c.HallToken == "" {
		addItem(sub, MF_GRAYED, 0, "Nicht eingerichtet – Adresse und Token in den Einstellungen")
		addItem(sub, MF_SEPARATOR, 0, "")
		addItem(sub, MF_STRING, cmdHallSettings, "Hallen-TV einstellen …")
		pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16("Hallen-TV"))))
		return
	}
	hallRefresh(false)
	hallCache.Lock()
	sp, states, herr, at := hallCache.speaker, hallCache.states, hallCache.err, hallCache.at
	hallCache.Unlock()
	switch {
	case at.IsZero():
		addItem(sub, MF_GRAYED, 0, "Stand wird abgefragt … (Menü gleich noch einmal öffnen)")
	case herr != "":
		addItem(sub, MF_GRAYED, 0, "Fehler: "+herr)
	default:
		addItem(sub, MF_GRAYED, 0, "Stand "+hallAge(time.Since(at))+" – Klick schaltet um:")
	}
	for i, b := range HallButtons {
		if i > 0 && (b.Toggle != HallButtons[i-1].Toggle || b.Confirm != HallButtons[i-1].Confirm) {
			addItem(sub, MF_SEPARATOR, 0, "")
		}
		text := b.Name
		if b.Toggle {
			switch ToggleState(states, b.Action) {
			case 1:
				text = "●  " + b.Name + ":  " + b.StateWord(true) + "\t→ " + b.ActionWord(true)
			case 0:
				text = "○  " + b.Name + ":  " + b.StateWord(false) + "\t→ " + b.ActionWord(false)
			default:
				text = "?  " + b.Name + ":  Zustand unbekannt\t→ umschalten"
			}
		} else if b.Confirm {
			text += " …\t(mit Rückfrage)"
		}
		addItem(sub, MF_STRING, cmdHallBtnFirst+i, text)
	}
	addItem(sub, MF_SEPARATOR, 0, "")
	addItem(sub, MF_STRING, cmdHallSettings, "Hallen-TV einstellen …")
	title := "Hallen-TV"
	switch sp {
	case 1:
		title += " – Sprecher AN"
	case 0:
		title += " – Sprecher AUS"
	}
	pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16(title))))
}

func hallMenuCommand(cmd int) bool {
	switch {
	case cmd == cmdHallSettings:
		showSettings("")
	case cmd >= cmdHallBtnFirst && cmd < cmdHallBtnFirst+len(HallButtons):
		b := HallButtons[cmd-cmdHallBtnFirst]
		if b.Confirm && msgBox(trayHwnd, "„"+b.Action+"“ am Hallen-TV wirklich ausführen?", "Hallen-TV", MB_YESNO|MB_ICONQUESTION) != IDYES {
			return true
		}
		c := srv.Config()
		h := NewHallTV(c.HallURL, c.HallToken)
		hallCache.Lock()
		cur := ToggleState(hallCache.states, b.Action)
		hallCache.Unlock()
		go func() {
			var st map[string]bool
			var err error
			if b.Toggle && cur >= 0 {
				st, _, err = h.SetToggle(b, cur == 0, hallWait) // in den anderen Zustand
			} else {
				st, err = h.Press(b, hallWait)
			}
			noteHall(st, err)
			if err != nil {
				logf("Hallen-TV: „%s“ – %v", b.Action, err)
				balloonKind("Hallen-TV", b.Name+": nicht möglich – "+err.Error(), NIIF_WARNING)
				return
			}
			logf("Hallen-TV: „%s“ (Menü)", b.Action)
			msg := "„" + b.Name + "“ gesendet"
			if b.Toggle {
				switch ToggleState(st, b.Action) {
				case 1:
					msg = b.Name + " ist jetzt " + b.StateWord(true)
				case 0:
					msg = b.Name + " ist jetzt " + b.StateWord(false)
				}
			}
			balloonKind("Hallen-TV", msg, NIIF_INFO)
		}()
	default:
		return false
	}
	return true
}

var notifyNames = map[string]string{"all": "alle", "warn": "nur Warnungen und Fehler", "off": "keine"}

// addNotifyMenu: Untermenü „Meldungen neben der Uhr“ (Haken = aktuelle Einstellung)
func addNotifyMenu(m uintptr, c Config) {
	sub, _, _ := pCreatePopupMenu.Call()
	mode := NotifyMode(c)
	for _, e := range []struct {
		id   int
		key  string
		text string
	}{{cmdNotifyAll, "all", "Alle Meldungen anzeigen"}, {cmdNotifyWarn, "warn", "Nur Warnungen und Fehler"}, {cmdNotifyOff, "off", "Keine Meldungen (nur Protokoll)"}} {
		var f uint32 = MF_STRING
		if e.key == mode {
			f |= MF_CHECKED
		}
		addItem(sub, f, e.id, e.text)
	}
	pAppendMenuW.Call(m, MF_POPUP, sub, uintptr(unsafe.Pointer(u16("Meldungen neben der Uhr"))))
}
