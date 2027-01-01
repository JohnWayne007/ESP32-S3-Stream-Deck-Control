// Windows-API-Anbindung (nur Standardbibliothek, keine Zusatzpakete)
package main

import (
	"syscall"
	"unsafe"
)

var (
	user32   = syscall.NewLazyDLL("user32.dll")
	shell32  = syscall.NewLazyDLL("shell32.dll")
	kernel32 = syscall.NewLazyDLL("kernel32.dll")
	ole32    = syscall.NewLazyDLL("ole32.dll")
	advapi32 = syscall.NewLazyDLL("advapi32.dll")
	gdi32    = syscall.NewLazyDLL("gdi32.dll")

	pRegisterClassExW       = user32.NewProc("RegisterClassExW")
	pCreateWindowExW        = user32.NewProc("CreateWindowExW")
	pDefWindowProcW         = user32.NewProc("DefWindowProcW")
	pGetMessageW            = user32.NewProc("GetMessageW")
	pTranslateMessage       = user32.NewProc("TranslateMessage")
	pDispatchMessageW       = user32.NewProc("DispatchMessageW")
	pPostQuitMessage        = user32.NewProc("PostQuitMessage")
	pPostMessageW           = user32.NewProc("PostMessageW")
	pSendMessageW           = user32.NewProc("SendMessageW")
	pLoadImageW             = user32.NewProc("LoadImageW")
	pLoadCursorW            = user32.NewProc("LoadCursorW")
	pCreatePopupMenu        = user32.NewProc("CreatePopupMenu")
	pAppendMenuW            = user32.NewProc("AppendMenuW")
	pTrackPopupMenu         = user32.NewProc("TrackPopupMenu")
	pDestroyMenu            = user32.NewProc("DestroyMenu")
	pSetForegroundWindow    = user32.NewProc("SetForegroundWindow")
	pGetCursorPos           = user32.NewProc("GetCursorPos")
	pMessageBoxW            = user32.NewProc("MessageBoxW")
	pDestroyWindow          = user32.NewProc("DestroyWindow")
	pShowWindow             = user32.NewProc("ShowWindow")
	pSetTimer               = user32.NewProc("SetTimer")
	pGetWindowTextW         = user32.NewProc("GetWindowTextW")
	pGetWindowTextLengthW   = user32.NewProc("GetWindowTextLengthW")
	pSetWindowTextW         = user32.NewProc("SetWindowTextW")
	pEnableWindow           = user32.NewProc("EnableWindow")
	pIsDialogMessageW       = user32.NewProc("IsDialogMessageW")
	pGetSystemMetrics       = user32.NewProc("GetSystemMetrics")
	pFindWindowW            = user32.NewProc("FindWindowW")
	pSetFocus               = user32.NewProc("SetFocus")
	pGetDpiForSystem        = user32.NewProc("GetDpiForSystem")
	pRegisterWindowMessageW = user32.NewProc("RegisterWindowMessageW")
	pAdjustWindowRectEx     = user32.NewProc("AdjustWindowRectEx")
	pGetSysColorBrush       = user32.NewProc("GetSysColorBrush")
	pSetMenuDefaultItem     = user32.NewProc("SetMenuDefaultItem")

	pShellNotifyIconW = shell32.NewProc("Shell_NotifyIconW")
	pShellExecuteW    = shell32.NewProc("ShellExecuteW")

	pGetModuleHandleW = kernel32.NewProc("GetModuleHandleW")
	pCreateMutexW     = kernel32.NewProc("CreateMutexW")

	pCoInitializeEx   = ole32.NewProc("CoInitializeEx")
	pCoCreateInstance = ole32.NewProc("CoCreateInstance")

	pRegOpenKeyExW    = advapi32.NewProc("RegOpenKeyExW")
	pRegSetValueExW   = advapi32.NewProc("RegSetValueExW")
	pRegDeleteValueW  = advapi32.NewProc("RegDeleteValueW")
	pRegQueryValueExW = advapi32.NewProc("RegQueryValueExW")
	pRegCloseKey      = advapi32.NewProc("RegCloseKey")

	pCreateFontW = gdi32.NewProc("CreateFontW")

	comdlg32          = syscall.NewLazyDLL("comdlg32.dll")
	pGetOpenFileNameW = comdlg32.NewProc("GetOpenFileNameW")
)

const (
	WM_DESTROY       = 0x0002
	WM_CLOSE         = 0x0010
	WM_SETFONT       = 0x0030
	WM_SETICON       = 0x0080
	WM_COMMAND       = 0x0111
	WM_TIMER         = 0x0113
	WM_NULL          = 0x0000
	WM_LBUTTONUP     = 0x0202
	WM_LBUTTONDBLCLK = 0x0203
	WM_RBUTTONUP     = 0x0205
	WM_APP           = 0x8000

	WS_OVERLAPPED    = 0x00000000
	WS_CAPTION       = 0x00C00000
	WS_SYSMENU       = 0x00080000
	WS_MINIMIZEBOX   = 0x00020000
	WS_CHILD         = 0x40000000
	WS_VISIBLE       = 0x10000000
	WS_TABSTOP       = 0x00010000
	WS_BORDER        = 0x00800000
	WS_EX_CLIENTEDGE = 0x00000200
	ES_AUTOHSCROLL   = 0x0080
	ES_NUMBER        = 0x2000
	BS_DEFPUSHBUTTON = 0x0001
	BS_AUTOCHECKBOX  = 0x0003
	SS_ETCHEDHORZ    = 0x0010
	SS_ETCHEDVERT    = 0x0011
	BM_GETCHECK      = 0x00F0
	BM_SETCHECK      = 0x00F1
	EM_SETLIMITTEXT  = 0x00C5

	MF_STRING       = 0x0000
	MF_GRAYED       = 0x0001
	MF_CHECKED      = 0x0008
	MF_SEPARATOR    = 0x0800
	MF_POPUP        = 0x0010
	TPM_RETURNCMD   = 0x0100
	TPM_NONOTIFY    = 0x0080
	TPM_RIGHTBUTTON = 0x0002

	NIM_ADD      = 0
	NIM_MODIFY   = 1
	NIM_DELETE   = 2
	NIF_MESSAGE  = 0x01
	NIF_ICON     = 0x02
	NIF_TIP      = 0x04
	NIF_INFO     = 0x10
	NIIF_INFO    = 1
	NIIF_WARNING = 2
	NIIF_ERROR   = 3

	MB_OK              = 0x00
	MB_YESNO           = 0x04
	MB_ICONERROR       = 0x10
	MB_ICONQUESTION    = 0x20
	MB_ICONWARNING     = 0x30
	MB_ICONINFORMATION = 0x40
	MB_SETFOREGROUND   = 0x10000
	IDYES              = 6

	SW_SHOW              = 5
	SW_HIDE              = 0
	SW_SHOWNORMAL        = 1
	IMAGE_ICON           = 1
	SM_CXSCREEN          = 0
	SM_CYSCREEN          = 1
	SM_CXICON            = 11
	SM_CXSMICON          = 49
	COLOR_BTNFACE        = 15
	ERROR_ALREADY_EXISTS = 183
)

type WNDCLASSEX struct {
	Size       uint32
	Style      uint32
	WndProc    uintptr
	ClsExtra   int32
	WndExtra   int32
	Instance   uintptr
	Icon       uintptr
	Cursor     uintptr
	Background uintptr
	MenuName   *uint16
	ClassName  *uint16
	IconSm     uintptr
}

type POINT struct{ X, Y int32 }
type RECT struct{ Left, Top, Right, Bottom int32 }

type MSG struct {
	Hwnd    uintptr
	Message uint32
	WParam  uintptr
	LParam  uintptr
	Time    uint32
	Pt      POINT
	Private uint32
}

type GUID struct {
	Data1 uint32
	Data2 uint16
	Data3 uint16
	Data4 [8]byte
}

type NOTIFYICONDATA struct {
	CbSize           uint32
	HWnd             uintptr
	UID              uint32
	UFlags           uint32
	UCallbackMessage uint32
	HIcon            uintptr
	SzTip            [128]uint16
	DwState          uint32
	DwStateMask      uint32
	SzInfo           [256]uint16
	UVersion         uint32
	SzInfoTitle      [64]uint16
	DwInfoFlags      uint32
	GuidItem         GUID
	HBalloonIcon     uintptr
}

func u16(s string) *uint16 {
	p, _ := syscall.UTF16PtrFromString(s)
	return p
}

func copyU16(dst []uint16, s string) {
	w, _ := syscall.UTF16FromString(s)
	if len(w) > len(dst) {
		w = w[:len(dst)]
		w[len(w)-1] = 0
	}
	copy(dst, w)
}

func sendMsg(h uintptr, m uint32, w, l uintptr) uintptr {
	r, _, _ := pSendMessageW.Call(h, uintptr(m), w, l)
	return r
}

func postMsg(h uintptr, m uint32, w, l uintptr) {
	pPostMessageW.Call(h, uintptr(m), w, l)
}

func msgBox(h uintptr, text, title string, flags uintptr) int {
	r, _, _ := pMessageBoxW.Call(h, uintptr(unsafe.Pointer(u16(text))), uintptr(unsafe.Pointer(u16(title))), flags|MB_SETFOREGROUND)
	return int(r)
}

func windowText(h uintptr) string {
	n, _, _ := pGetWindowTextLengthW.Call(h)
	buf := make([]uint16, n+1)
	pGetWindowTextW.Call(h, uintptr(unsafe.Pointer(&buf[0])), n+1)
	return syscall.UTF16ToString(buf)
}

func setText(h uintptr, s string) {
	pSetWindowTextW.Call(h, uintptr(unsafe.Pointer(u16(s))))
}

func sysMetric(i int) int {
	r, _, _ := pGetSystemMetrics.Call(uintptr(i))
	return int(r)
}

func systemDPI() int {
	if pGetDpiForSystem.Find() == nil {
		if r, _, _ := pGetDpiForSystem.Call(); r > 0 {
			return int(r)
		}
	}
	return 96
}

var hInstance uintptr

func loadIcon(id, size int) uintptr {
	r, _, _ := pLoadImageW.Call(hInstance, uintptr(id), IMAGE_ICON, uintptr(size), uintptr(size), 0)
	return r
}

func shellExecute(h uintptr, verb, file, params string, show int) error {
	var pv, pp uintptr
	if verb != "" {
		pv = uintptr(unsafe.Pointer(u16(verb)))
	}
	if params != "" {
		pp = uintptr(unsafe.Pointer(u16(params)))
	}
	r, _, _ := pShellExecuteW.Call(h, pv, uintptr(unsafe.Pointer(u16(file))), pp, 0, uintptr(show))
	if r <= 32 {
		return syscall.Errno(r)
	}
	return nil
}

type OPENFILENAME struct {
	StructSize      uint32
	Owner           uintptr
	Instance        uintptr
	Filter          *uint16
	CustomFilter    *uint16
	MaxCustomFilter uint32
	FilterIndex     uint32
	File            *uint16
	MaxFile         uint32
	FileTitle       *uint16
	MaxFileTitle    uint32
	InitialDir      *uint16
	Title           *uint16
	Flags           uint32
	FileOffset      uint16
	FileExtension   uint16
	DefExt          *uint16
	CustData        uintptr
	FnHook          uintptr
	TemplateName    *uint16
	PvReserved      uintptr
	DwReserved      uint32
	FlagsEx         uint32
}

// openFileDialog zeigt "Datei öffnen"; filter z.B. "Text\x00*.txt\x00"
func openFileDialog(owner uintptr, title, filter, initDir string) (string, bool) {
	f, _ := syscall.UTF16FromString("")
	fw := utf16Raw(filter + "\x00")
	buf := make([]uint16, 1024)
	copy(buf, f)
	o := OPENFILENAME{
		Owner:      owner,
		Filter:     &fw[0],
		File:       &buf[0],
		MaxFile:    uint32(len(buf)),
		Title:      u16(title),
		InitialDir: u16(initDir),
		Flags:      0x1000 | 0x800 | 0x8 | 0x80000, // FILEMUSTEXIST, PATHMUSTEXIST, NOCHANGEDIR, EXPLORER
	}
	o.StructSize = uint32(unsafe.Sizeof(o))
	r, _, _ := pGetOpenFileNameW.Call(uintptr(unsafe.Pointer(&o)))
	if r == 0 {
		return "", false
	}
	return syscall.UTF16ToString(buf), true
}

// utf16Raw wandelt ohne Abbruch an \x00 (für Filterlisten)
func utf16Raw(s string) []uint16 {
	var out []uint16
	for _, r := range s {
		if r >= 0x10000 {
			r -= 0x10000
			out = append(out, uint16(0xD800+(r>>10)), uint16(0xDC00+(r&0x3FF)))
		} else {
			out = append(out, uint16(r))
		}
	}
	return append(out, 0)
}
