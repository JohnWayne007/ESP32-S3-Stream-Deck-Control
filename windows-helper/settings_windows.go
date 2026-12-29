// Einstellungsfenster
package main

import (
	"fmt"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

const (
	idSave     = 1 // IDOK - Enter
	idCancel   = 2 // IDCANCEL - Esc
	idNewKey   = 101
	idFromEsp  = 102
	idAllowAll = 103
	idFromFile = 104
	idOutput   = 105
	idScoreIn  = 106
	idSteps    = 107
)

var (
	settingsHwnd                                                             uintptr
	setClassDone                                                             bool
	edKey, edPort, edStep, edAllowed, edEsp, chkAll, stStatus, btnEsp, cbOut uintptr
	stScoreIn                                                                uintptr
	outChoices                                                               []AudioDevice // Einträge der Auswahlliste (Index 0 = keine Vorgabe)
	uiFont                                                                   uintptr
	espRes                                                                   struct {
		c   Config
		err error
	}
)

func scale(v int) int { return v * systemDPI() / 96 }

func ctl(class, text string, style uint32, ex uint32, x, y, w, h int, id int) uintptr {
	hw, _, _ := pCreateWindowExW.Call(uintptr(ex), uintptr(unsafe.Pointer(u16(class))), uintptr(unsafe.Pointer(u16(text))),
		uintptr(WS_CHILD|WS_VISIBLE|style), uintptr(scale(x)), uintptr(scale(y)), uintptr(scale(w)), uintptr(scale(h)),
		settingsHwnd, uintptr(id), hInstance, 0)
	sendMsg(hw, WM_SETFONT, uiFont, 1)
	return hw
}

func label(text string, x, y, w, h int) uintptr { return ctl("STATIC", text, 0, 0, x, y, w, h, 0) }
func edit(text string, x, y, w int, extra uint32) uintptr {
	return ctl("EDIT", text, WS_TABSTOP|ES_AUTOHSCROLL|extra, WS_EX_CLIENTEDGE, x, y, w, 24, 0)
}
func button(text string, x, y, w int, id int, extra uint32) uintptr {
	return ctl("BUTTON", text, WS_TABSTOP|extra, 0, x, y, w, 28, id)
}

func showSettings(hint string) {
	if settingsHwnd != 0 {
		pShowWindow.Call(settingsHwnd, SW_SHOW)
		pSetForegroundWindow.Call(settingsHwnd)
		return
	}
	cls := u16("StreamDeckHelperSettings")
	if !setClassDone {
		brush, _, _ := pGetSysColorBrush.Call(COLOR_BTNFACE)
		wc := WNDCLASSEX{
			WndProc:    syscall.NewCallback(settingsProc),
			Instance:   hInstance,
			ClassName:  cls,
			Background: brush,
			Icon:       loadIcon(1, sysMetric(SM_CXICON)),
			IconSm:     loadIcon(1, sysMetric(SM_CXSMICON)),
		}
		wc.Cursor, _, _ = pLoadCursorW.Call(0, 32512)
		wc.Size = uint32(unsafe.Sizeof(wc))
		pRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))
		f, _, _ := pCreateFontW.Call(fontHeight(), 0, 0, 0, 400, 0, 0, 0, 1, 0, 0, 5, 0, uintptr(unsafe.Pointer(u16("Segoe UI"))))
		uiFont = f
		setClassDone = true
	}
	const cw, ch = 520, 600
	style := uint32(WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX)
	rc := RECT{0, 0, int32(scale(cw)), int32(scale(ch))}
	pAdjustWindowRectEx.Call(uintptr(unsafe.Pointer(&rc)), uintptr(style), 0, 0)
	w, h := int(rc.Right-rc.Left), int(rc.Bottom-rc.Top)
	x, y := (sysMetric(SM_CXSCREEN)-w)/2, (sysMetric(SM_CYSCREEN)-h)/2
	settingsHwnd, _, _ = pCreateWindowExW.Call(0, uintptr(unsafe.Pointer(cls)),
		uintptr(unsafe.Pointer(u16(appTitle+" – Einstellungen"))), uintptr(style),
		uintptr(x), uintptr(y), uintptr(w), uintptr(h), 0, 0, hInstance, 0)

	c := srv.Config()
	const lx, ex = 16, 160
	yy := 16
	label("Gleiche Werte wie im Webinterface des ESP (Bereich „PC-Lautstärke“). Am einfachsten: "+
		"ESP-Adresse eintragen (IP von Taste 3) und „Vom ESP importieren“ klicken.", lx, yy, 488, 36)
	yy += 46
	label("ESP-Adresse", lx, yy+4, 140, 20)
	edEsp = edit(c.EspAddr, ex, yy, 186, 0)
	btnEsp = button("Vom ESP importieren", 354, yy-2, 150, idFromEsp, 0)
	yy += 32
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy+4, 488, 2, 0)
	yy += 16
	label("Schlüssel", lx, yy+4, 140, 20)
	edKey = edit(c.Key, ex, yy, 262, 0)
	sendMsg(edKey, EM_SETLIMITTEXT, 63, 0)
	button("Neu", 430, yy-2, 74, idNewKey, 0)
	yy += 34
	label("Port", lx, yy+4, 140, 20)
	edPort = edit(strconv.Itoa(c.Port), ex, yy, 80, ES_NUMBER)
	label("Standard 8765", ex+92, yy+4, 200, 20)
	yy += 34
	label("Schrittweite (%)", lx, yy+4, 140, 20)
	edStep = edit(strconv.Itoa(c.Step), ex, yy, 80, ES_NUMBER)
	label("für leiser / lauter", ex+92, yy+4, 200, 20)
	yy += 34
	label("Erlaubte Geräte", lx, yy+4, 140, 20)
	edAllowed = edit(strings.Join(c.Allowed, ", "), ex, yy, 344, 0)
	yy += 28
	label("IP-Adressen, durch Komma getrennt (ESP, Tablet). Dieser PC ist immer erlaubt.", ex, yy, 344, 36)
	yy += 38
	chkAll = ctl("BUTTON", "Alle Geräte im Netz erlauben (dann schützt nur der Schlüssel)", WS_TABSTOP|BS_AUTOCHECKBOX, 0, ex, yy, 344, 22, idAllowAll)
	if c.AllowAll {
		sendMsg(chkAll, BM_SETCHECK, 1, 0)
	}
	yy += 34
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 12
	label("Bevorzugte Ausgabe", lx, yy+4, 140, 20)
	cbOut = ctl("COMBOBOX", "", WS_TABSTOP|0x0003|0x00200000, 0, ex, yy, 344, 240, idOutput) // CBS_DROPDOWNLIST, WS_VSCROLL
	fillOutputs(c)
	yy += 30
	label("Stellt jemand in Windows ein anderes Ausgabegerät ein, schaltet der Helper nach spätestens 2 Sekunden zurück.", ex, yy, 344, 36)
	yy += 42
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 12
	label("ScoreIn-Steuerung", lx, yy+4, 140, 20)
	stScoreIn = label(scoreInSummary(c), ex, yy+4, 200, 40)
	button("Einstellen …", 384, yy-2, 120, idScoreIn, 0)
	yy += 28
	label("Art (Fernsteuer-Port / Studio-API), API-Schlüssel, Spiel, Hotkey und Black-Out – öffnet sich im Browser.", ex, yy+14, 216, 52)
	button("Einzelschritte …", 384, yy+4, 120, idSteps, 0)
	yy += 70
	status := hint
	if status == "" {
		status = fmt.Sprintf("Einstellungsdatei: %s", cfgPath)
	}
	stStatus = label(status, lx, yy, 488, 40)
	button("Aus Datei importieren …", 16, ch-44, 180, idFromFile, 0)
	button("Speichern", 310, ch-44, 94, idSave, BS_DEFPUSHBUTTON)
	button("Abbrechen", 410, ch-44, 94, idCancel, 0)

	pShowWindow.Call(settingsHwnd, SW_SHOW)
	pSetForegroundWindow.Call(settingsHwnd)
	if c.Key == "" {
		pSetFocus.Call(edEsp)
	} else {
		pSetFocus.Call(edKey)
	}
}

const (
	CB_ADDSTRING = 0x0143
	CB_GETCURSEL = 0x0147
	CB_SETCURSEL = 0x014E
)

func fillOutputs(c Config) {
	list, def, err := audio.Devices()
	outChoices = []AudioDevice{{}}
	sendMsg(cbOut, CB_ADDSTRING, 0, uintptr(unsafe.Pointer(u16("Keine Vorgabe (Windows entscheidet)"))))
	sel := 0
	pref := findPreferred(c, list)
	for _, d := range list {
		name := d.Name
		if d.ID == def {
			name += "   (gerade aktiv)"
		}
		outChoices = append(outChoices, d)
		sendMsg(cbOut, CB_ADDSTRING, 0, uintptr(unsafe.Pointer(u16(name))))
		if pref != nil && pref.ID == d.ID {
			sel = len(outChoices) - 1
		}
	}
	if pref == nil && c.OutName != "" {
		outChoices = append(outChoices, AudioDevice{ID: c.OutID, Name: c.OutName})
		sendMsg(cbOut, CB_ADDSTRING, 0, uintptr(unsafe.Pointer(u16(c.OutName+"   (nicht angeschlossen)"))))
		sel = len(outChoices) - 1
	}
	if err != nil {
		logf("Ausgabegeräte lesen: %v", err)
	}
	sendMsg(cbOut, CB_SETCURSEL, uintptr(sel), 0)
}

func closeSettings() {
	if settingsHwnd != 0 {
		h := settingsHwnd
		settingsHwnd = 0
		pDestroyWindow.Call(h)
	}
}

func readForm() (Config, error) {
	c := srv.Config()
	c.Key = strings.TrimSpace(windowText(edKey))
	port, err1 := strconv.Atoi(strings.TrimSpace(windowText(edPort)))
	step, err2 := strconv.Atoi(strings.TrimSpace(windowText(edStep)))
	if err1 != nil {
		return c, fmt.Errorf("Bitte einen Port eintragen.")
	}
	if err2 != nil {
		return c, fmt.Errorf("Bitte eine Schrittweite eintragen.")
	}
	c.Port, c.Step = port, step
	c.Allowed = SplitIPs(windowText(edAllowed))
	c.AllowAll = sendMsg(chkAll, BM_GETCHECK, 0, 0) == 1
	c.EspAddr = strings.TrimSpace(windowText(edEsp))
	if i := int(sendMsg(cbOut, CB_GETCURSEL, 0, 0)); i >= 0 && i < len(outChoices) {
		c.OutID, c.OutName = outChoices[i].ID, outChoices[i].Name
	}
	return c, c.Validate()
}

func saveSettings() {
	c, err := readForm()
	if err != nil {
		msgBox(settingsHwnd, err.Error(), appTitle, MB_ICONWARNING)
		return
	}
	if err := SaveConfig(c); err != nil {
		msgBox(settingsHwnd, "Einstellungen konnten nicht gespeichert werden:\n"+err.Error(), appTitle, MB_ICONERROR)
		return
	}
	out := c.OutName
	if out == "" {
		out = "keine Vorgabe"
	}
	logf("Einstellungen gespeichert: Port %d, Schrittweite %d, erlaubt: %s, Ausgabe: %s, Spiel: %s", c.Port, c.Step, allowedText(c), out, c.GameText())
	old := srv.Config()
	if old.Port != c.Port {
		portBusy = false
	}
	startServer(c)
	closeSettings()
	if !portBusy {
		balloon("Einstellungen gespeichert", fmt.Sprintf("Port %d · erlaubt: %s", c.Port, allowedText(c)), NIIF_INFO)
	}
	refreshState()
	enforceOutput()
}

func fetchEsp() {
	addr := windowText(edEsp)
	setText(stStatus, "Frage den ESP unter „"+addr+"“ …")
	pEnableWindow.Call(btnEsp, 0)
	go func() {
		c, err := FetchFromESP(addr)
		espRes.c, espRes.err = c, err
		postMsg(settingsHwnd, wmEspResult, 0, 0)
	}()
}

func espDone() {
	pEnableWindow.Call(btnEsp, 1)
	if espRes.err != nil {
		setText(stStatus, "Fehler: "+espRes.err.Error())
		return
	}
	e := espRes.c
	setText(edKey, e.Key)
	setText(edPort, strconv.Itoa(e.Port))
	if e.Step > 0 {
		setText(edStep, strconv.Itoa(e.Step))
	}
	// erlaubte Geräte: bisherige behalten, IP des ESP ergänzen
	cur := SplitIPs(windowText(edAllowed))
	for _, ip := range e.Allowed {
		found := false
		for _, x := range cur {
			if x == ip {
				found = true
			}
		}
		if !found {
			cur = append(cur, ip)
		}
	}
	setText(edAllowed, strings.Join(cur, ", "))
	if e.EspAddr != "" {
		setText(edEsp, e.EspAddr)
	}
	if e.AllowAll {
		sendMsg(chkAll, BM_SETCHECK, 1, 0)
	}
	setText(stStatus, "Schlüssel, Port und ESP-IP vom ESP gelesen – jetzt „Speichern“ klicken.")
}

func settingsProc(hwnd uintptr, msg uint32, wp, lp uintptr) uintptr {
	switch msg {
	case WM_COMMAND:
		switch wp & 0xFFFF {
		case idSave:
			saveSettings()
		case idCancel:
			closeSettings()
		case idNewKey:
			setText(edKey, randomKey())
			setText(stStatus, "Neuer Schlüssel erzeugt. Den gleichen Schlüssel im Webinterface des ESP "+
				"(und in der Tablet-App) eintragen!")
		case idFromEsp:
			fetchEsp()
		case idFromFile:
			importFromFile(settingsHwnd)
		case idScoreIn:
			openScoreInSettings()
		case idSteps:
			showSteps()
		}
		return 0
	case wmEspResult:
		espDone()
		return 0
	case WM_CLOSE:
		closeSettings()
		return 0
	}
	r, _, _ := pDefWindowProcW.Call(hwnd, uintptr(msg), wp, lp)
	return r
}

func fontHeight() uintptr {
	h := int32(-scale(12)) // 9 pt
	return uintptr(uint32(h))
}

func scoreInSummary(c Config) string {
	how := "Fernsteuer-Port"
	if c.APIMode() {
		how = "Studio-API"
	}
	return how + " · " + c.GameText()
}
