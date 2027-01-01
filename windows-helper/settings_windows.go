// Einstellungsfenster
package main

import (
	"fmt"
	"strconv"
	"strings"
	"syscall"
	"time"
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
	idHotkeyOn = 107
	idLoadSI   = 108
	idGame     = 111
	idHotkey   = 112
	idHallTest = 114
)

const (
	wmScoreInLists = WM_APP + 21
	wmHallResult   = WM_APP + 22
	wmNovaPresets  = WM_APP + 23
)

// Bereich „Hallen-TV“ (linke Spalte)
var (
	edHallURL, edHallToken, btnHallTest, stHall uintptr
	edStudio, edDeck, edNuliga                  uintptr
	hallRes                                     string
)

// Bereich „ScoreIn-Steuerung“ (rechte Spalte)
var (
	edAPIURL, edAPIKey, cbGame, cbHotkey, chkBlack, chkLED, edNova, stSI, btnLoadSI uintptr
	chkHalf, chkReset, chkHotkey                                                    uintptr
	gameChoices                                                                     []GameChoice
	hotkeyChoices                                                                   []hotkeyItem
	siRes                                                                           struct {
		games   []GameChoice
		hotkeys []hotkeyItem
		msg     string
		err     error
	}
)

type hotkeyItem struct {
	ID, Name string
}

var (
	settingsHwnd                                                             uintptr
	setClassDone                                                             bool
	edKey, edPort, edStep, edAllowed, edEsp, chkAll, stStatus, btnEsp, cbOut uintptr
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
	const cw, ch = 1020, 630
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
	yy := 14
	label("ESP-Adresse", lx, yy+4, 140, 20)
	edEsp = edit(c.EspAddr, ex, yy, 186, 0)
	sendMsg(edEsp, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16("IP von Taste 3"))))
	btnEsp = button("Vom ESP importieren", 354, yy-2, 150, idFromEsp, 0)
	yy += 32
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 10
	label("Schlüssel", lx, yy+4, 140, 20)
	edKey = edit(c.Key, ex, yy, 262, 0)
	sendMsg(edKey, EM_SETLIMITTEXT, 63, 0)
	button("Neu", 430, yy-2, 74, idNewKey, 0)
	yy += 32
	label("Port", lx, yy+4, 140, 20)
	edPort = edit(strconv.Itoa(c.Port), ex, yy, 70, ES_NUMBER)
	label("Schrittweite (%)", ex+90, yy+4, 110, 20)
	edStep = edit(strconv.Itoa(c.Step), ex+204, yy, 50, ES_NUMBER)
	label("für leiser / lauter", ex+262, yy+4, 90, 20)
	yy += 32
	label("Erlaubte Geräte", lx, yy+4, 140, 20)
	edAllowed = edit(strings.Join(c.Allowed, ", "), ex, yy, 344, 0)
	sendMsg(edAllowed, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16("IP-Adressen mit Komma (ESP, Tablets) – dieser PC immer"))))
	yy += 30
	chkAll = ctl("BUTTON", "Alle Geräte im Netz erlauben (dann schützt nur der Schlüssel)", WS_TABSTOP|BS_AUTOCHECKBOX, 0, ex, yy, 344, 22, idAllowAll)
	if c.AllowAll {
		sendMsg(chkAll, BM_SETCHECK, 1, 0)
	}
	yy += 28
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 10
	label("Bevorzugte Ausgabe", lx, yy+4, 140, 20)
	cbOut = ctl("COMBOBOX", "", WS_TABSTOP|0x0003|0x00200000, 0, ex, yy, 344, 240, idOutput) // CBS_DROPDOWNLIST, WS_VSCROLL
	fillOutputs(c)
	yy += 28
	label("Wechselt jemand in Windows das Gerät, schaltet der Helper zurück.", ex, yy, 344, 20)
	yy += 24
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 10
	label("Hallen-TV", lx, yy+4, 140, 20)
	edHallURL = edit(c.HallURL, ex, yy, 344, 0)
	sendMsg(edHallURL, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16(DefaultHallTVURL))))
	yy += 30
	label("Token", lx, yy+4, 140, 20)
	edHallToken = edit("", ex, yy, 240, ES_PASSWORD)
	cue := "Bearer-Token (verschlüsselt gespeichert)"
	if c.HallToken != "" {
		cue = "gespeichert – leer lassen zum Behalten"
	}
	sendMsg(edHallToken, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16(cue))))
	btnHallTest = button("Prüfen", ex+250, yy-1, 94, idHallTest, 0)
	yy += 28
	stHall = label("Für „Sprecher aus“ in der Tablet-App.", ex, yy, 344, 20)
	yy += 24
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, lx, yy, 488, 2, 0)
	yy += 8
	label("ScoreIn-Webseiten für die Tablet-App (Link aus ScoreIn einfügen oder nur den Token; „-“ löscht)", lx, yy, 488, 20)
	yy += 22
	label("Fernbedienung", lx, yy+4, 140, 20)
	edStudio = edit("", ex, yy, 344, ES_PASSWORD)
	sendMsg(edStudio, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16(tokenCue(c.SIStudioToken, "http://PC:5174/?studioToken=…")))))
	yy += 30
	label("Spielsteuerung", lx, yy+4, 140, 20)
	edDeck = edit("", ex, yy, 344, ES_PASSWORD)
	sendMsg(edDeck, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16(tokenCue(c.SIDeckToken, "http://PC:5174/#/deck?token=…")))))
	yy += 30
	label("NuLiga-Adresse", lx, yy+4, 140, 20)
	edNuliga = edit(c.NuligaURL, ex, yy, 344, 0)
	sendMsg(edNuliga, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16("leer = http://<dieser PC>:8777/"))))
	yy += 32
	status := hint
	if status == "" {
		status = fmt.Sprintf("Einstellungsdatei: %s", cfgPath)
	}
	stStatus = label(status, lx, yy, 488, 40)
	// senkrechter Teiler zwischen den Spalten, waagerechter über den Tasten
	ctl("STATIC", "", SS_ETCHEDVERT, 0, 521, 12, 2, ch-76, 0)
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, 16, ch-58, cw-32, 2, 0)
	buildScoreInColumn(c)
	button("Aus Datei importieren …", 16, ch-44, 180, idFromFile, 0)
	button("Speichern", cw-210, ch-44, 94, idSave, BS_DEFPUSHBUTTON)
	button("Abbrechen", cw-110, ch-44, 94, idCancel, 0)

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
	var err error
	if c, err = applyWebFields(c, windowText(edStudio), windowText(edDeck), windowText(edNuliga)); err != nil {
		return c, err
	}
	c.HallURL = strings.TrimSpace(windowText(edHallURL))
	if tok := strings.TrimSpace(windowText(edHallToken)); tok != "" {
		c.HallToken = tok
	}
	c, err = ApplyScoreIn(c, readScoreInForm())
	if err != nil {
		return c, err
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
		case idHotkeyOn:
			scoreInModeChanged()
		case idLoadSI:
			loadScoreInLists()
		case idHallTest:
			testHall()
		}
		return 0
	case wmEspResult:
		espDone()
		return 0
	case wmScoreInLists:
		scoreInListsDone()
		return 0
	case wmHallResult:
		pEnableWindow.Call(btnHallTest, 1)
		setText(stHall, hallRes)
		return 0
	case wmNovaPresets:
		fillPresetCombo()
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
	return "Studio-API · " + c.GameText()
}

const (
	CB_RESETCONTENT  = 0x014B
	BS_AUTORADIO     = 0x0009
	WS_GROUP         = 0x00020000
	ES_PASSWORD      = 0x0020
	EM_SETCUEBANNER  = 0x1501
	SS_LEFTNOWORDWRP = 0x000C
	WS_VSCROLL       = 0x00200000
)

func comboAdd(cb uintptr, s string) { sendMsg(cb, CB_ADDSTRING, 0, uintptr(unsafe.Pointer(u16(s)))) }

func gameText(g GameChoice) string {
	s := g.Label
	if d, err := time.Parse(time.RFC3339, g.ScheduledAt); err == nil {
		s += "  ·  " + d.Local().Format("02.01. 15:04")
	}
	if g.Half != "" {
		s += "  ·  2×" + g.Half
	}
	if g.Status == "live" {
		s += "  ·  läuft"
	}
	return s
}

func checkbox(text string, x, y, w, id int, on bool) uintptr {
	h := ctl("BUTTON", text, WS_TABSTOP|BS_AUTOCHECKBOX, 0, x, y, w, 22, id)
	if on {
		sendMsg(h, BM_SETCHECK, 1, 0)
	}
	return h
}

// buildScoreInColumn: rechte Spalte des Einstellungsfensters
func buildScoreInColumn(c Config) {
	// Spalte von x 540 bis 1004; Texte so breit bzw. zweizeilig, dass nichts abgeschnitten wird
	const x0, fw, lw, ex2, w2 = 540, 464, 120, 664, 340
	yy := 14
	label("ScoreIn-Steuerung über die Studio-API (ScoreIn ab 3.1, Add-on)\r\nfür „ScoreIn mit Spiel starten“ (Stream Deck, Tablet-App, Menü)", x0, yy, fw, 38)
	yy += 14
	yy += 30
	label("API-Adresse", x0, yy+4, lw, 20)
	edAPIURL = edit(c.APIURL, ex2, yy, w2, 0)
	yy += 30
	label("API-Schlüssel", x0, yy+4, lw, 20)
	edAPIKey = edit("", ex2, yy, w2, ES_PASSWORD)
	cue := "Rechte read, write, control"
	if c.APIKey != "" {
		cue = "gespeichert – leer lassen zum Behalten"
	}
	sendMsg(edAPIKey, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16(cue))))
	yy += 30
	label("Spiel", x0, yy+4, lw, 20)
	cbGame = ctl("COMBOBOX", "", WS_TABSTOP|0x0003|WS_VSCROLL, 0, ex2, yy, w2, 320, idGame)
	yy += 32
	btnLoadSI = button("Spiele und Hotkeys laden", x0, yy, 176, idLoadSI, 0)
	stSI = label("", x0+186, yy-3, fw-186, 38)
	yy += 42
	ctl("STATIC", "", SS_ETCHEDHORZ, 0, x0, yy, fw, 2, 0)
	yy += 10
	label("Ablauf beim Spielstart – in dieser Reihenfolge, Haken = wird gemacht:", x0, yy, fw, 20)
	yy += 24
	chkHalf = checkbox("1. Spielzeit vom Stream Deck ins Spiel übernehmen", x0, yy, fw, 0, c.SetHalf)
	yy += 26
	open := checkbox("2. Spiel in der Spielsteuerung öffnen (immer)", x0, yy, fw, 0, true)
	pEnableWindow.Call(open, 0)
	yy += 26
	chkReset = checkbox("3. Spiel zurücksetzen (Stand, Uhr, Ereignisse auf Anfang)", x0, yy, fw, 0, c.GameReset)
	yy += 26
	chkBlack = checkbox("4. Black-Out der ScoreIn-Ausgaben aufheben", x0, yy, fw, 0, c.ClearBlackout)
	yy += 26
	// 5 und 6: Text in voller Länge, Eingabe eingerückt darunter
	chkLED = checkbox("5. LED-Wand: „Schwarz“ aus (Novastar VX400)", x0, yy, fw, 0, c.LedUnblack)
	yy += 24
	label("Adresse", x0+22, yy+4, 80, 20)
	edNova = edit(c.NovaURL, ex2, yy, w2, 0)
	sendMsg(edNova, EM_SETCUEBANNER, 1, uintptr(unsafe.Pointer(u16("z. B. http://10.20.10.76:19999"))))
	yy += 30
	label("Preset beim Start", x0+22, yy+4, 130, 20)
	cbPreset = ctl("COMBOBOX", "", WS_TABSTOP|0x0003|WS_VSCROLL, 0, ex2, yy, w2, 320, 0)
	presetSel, presetSelName = c.StartPreset, c.StartPresetName
	fillPresetCombo()
	loadPresets(c.NovaURL)
	yy += 32
	chkHotkey = checkbox("6. Hotkey in ScoreIn auslösen", x0, yy, fw, idHotkeyOn, c.HotkeyOn)
	yy += 24
	label("Hotkey", x0+22, yy+4, 80, 20)
	cbHotkey = ctl("COMBOBOX", "", WS_TABSTOP|0x0003|WS_VSCROLL, 0, ex2, yy, w2, 320, idHotkey)
	yy += 32
	label("Zurücksetzen geht nur bei angehaltener Uhr. Hotkey nur mit Studio-API.", x0, yy, fw, 20)

	// gespeicherte Auswahl anzeigen, bis die Listen geladen sind
	gameChoices, hotkeyChoices = nil, nil
	fillScoreInCombos(c, nil, nil)
	scoreInModeChanged()
	if c.APIKey != "" {
		loadScoreInLists()
	} else {
		setText(stSI, "Holt die Auswahl aus ScoreIn.")
	}
}

func scoreInMode() string { return "api" }

func scoreInModeChanged() {
	api := scoreInMode() == "api"
	en := uintptr(0)
	if api {
		en = 1
	}
	for _, h := range []uintptr{edAPIURL, edAPIKey, chkHotkey} {
		pEnableWindow.Call(h, en)
	}
	hk := uintptr(0)
	if api && sendMsg(chkHotkey, BM_GETCHECK, 0, 0) == 1 {
		hk = 1
	}
	pEnableWindow.Call(cbHotkey, hk)
}

// fillScoreInCombos füllt Spiel- und Hotkey-Auswahl; die gespeicherte Auswahl bleibt erhalten
func fillScoreInCombos(c Config, games []GameChoice, hks []hotkeyItem) {
	selG, selH := c.GameID, c.HotkeyID
	if i := int(sendMsg(cbGame, CB_GETCURSEL, 0, 0)); i > 0 && i-1 < len(gameChoices) {
		selG = gameChoices[i-1].ID
	}
	if i := int(sendMsg(cbHotkey, CB_GETCURSEL, 0, 0)); i > 0 && i-1 < len(hotkeyChoices) {
		selH = hotkeyChoices[i-1].ID
	}
	if games == nil && c.GameID != "" {
		games = []GameChoice{{ID: c.GameID, Label: c.GameText(), Home: c.GameHome, Away: c.GameAway}}
	}
	if hks == nil && c.HotkeyID != "" {
		hks = []hotkeyItem{{ID: c.HotkeyID, Name: c.HotkeyName}}
	}
	found := false
	for _, g := range games {
		found = found || g.ID == selG
	}
	if selG != "" && !found && selG == c.GameID {
		games = append(games, GameChoice{ID: c.GameID, Label: c.GameText() + "  (nicht mehr in der Liste)", Home: c.GameHome, Away: c.GameAway})
	}
	gameChoices, hotkeyChoices = games, hks
	sendMsg(cbGame, CB_RESETCONTENT, 0, 0)
	comboAdd(cbGame, map[bool]string{true: "– Spiel wählen –", false: "– nach Namen „" + c.GameHome + " gegen " + c.GameAway + "“ suchen –"}[scoreInMode() == "api"])
	sel := 0
	for i, g := range games {
		comboAdd(cbGame, gameText(g))
		if g.ID == selG {
			sel = i + 1
		}
	}
	sendMsg(cbGame, CB_SETCURSEL, uintptr(sel), 0)
	sendMsg(cbHotkey, CB_RESETCONTENT, 0, 0)
	comboAdd(cbHotkey, "– kein Hotkey –")
	sel = 0
	for i, h := range hks {
		comboAdd(cbHotkey, h.Name)
		if h.ID == selH {
			sel = i + 1
		}
	}
	sendMsg(cbHotkey, CB_SETCURSEL, uintptr(sel), 0)
}

// loadScoreInLists holt Spiele (und im API-Modus Hotkeys) im Hintergrund
func loadScoreInLists() {
	mode, url, key := scoreInMode(), strings.TrimSpace(windowText(edAPIURL)), strings.TrimSpace(windowText(edAPIKey))
	if key == "" {
		key = srv.Config().APIKey
	}
	setText(stSI, "Lade aus ScoreIn …")
	pEnableWindow.Call(btnLoadSI, 0)
	go func() {
		var games []GameChoice
		var hks []hotkeyItem
		var msg string
		var err error
		if mode == "api" {
			if key == "" {
				err = fmt.Errorf("Bitte zuerst den API-Schlüssel eintragen.")
			} else {
				api := NewStudioAPI(url, key)
				var st APIStatus
				if st, err = api.Status(); err == nil {
					if games, err = api.Games(); err == nil {
						list, e := api.Hotkeys()
						for _, h := range list {
							hks = append(hks, hotkeyItem{ID: h.ID, Name: h.Title()})
						}
						msg = fmt.Sprintf("ScoreIn %s · %d offene Spiele · %d Hotkeys · Rechte: %s", st.StudioVersion, len(games), len(hks), strings.Join(st.Rights, ", "))
						if e != nil {
							msg += " · Hotkeys: " + e.Error()
						}
						var miss []string
						for _, r := range []string{"write", "control"} {
							if !st.Has(r) {
								miss = append(miss, r)
							}
						}
						if len(miss) > 0 {
							msg += " – es fehlt: " + strings.Join(miss, ", ")
						}
					}
				}
			}
		} else {
			if games, err = cdpGames(); err == nil {
				sortGames(games, time.Now())
				msg = fmt.Sprintf("%d offene Spiele (über den Fernsteuer-Port)", len(games))
			} else {
				err = fmt.Errorf("Spieleliste nur bei laufendem ScoreIn mit Fernsteuer-Port (Menü → ScoreIn → „ScoreIn starten“).")
			}
		}
		siRes.games, siRes.hotkeys, siRes.msg, siRes.err = games, hks, msg, err
		if settingsHwnd != 0 {
			postMsg(settingsHwnd, wmScoreInLists, 0, 0)
		}
	}()
}

func scoreInListsDone() {
	pEnableWindow.Call(btnLoadSI, 1)
	if siRes.err != nil {
		setText(stSI, "Fehler: "+siRes.err.Error())
		return
	}
	g, h := siRes.games, siRes.hotkeys
	if g == nil {
		g = []GameChoice{}
	}
	if h == nil {
		h = []hotkeyItem{}
	}
	fillScoreInCombos(srv.Config(), g, h)
	setText(stSI, siRes.msg)
}

func readScoreInForm() ScoreInForm {
	f := ScoreInForm{Mode: scoreInMode(), APIURL: windowText(edAPIURL), APIKey: windowText(edAPIKey),
		SetHalf: sendMsg(chkHalf, BM_GETCHECK, 0, 0) == 1, GameReset: sendMsg(chkReset, BM_GETCHECK, 0, 0) == 1,
		HotkeyOn:      sendMsg(chkHotkey, BM_GETCHECK, 0, 0) == 1,
		ClearBlackout: sendMsg(chkBlack, BM_GETCHECK, 0, 0) == 1, LedUnblack: sendMsg(chkLED, BM_GETCHECK, 0, 0) == 1,
		NovaURL: windowText(edNova)}
	f.StartPreset, f.StartPresetName = presetSel, presetSelName
	if i := int(sendMsg(cbPreset, CB_GETCURSEL, 0, 0)); i >= 0 && i < len(presetItems) {
		f.StartPreset, f.StartPresetName = presetItems[i].Serial, presetItems[i].Name
	}
	if i := int(sendMsg(cbGame, CB_GETCURSEL, 0, 0)); i > 0 && i-1 < len(gameChoices) {
		g := gameChoices[i-1]
		f.GameID, f.GameLabel, f.Home, f.Away = g.ID, strings.TrimSuffix(g.Label, "  (nicht mehr in der Liste)"), g.Home, g.Away
	}
	if i := int(sendMsg(cbHotkey, CB_GETCURSEL, 0, 0)); i > 0 && i-1 < len(hotkeyChoices) {
		f.HotkeyID, f.HotkeyName = hotkeyChoices[i-1].ID, hotkeyChoices[i-1].Name
	}
	return f
}

// testHall: Verbindung zum Hallen-TV mit den eingetragenen Werten prüfen
func testHall() {
	tok := strings.TrimSpace(windowText(edHallToken))
	if tok == "" {
		tok = srv.Config().HallToken
	}
	h := NewHallTV(windowText(edHallURL), tok)
	setText(stHall, "Frage das Hallen-TV …")
	pEnableWindow.Call(btnHallTest, 0)
	go func() {
		st, err := h.Status()
		switch {
		case err != nil:
			hallRes = "Fehler: " + err.Error()
		default:
			if on, known := SpeakerOn(st); known {
				hallRes = "Verbindung ok – Sprecher ist " + map[bool]string{true: "an", false: "aus"}[on]
			} else {
				hallRes = fmt.Sprintf("Verbindung ok – %d Knöpfe, „Sprecher Off“ nicht dabei", len(st))
			}
		}
		logf("Hallen-TV prüfen: %s", hallRes)
		postMsg(settingsHwnd, wmHallResult, 0, 0)
	}()
}

// Preset der LED-Wand, das beim Spielstart geladen wird (falls nicht aktiv)
var (
	cbPreset      uintptr
	presetItems   []NovaPreset // Einträge der Auswahl (Serial 0 = keins)
	presetSel     int
	presetSelName string
	presetFound   []NovaPreset
	presetErr     string
)

func loadPresets(addr string) {
	go func() {
		s := NovaStatus(addr, 3*time.Second)
		presetFound, presetErr = s.Presets, s.Error
		if s.Reachable {
			presetErr = ""
		}
		postMsg(settingsHwnd, wmNovaPresets, 0, 0)
	}()
}

func fillPresetCombo() {
	if cbPreset == 0 {
		return
	}
	if i := int(sendMsg(cbPreset, CB_GETCURSEL, 0, 0)); i >= 0 && i < len(presetItems) {
		presetSel, presetSelName = presetItems[i].Serial, presetItems[i].Name
	}
	sendMsg(cbPreset, CB_RESETCONTENT, 0, 0)
	presetItems = []NovaPreset{{Serial: 0, Name: ""}}
	comboAdd(cbPreset, "– keins (Preset nicht ändern) –")
	seen := false
	for _, p := range presetFound {
		presetItems = append(presetItems, p)
		comboAdd(cbPreset, fmt.Sprintf("%d · %s", p.Serial, p.Name))
		seen = seen || p.Serial == presetSel
	}
	if presetSel > 0 && !seen {
		name := presetSelName
		if name == "" {
			name = fmt.Sprintf("Preset %d", presetSel)
		}
		presetItems = append(presetItems, NovaPreset{Serial: presetSel, Name: presetSelName})
		note := "  (LED-Wand nicht erreichbar)"
		if presetErr == "" && len(presetFound) > 0 {
			note = "  (nicht mehr am VX400)"
		}
		comboAdd(cbPreset, fmt.Sprintf("%d · %s%s", presetSel, name, note))
	}
	sel := 0
	for i, p := range presetItems {
		if p.Serial == presetSel && presetSel > 0 {
			sel = i
		}
	}
	sendMsg(cbPreset, CB_SETCURSEL, uintptr(sel), 0)
}

func tokenCue(saved, example string) string {
	if saved != "" {
		return "gespeichert – leer lassen zum Behalten"
	}
	return example
}
