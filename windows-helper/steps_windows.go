// Fenster „Spielstart – Einzelschritte“: jeden Schritt einzeln anklicken, mit Beschreibung
// (Aktion, Adresse/Befehl) und Mitschrift aller Anfragen und Antworten.
package main

import (
	"fmt"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"
)

const (
	idStepFirst = 500 // + Index
	idStepAll   = 490
	idStepClear = 491
	idStepCopy  = 492
	idStepMin   = 493

	wmStepLog = WM_APP + 20

	ES_MULTILINE      = 0x0004
	ES_AUTOVSCROLL    = 0x0040
	ES_READONLY       = 0x0800
	WS_VSCROLL        = 0x00200000
	EM_SETSEL         = 0x00B1
	EM_REPLACESEL     = 0x00C2
	WM_GETTEXTLENGTH  = 0x000E
	WM_COPY           = 0x0301
	stepsMinutesFirst = 15
)

var (
	stepsHwnd, stepsLog, stepsMin, stepsInfo uintptr
	stepsBtns                                []uintptr
	stepsClassDone                           bool
	stepsMono                                uintptr
	stepsQueue                               struct {
		sync.Mutex
		lines []string
	}
	stepsBusy sync.Mutex
)

var stepMinutes = []int{15, 20, 25, 30}

func stepsCtl(class, text string, style, ex uint32, x, y, w, h, id int, font uintptr) uintptr {
	hw, _, _ := pCreateWindowExW.Call(uintptr(ex), uintptr(unsafe.Pointer(u16(class))), uintptr(unsafe.Pointer(u16(text))),
		uintptr(WS_CHILD|WS_VISIBLE|style), uintptr(scale(x)), uintptr(scale(y)), uintptr(scale(w)), uintptr(scale(h)),
		stepsHwnd, uintptr(id), hInstance, 0)
	sendMsg(hw, WM_SETFONT, font, 1)
	return hw
}

// stepsPrint hängt Text an die Mitschrift an (aus jedem Thread)
func stepsPrint(text string) {
	stepsQueue.Lock()
	stepsQueue.lines = append(stepsQueue.lines, strings.ReplaceAll(strings.ReplaceAll(text, "\r\n", "\n"), "\n", "\r\n"))
	stepsQueue.Unlock()
	if stepsHwnd != 0 {
		postMsg(stepsHwnd, wmStepLog, 0, 0)
	}
	logf("Einzelschritte: %s", strings.ReplaceAll(text, "\n", " | "))
}

func stepsFlush() {
	stepsQueue.Lock()
	lines := stepsQueue.lines
	stepsQueue.lines = nil
	stepsQueue.Unlock()
	for _, l := range lines {
		n := sendMsg(stepsLog, WM_GETTEXTLENGTH, 0, 0)
		sendMsg(stepsLog, EM_SETSEL, n, n)
		sendMsg(stepsLog, EM_REPLACESEL, 0, uintptr(unsafe.Pointer(u16(l+"\r\n"))))
	}
}

func stepsInfoText(c Config) string {
	mode := "Fernsteuer-Port"
	if c.APIMode() {
		mode = "Studio-API"
	}
	hk := c.HotkeyName
	if hk == "" {
		hk = "keiner"
	}
	key := "fehlt"
	if c.APIKey != "" {
		key = "eingetragen"
	}
	return fmt.Sprintf("Spiel: %s (ID %s) · eingestellte Steuerung: %s · API: %s, Schlüssel %s · Fernsteuer-Port %d · Hotkey: %s · VX400: %s",
		c.GameText(), map[bool]string{true: c.GameID, false: "–"}[c.GameID != ""], mode, NewStudioAPI(c.APIURL, "").Base, key, c.CDPPort, hk, c.NovaURL)
}

func newStepper(c Config) *Stepper {
	return &Stepper{H: winHost{c}, C: c, LED: novaUnblackTrace, Trace: func(l string) { stepsPrint("      " + strings.ReplaceAll(l, "\n", "\n      ")) }}
}

func stepsMinutes() int {
	i := int(sendMsg(stepsMin, CB_GETCURSEL, 0, 0))
	if i < 0 || i >= len(stepMinutes) {
		return 20
	}
	return stepMinutes[i]
}

func stepsHeader(st Step, half int) {
	name := strings.TrimSpace(st.Name)
	if strings.Contains(st.Name, "Spielzeit setzen") {
		name += fmt.Sprintf(" (2 × %d Min.)", half)
	}
	stepsPrint(fmt.Sprintf("■ %s   [%s]\n   Aktion: %s", name, time.Now().Format("15:04:05"), st.Desc))
}

func stepsResult(msg string, err error, d time.Duration) {
	if err != nil {
		stepsPrint(fmt.Sprintf("   ✗ FEHLER (%.1f s): %s\n", d.Seconds(), err.Error()))
		return
	}
	stepsPrint(fmt.Sprintf("   ✓ OK (%.1f s): %s\n", d.Seconds(), msg))
}

func runStep(i int) {
	if !stepsBusy.TryLock() {
		stepsPrint("(ein Schritt läuft noch – bitte warten)")
		return
	}
	half := stepsMinutes()
	go func() {
		defer stepsBusy.Unlock()
		c := srv.Config()
		s := newStepper(c)
		steps := s.Steps()
		if i < 0 || i >= len(steps) {
			return
		}
		stepsHeader(steps[i], half)
		t0 := time.Now()
		m, err := steps[i].Run(half)
		stepsResult(m, err, time.Since(t0))
	}()
}

func runAllSteps() {
	if !stepsBusy.TryLock() {
		stepsPrint("(ein Schritt läuft noch – bitte warten)")
		return
	}
	half := stepsMinutes()
	go func() {
		defer stepsBusy.Unlock()
		c := srv.Config()
		stepsPrint(fmt.Sprintf("════ Alles nacheinander: Spielstart 2 × %d Min. (Ablauf wie im API-Modus) ════", half))
		s := newStepper(c)
		t0 := time.Now()
		var prev time.Time = t0
		s.RunAll(half, func(st Step, msg string, err error) {
			// Kopf nachträglich: die Mitschrift des Schritts steht schon darüber
			stepsPrint(fmt.Sprintf("■ %s – Aktion: %s", strings.TrimSpace(st.Name), st.Desc))
			stepsResult(msg, err, time.Since(prev))
			prev = time.Now()
		})
		stepsPrint(fmt.Sprintf("════ fertig nach %.1f s ════\n", time.Since(t0).Seconds()))
	}()
}

func showSteps() {
	if stepsHwnd != 0 {
		pShowWindow.Call(stepsHwnd, SW_SHOW)
		pSetForegroundWindow.Call(stepsHwnd)
		return
	}
	cls := u16("StreamDeckHelperSteps")
	if !stepsClassDone {
		brush, _, _ := pGetSysColorBrush.Call(COLOR_BTNFACE)
		wc := WNDCLASSEX{
			WndProc:    syscall.NewCallback(stepsProc),
			Instance:   hInstance,
			ClassName:  cls,
			Background: brush,
			Icon:       loadIcon(1, sysMetric(SM_CXICON)),
			IconSm:     loadIcon(1, sysMetric(SM_CXSMICON)),
		}
		wc.Cursor, _, _ = pLoadCursorW.Call(0, 32512)
		wc.Size = uint32(unsafe.Sizeof(wc))
		pRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))
		if uiFont == 0 {
			f, _, _ := pCreateFontW.Call(fontHeight(), 0, 0, 0, 400, 0, 0, 0, 1, 0, 0, 5, 0, uintptr(unsafe.Pointer(u16("Segoe UI"))))
			uiFont = f
		}
		m, _, _ := pCreateFontW.Call(fontHeight(), 0, 0, 0, 400, 0, 0, 0, 1, 0, 0, 5, 0, uintptr(unsafe.Pointer(u16("Consolas"))))
		stepsMono = m
		stepsClassDone = true
	}
	const cw, ch = 1000, 640
	style := uint32(WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX)
	rc := RECT{0, 0, int32(scale(cw)), int32(scale(ch))}
	pAdjustWindowRectEx.Call(uintptr(unsafe.Pointer(&rc)), uintptr(style), 0, 0)
	w, h := int(rc.Right-rc.Left), int(rc.Bottom-rc.Top)
	x, y := (sysMetric(SM_CXSCREEN)-w)/2, (sysMetric(SM_CYSCREEN)-h)/2
	stepsHwnd, _, _ = pCreateWindowExW.Call(0, uintptr(unsafe.Pointer(cls)),
		uintptr(unsafe.Pointer(u16(appTitle+" – Spielstart Schritt für Schritt"))), uintptr(style),
		uintptr(x), uintptr(y), uintptr(w), uintptr(h), 0, 0, hInstance, 0)

	c := srv.Config()
	stepsInfo = stepsCtl("STATIC", stepsInfoText(c), 0, 0, 12, 10, cw-24, 36, 0, uiFont)
	stepsCtl("STATIC", "Spielzeit für Schritt 7:", 0, 0, 12, 56, 150, 20, 0, uiFont)
	stepsMin = stepsCtl("COMBOBOX", "", WS_TABSTOP|0x0003|WS_VSCROLL, 0, 168, 52, 150, 200, idStepMin, uiFont)
	for _, m := range stepMinutes {
		sendMsg(stepsMin, CB_ADDSTRING, 0, uintptr(unsafe.Pointer(u16(fmt.Sprintf("2 × %d Min.", m)))))
	}
	sendMsg(stepsMin, CB_SETCURSEL, 1, 0)
	yy := 88
	stepsBtns = nil
	for i, st := range newStepper(c).Steps() {
		b := stepsCtl("BUTTON", st.Name, WS_TABSTOP|0x0200 /*BS_LEFT*/, 0, 12, yy, 306, 30, idStepFirst+i, uiFont)
		stepsBtns = append(stepsBtns, b)
		yy += 34
	}
	yy += 6
	stepsCtl("BUTTON", "Alles nacheinander (wie Spielstart)", WS_TABSTOP|BS_DEFPUSHBUTTON, 0, 12, yy, 306, 34, idStepAll, uiFont)
	stepsLog = stepsCtl("EDIT", "", WS_TABSTOP|ES_MULTILINE|ES_AUTOVSCROLL|ES_READONLY|WS_VSCROLL, WS_EX_CLIENTEDGE, 330, 52, cw-342, ch-104, 0, stepsMono)
	sendMsg(stepsLog, EM_SETLIMITTEXT, 8<<20, 0)
	stepsCtl("BUTTON", "Mitschrift kopieren", WS_TABSTOP, 0, 330, ch-44, 160, 30, idStepCopy, uiFont)
	stepsCtl("BUTTON", "Mitschrift leeren", WS_TABSTOP, 0, 498, ch-44, 140, 30, idStepClear, uiFont)
	stepsCtl("STATIC", "Jeder Klick führt genau diesen Schritt aus. Die Mitschrift steht auch im Protokoll.", 0, 0, 650, ch-38, cw-662, 20, 0, uiFont)

	pShowWindow.Call(stepsHwnd, SW_SHOW)
	pSetForegroundWindow.Call(stepsHwnd)
	stepsPrint("Spielstart Schritt für Schritt – " + appTitle + " " + appVersion)
	stepsPrint("Links einen Schritt anklicken. Zu jedem Schritt stehen hier die Aktion (Adresse bzw. Befehl), alle Anfragen (→) und Antworten (←) und das Ergebnis.\n")
}

func stepsProc(hwnd uintptr, msg uint32, wp, lp uintptr) uintptr {
	switch msg {
	case WM_COMMAND:
		id := int(wp & 0xFFFF)
		switch {
		case id >= idStepFirst && id < idStepFirst+len(stepsBtns):
			setText(stepsInfo, stepsInfoText(srv.Config()))
			runStep(id - idStepFirst)
		case id == idStepAll:
			setText(stepsInfo, stepsInfoText(srv.Config()))
			runAllSteps()
		case id == idStepClear:
			setText(stepsLog, "")
		case id == idStepCopy:
			n := sendMsg(stepsLog, WM_GETTEXTLENGTH, 0, 0)
			sendMsg(stepsLog, EM_SETSEL, 0, n)
			sendMsg(stepsLog, WM_COPY, 0, 0)
			sendMsg(stepsLog, EM_SETSEL, n, n)
		}
		return 0
	case wmStepLog:
		stepsFlush()
		return 0
	case WM_CLOSE:
		h := stepsHwnd
		stepsHwnd = 0
		pDestroyWindow.Call(h)
		return 0
	}
	r, _, _ := pDefWindowProcW.Call(hwnd, uintptr(msg), wp, lp)
	return r
}
