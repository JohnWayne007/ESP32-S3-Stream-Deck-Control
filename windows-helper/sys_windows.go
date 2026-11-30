// Autostart, Firewall, Protokoll
package main

import (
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

const (
	hkeyCurrentUser = 0x80000001
	runKey          = `Software\Microsoft\Windows\CurrentVersion\Run`
	runValue        = "StreamDeckHelper"
	fwRuleName      = "StreamDeck Helper (exe)"
)

func exePath() string {
	p, _ := os.Executable()
	return p
}

func openRunKey() (uintptr, bool) {
	var h uintptr
	r, _, _ := pRegOpenKeyExW.Call(hkeyCurrentUser, uintptr(unsafe.Pointer(u16(runKey))), 0, 0x20019|0x20006, uintptr(unsafe.Pointer(&h)))
	return h, r == 0
}

// AutostartPath liefert den eingetragenen Befehl ("" = kein Autostart)
func AutostartPath() string {
	h, ok := openRunKey()
	if !ok {
		return ""
	}
	defer pRegCloseKey.Call(h)
	var typ, size uint32
	if r, _, _ := pRegQueryValueExW.Call(h, uintptr(unsafe.Pointer(u16(runValue))), 0, uintptr(unsafe.Pointer(&typ)), 0, uintptr(unsafe.Pointer(&size))); r != 0 || size < 2 {
		return ""
	}
	buf := make([]uint16, size/2+1)
	pRegQueryValueExW.Call(h, uintptr(unsafe.Pointer(u16(runValue))), 0, uintptr(unsafe.Pointer(&typ)), uintptr(unsafe.Pointer(&buf[0])), uintptr(unsafe.Pointer(&size)))
	return syscall.UTF16ToString(buf)
}

func SetAutostart(on bool) error {
	h, ok := openRunKey()
	if !ok {
		return fmt.Errorf("Registry nicht beschreibbar")
	}
	defer pRegCloseKey.Call(h)
	if !on {
		pRegDeleteValueW.Call(h, uintptr(unsafe.Pointer(u16(runValue))))
		return nil
	}
	val, _ := syscall.UTF16FromString(`"` + exePath() + `"`)
	r, _, _ := pRegSetValueExW.Call(h, uintptr(unsafe.Pointer(u16(runValue))), 0, 1 /*REG_SZ*/, uintptr(unsafe.Pointer(&val[0])), uintptr(len(val)*2))
	if r != 0 {
		return fmt.Errorf("Autostart konnte nicht eingetragen werden (%d)", r)
	}
	return nil
}

func hiddenCmd(name string, args ...string) *exec.Cmd {
	c := exec.Command(name, args...)
	c.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	return c
}

// FirewallRuleExists prüft, ob unsere Firewall-Regel existiert (ohne Administratorrechte)
func FirewallRuleExists() bool {
	err := hiddenCmd("netsh", "advfirewall", "firewall", "show", "rule", "name="+fwRuleName).Run()
	return err == nil
}

// AddFirewallRule fragt per UAC nach Administratorrechten und gibt die .exe in der Firewall frei
func AddFirewallRule(hwnd uintptr) error {
	params := fmt.Sprintf(`advfirewall firewall add rule name="%s" dir=in action=allow enable=yes profile=any program="%s"`, fwRuleName, exePath())
	return shellExecute(hwnd, "runas", "netsh.exe", params, SW_HIDE)
}

// ---- Protokoll ----

var (
	logMu   sync.Mutex
	logFile *os.File
)

func logPath() string { return filepath.Join(ConfigDir(), "streamdeck-helper.log") }

func openLog() {
	os.MkdirAll(ConfigDir(), 0o755)
	p := logPath()
	if st, err := os.Stat(p); err == nil && st.Size() > 256*1024 {
		os.Rename(p, p+".alt")
	}
	logFile, _ = os.OpenFile(p, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
}

func logf(format string, a ...any) {
	logMu.Lock()
	defer logMu.Unlock()
	if logFile == nil {
		return
	}
	line := time.Now().Format("2006-01-02 15:04:05 ") + strings.TrimSpace(fmt.Sprintf(format, a...)) + "\r\n"
	logFile.WriteString(line)
}
