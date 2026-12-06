// Einstellungen des Stream-Deck-Helpers (streamdeck-helper.ini)
package main

import (
	"bufio"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

const iniName = "streamdeck-helper.ini"

type Config struct {
	Port     int      // TCP-Port, auf dem der Helper Befehle annimmt
	Key      string   // gemeinsamer Schlüssel mit ESP / Tablet-App
	Step     int      // Schrittweite für leiser/lauter in Prozent
	Allowed  []string // erlaubte Absender (IP-Adressen); dieser PC selbst ist immer erlaubt
	AllowAll bool     // jeder im Netz darf (nur der Schlüssel schützt)
	EspAddr  string   // Adresse des ESP für "Vom ESP übernehmen"
	Asked    bool     // Erststart-Fragen (Autostart/Firewall) wurden schon gestellt
	OutID    string   // bevorzugtes Ausgabegerät (Windows-Geräte-ID), leer = keine Vorgabe
	OutName  string   // dessen Name (Anzeige; Ersatz, falls sich die ID ändert)
	// ScoreIn-Steuerung
	ScoreInPath string // leer = automatisch suchen
	CDPPort     int    // Fernsteuer-Port von ScoreIn (nur 127.0.0.1)
	GameHome    string // Spiel, das „ScoreIn mit Spiel starten“ öffnet
	GameAway    string
}

func DefaultConfig() Config {
	return Config{Port: 8765, Step: 5, EspAddr: "streamdeck-bridge", CDPPort: 9222, GameHome: "Heim", GameAway: "Gast"}
}

// ParseINI liest key=value-Zeilen; unbekannte Schlüssel und [Abschnitte] werden ignoriert.
func ParseINI(r io.Reader, c *Config) error {
	sc := bufio.NewScanner(r)
	for sc.Scan() {
		line := strings.TrimSpace(strings.TrimPrefix(sc.Text(), "\uFEFF"))
		if line == "" || line[0] == ';' || line[0] == '#' || line[0] == '[' {
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		k = strings.ToLower(strings.TrimSpace(k))
		v = strings.TrimSpace(v)
		switch k {
		case "port":
			if n, err := strconv.Atoi(v); err == nil && n > 0 && n < 65536 {
				c.Port = n
			}
		case "key":
			c.Key = v
		case "step":
			if n, err := strconv.Atoi(v); err == nil && n >= 1 && n <= 50 {
				c.Step = n
			}
		case "allowed":
			c.Allowed = SplitIPs(v)
		case "allow_all":
			c.AllowAll = v == "1" || strings.EqualFold(v, "true") || strings.EqualFold(v, "ja")
		case "esp":
			c.EspAddr = v
		case "asked":
			c.Asked = v == "1"
		case "output_id":
			c.OutID = v
		case "output":
			c.OutName = v
		case "scorein_path":
			c.ScoreInPath = v
		case "scorein_port":
			if n, err := strconv.Atoi(v); err == nil && n > 1024 && n < 65536 {
				c.CDPPort = n
			}
		case "game_home":
			if v != "" {
				c.GameHome = v
			}
		case "game_away":
			if v != "" {
				c.GameAway = v
			}
		}
	}
	return sc.Err()
}

// ParsePS1 liest die Einstellungen aus einem Helper-Skript (vom ESP-Webinterface oder aus der
// Tablet-App): $Port, $Key, $Step und $Allowed = @("ip", ...). Leeres $Allowed = alle Geräte.
func ParsePS1(r io.Reader) (Config, error) {
	c := Config{Step: 5}
	sc := bufio.NewScanner(r)
	found := 0
	for sc.Scan() {
		line := strings.TrimSpace(strings.TrimPrefix(sc.Text(), "\uFEFF"))
		if !strings.HasPrefix(line, "$") {
			continue
		}
		name, val, ok := strings.Cut(line[1:], "=")
		if !ok {
			continue
		}
		name = strings.ToLower(strings.TrimSpace(name))
		val = strings.TrimSpace(val)
		if i := strings.Index(val, "#"); i >= 0 && name != "key" {
			val = strings.TrimSpace(val[:i])
		}
		switch name {
		case "port":
			if n, err := strconv.Atoi(val); err == nil && n > 0 && n < 65536 {
				c.Port = n
				found++
			}
		case "key":
			if q := quoted(val); len(q) > 0 {
				c.Key = q[0]
				found++
			}
		case "step":
			if n, err := strconv.Atoi(val); err == nil && n >= 1 && n <= 50 {
				c.Step = n
			}
		case "allowed":
			if !strings.HasPrefix(val, "@(") {
				continue
			}
			c.Allowed = nil
			for _, ip := range quoted(val) {
				if p := net.ParseIP(ip); p != nil && !p.IsLoopback() {
					c.Allowed = append(c.Allowed, ip)
				}
			}
			c.AllowAll = len(quoted(val)) == 0
		}
		if found == 2 && c.Port != 0 && c.Key != "" && strings.Contains(line, "Allowed") {
			break
		}
	}
	if c.Key == "" || c.Port == 0 || strings.Contains(c.Key, "@@") {
		return c, fmt.Errorf("In der Datei wurden kein Schlüssel und Port gefunden – ist es ein Stream-Deck-Helper-Skript?")
	}
	return c, nil
}

// quoted liefert alle Texte in "..." bzw. '...'
func quoted(s string) []string {
	var out []string
	for {
		i := strings.IndexAny(s, "\"'")
		if i < 0 {
			return out
		}
		q := s[i]
		j := strings.IndexByte(s[i+1:], q)
		if j < 0 {
			return out
		}
		out = append(out, s[i+1:i+1+j])
		s = s[i+2+j:]
	}
}

// Merge übernimmt importierte Werte; erlaubte Geräte werden ergänzt (z.B. Tablet bleibt erlaubt)
func (c Config) Merge(im Config) Config {
	c.Port, c.Key = im.Port, im.Key
	if im.Step > 0 {
		c.Step = im.Step
	}
	if im.AllowAll {
		c.AllowAll = true
	}
	for _, ip := range im.Allowed {
		dup := false
		for _, x := range c.Allowed {
			if x == ip {
				dup = true
			}
		}
		if !dup {
			c.Allowed = append(c.Allowed, ip)
		}
	}
	if im.EspAddr != "" {
		c.EspAddr = im.EspAddr
	}
	return c
}

func SplitIPs(s string) []string {
	var out []string
	for _, f := range strings.FieldsFunc(s, func(r rune) bool { return r == ',' || r == ';' || r == ' ' }) {
		if f != "" {
			out = append(out, f)
		}
	}
	return out
}

func b01(b bool) string {
	if b {
		return "1"
	}
	return "0"
}

func (c Config) INI() string {
	var b strings.Builder
	b.WriteString("; Einstellungen für den Stream-Deck-Helper (Windows)\r\n")
	b.WriteString("; Diese Datei neben streamdeck-helper.exe legen oder im Programm unter \"Einstellungen\" ändern.\r\n")
	b.WriteString("[helper]\r\n")
	fmt.Fprintf(&b, "port=%d\r\n", c.Port)
	fmt.Fprintf(&b, "key=%s\r\n", c.Key)
	fmt.Fprintf(&b, "step=%d\r\n", c.Step)
	b.WriteString("; erlaubte Geräte (IP-Adressen, durch Komma getrennt) - dieser PC ist immer erlaubt\r\n")
	fmt.Fprintf(&b, "allowed=%s\r\n", strings.Join(c.Allowed, ","))
	b.WriteString("; 1 = jedes Gerät im Netz darf Befehle senden (dann schützt nur der Schlüssel)\r\n")
	fmt.Fprintf(&b, "allow_all=%s\r\n", b01(c.AllowAll))
	fmt.Fprintf(&b, "esp=%s\r\n", c.EspAddr)
	fmt.Fprintf(&b, "asked=%s\r\n", b01(c.Asked))
	b.WriteString("; bevorzugtes Ausgabegerät - schaltet Windows um, stellt der Helper es zurück (leer = keine Vorgabe)\r\n")
	fmt.Fprintf(&b, "output=%s\r\n", c.OutName)
	fmt.Fprintf(&b, "output_id=%s\r\n", c.OutID)
	b.WriteString("; ScoreIn: Spiel für „ScoreIn mit Spiel starten“ (Heim / Gast), Programmpfad (leer = automatisch), Fernsteuer-Port\r\n")
	fmt.Fprintf(&b, "game_home=%s\r\n", c.GameHome)
	fmt.Fprintf(&b, "game_away=%s\r\n", c.GameAway)
	fmt.Fprintf(&b, "scorein_path=%s\r\n", c.ScoreInPath)
	fmt.Fprintf(&b, "scorein_port=%d\r\n", c.CDPPort)
	return b.String()
}

// Validate prüft die Eingaben aus dem Einstellungsfenster
func (c Config) Validate() error {
	if len(c.Key) < 4 || len(c.Key) > 63 {
		return fmt.Errorf("Der Schlüssel muss 4 bis 63 Zeichen lang sein.")
	}
	for _, r := range c.Key {
		if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '-' || r == '_' || r == '.') {
			return fmt.Errorf("Der Schlüssel darf nur Buchstaben (ohne Umlaute), Ziffern und - _ . enthalten.")
		}
	}
	if c.Port < 1 || c.Port > 65535 {
		return fmt.Errorf("Der Port muss zwischen 1 und 65535 liegen.")
	}
	if strings.TrimSpace(c.GameHome) == "" || strings.TrimSpace(c.GameAway) == "" {
		return fmt.Errorf("Bitte Heim- und Gastmannschaft des ScoreIn-Spiels eintragen.")
	}
	if c.Step < 1 || c.Step > 50 {
		return fmt.Errorf("Die Schrittweite muss zwischen 1 und 50 %% liegen.")
	}
	for _, a := range c.Allowed {
		if net.ParseIP(a) == nil {
			return fmt.Errorf("„%s“ ist keine gültige IP-Adresse.", a)
		}
	}
	return nil
}

// Speicherort: neben der .exe, falls dort schon eine INI liegt oder der Ordner beschreibbar ist,
// sonst %APPDATA%\StreamDeck-Helper
func exeDir() string {
	p, err := os.Executable()
	if err != nil {
		return "."
	}
	return filepath.Dir(p)
}

func appDataDir() string {
	d := os.Getenv("APPDATA")
	if d == "" {
		d = os.TempDir()
	}
	return filepath.Join(d, "StreamDeck-Helper")
}

func writable(dir string) bool {
	f, err := os.CreateTemp(dir, ".schreibtest-*")
	if err != nil {
		return false
	}
	name := f.Name()
	f.Close()
	os.Remove(name)
	return true
}

var cfgPath string // gewählter Pfad der INI

func ConfigDir() string { return filepath.Dir(cfgPath) }

func LoadConfig() (Config, bool) {
	c := DefaultConfig()
	candidates := []string{filepath.Join(exeDir(), iniName), filepath.Join(appDataDir(), iniName)}
	for _, p := range candidates {
		f, err := os.Open(p)
		if err != nil {
			continue
		}
		ParseINI(f, &c)
		f.Close()
		cfgPath = p
		return c, true
	}
	if writable(exeDir()) {
		cfgPath = candidates[0]
	} else {
		cfgPath = candidates[1]
	}
	return c, false
}

func SaveConfig(c Config) error {
	if err := os.MkdirAll(filepath.Dir(cfgPath), 0o755); err != nil {
		return err
	}
	tmp := cfgPath + ".neu"
	if err := os.WriteFile(tmp, []byte("\uFEFF"+c.INI()), 0o644); err != nil {
		// Ordner der .exe doch nicht beschreibbar -> AppData
		if filepath.Dir(cfgPath) != appDataDir() {
			cfgPath = filepath.Join(appDataDir(), iniName)
			return SaveConfig(c)
		}
		return err
	}
	return os.Rename(tmp, cfgPath)
}
