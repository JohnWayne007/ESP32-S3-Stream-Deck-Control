// Einstellungen des Stream-Deck-Helpers (streamdeck-helper.ini)
package main

import (
	"bufio"
	"errors"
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
	GameHome    string // Spiel, das „ScoreIn mit Spiel starten“ öffnet (Mannschaftsnamen, falls keine ID gewählt)
	GameAway    string
	GameID      string // in den Einstellungen ausgewähltes ScoreIn-Spiel (hat Vorrang vor den Namen)
	GameLabel   string // dessen Anzeige („Heim gegen Gast“)
	// Studio-API (ab ScoreIn 3.1, Add-on „Studio-API“)
	Mode   string // "cdp" = bisher (Fernsteuer-Port), "api" = Studio-API + Fernsteuer-Port zum Öffnen
	APIURL string // Adresse der Studio-API, Standard http://127.0.0.1:7710
	APIKey string // API-Schlüssel (in der INI mit Windows-DPAPI verschlüsselt)
	// Ablauf beim Spielstart (Reihenfolge: Spielzeit → öffnen → Reset → Black-Out → LED → Hotkey)
	SetHalf         bool   // Spielzeit vom Stream Deck ins Spiel übernehmen
	GameReset       bool   // Spiel zurücksetzen (Stand, Uhr, Ereignisse) – wie der Knopf „Reset“ in der Spielsteuerung
	HotkeyOn        bool   // Hotkey auslösen (nur API-Modus)
	HotkeyID        string // Hotkey, der nach dem Spielstart ausgelöst wird (nur API-Modus)
	HotkeyName      string
	ClearBlackout   bool   // Black-Out der ScoreIn-Ausgaben beim Spielstart ausschalten
	LedUnblack      bool   // „Schwarz“ der LED-Wand (Novastar VX400) beim Spielstart ausschalten
	NovaURL         string // Adresse der Novastar-Weboberfläche
	StartPreset     int    // Preset des VX400, das beim Spielstart geladen wird (falls nicht aktiv); 0 = keins
	StartPresetName string
	AutoBlack       bool   // LED-Wand schwarz, wenn so lange kein Tablet/ESP beim Helper anfragt
	Notify          string // Meldungen neben der Uhr: "all" (alle), "warn" (nur Warnungen/Fehler), "off" (keine)
	AutoBlackMin    int    // Minuten (1–240)
	HallURL         string // Hallen-TV (Handball Display System), z. B. https://handballtv.mbtec.de
	HallToken       string // Bearer-Token für das Hallen-TV (verschlüsselt gespeichert)
	// gemeinsam für Tablet-App und ESP (ab 2.7 nur noch hier gespeichert)
	CustomMin     int    // eigene Spielzeit (Taste „2 × N“), 1–99
	SIPort        int    // Port der ScoreIn-Webseiten am PC (Standard 5174)
	SIStudioToken string // Schlüssel der ScoreIn-Fernbedienung (?studioToken=…, verschlüsselt gespeichert)
	SIDeckToken   string // Schlüssel der ScoreIn-Spielsteuerung (#/deck?token=…, verschlüsselt gespeichert)
	NuligaURL     string // Adresse der NuLiga-Import-Seite, leer = http://<PC>:8777/
}

// GameText: Anzeige des eingestellten Spiels
func (c Config) GameText() string {
	if c.GameID != "" && c.GameLabel != "" {
		return c.GameLabel
	}
	return c.GameHome + " gegen " + c.GameAway
}

// APIMode: seit 2.6 gibt es nur noch die Studio-API (der Modus „Fernsteuer-Port“ ist entfernt).
func (c Config) APIMode() bool { return true }

func DefaultConfig() Config {
	return Config{Port: 8765, Step: 5, EspAddr: "streamdeck-bridge", CDPPort: 9222, GameHome: "Heim", GameAway: "Gast",
		AutoBlackMin: 15, Notify: "all", CustomMin: 25, SIPort: 5174, Mode: "api", APIURL: DefaultAPIURL, SetHalf: true, GameReset: true, HotkeyOn: true, ClearBlackout: true, LedUnblack: true, NovaURL: "http://10.20.10.76:19999", HallURL: DefaultHallTVURL}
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
		case "game_id":
			c.GameID = v
		case "game_label":
			c.GameLabel = v
		case "scorein_mode":
			if v == "api" || v == "cdp" {
				c.Mode = "api" // alter Wert „cdp“ wird zu „api“
			}
		case "scorein_api_url":
			if v != "" {
				c.APIURL = v
			}
		case "scorein_api_key":
			if s, err := unprotectSecret(v); err == nil {
				c.APIKey = s
			}
		case "set_half":
			c.SetHalf = v == "1"
		case "game_reset":
			c.GameReset = v == "1"
		case "start_hotkey_on":
			c.HotkeyOn = v == "1"
		case "start_hotkey_id":
			c.HotkeyID = v
		case "start_hotkey":
			c.HotkeyName = v
		case "clear_blackout":
			c.ClearBlackout = v == "1"
		case "led_unblack":
			c.LedUnblack = v == "1"
		case "novastar":
			c.NovaURL = v
		case "led_start_preset":
			if n, err := strconv.Atoi(v); err == nil && n >= 0 {
				c.StartPreset = n
			}
		case "notify":
			if v == "all" || v == "warn" || v == "off" {
				c.Notify = v
			}
		case "led_auto_black":
			c.AutoBlack = v == "1"
		case "led_auto_black_min":
			if n, err := strconv.Atoi(v); err == nil && n >= 1 && n <= 240 {
				c.AutoBlackMin = n
			}
		case "led_start_preset_name":
			c.StartPresetName = v
		case "custom_min":
			if n, err := strconv.Atoi(v); err == nil && n >= 1 && n <= 99 {
				c.CustomMin = n
			}
		case "scorein_web_port":
			if n, err := strconv.Atoi(v); err == nil && n > 0 && n < 65536 {
				c.SIPort = n
			}
		case "scorein_studio_token":
			if s, err := unprotectSecret(v); err == nil {
				c.SIStudioToken = s
			}
		case "scorein_deck_token":
			if s, err := unprotectSecret(v); err == nil {
				c.SIDeckToken = s
			}
		case "nuliga_url":
			c.NuligaURL = v
		case "halltv_url":
			c.HallURL = v
		case "halltv_token":
			if s, err := unprotectSecret(v); err == nil {
				c.HallToken = s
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
	b.WriteString("; Ausgewähltes ScoreIn-Spiel (Einstellungen → ScoreIn-Steuerung); leer = nach Heim/Gast suchen\r\n")
	fmt.Fprintf(&b, "game_id=%s\r\n", c.GameID)
	fmt.Fprintf(&b, "game_label=%s\r\n", c.GameLabel)
	b.WriteString("; Steuerung: cdp = über den Fernsteuer-Port (bisher), api = Studio-API (ScoreIn ab 3.1, Add-on)\r\n")
	fmt.Fprintf(&b, "scorein_mode=%s\r\n", c.Mode)
	fmt.Fprintf(&b, "scorein_api_url=%s\r\n", c.APIURL)
	b.WriteString("; API-Schlüssel, verschlüsselt (nur unter diesem Windows-Benutzer lesbar) - im Programm eintragen\r\n")
	fmt.Fprintf(&b, "scorein_api_key=%s\r\n", protectSecret(c.APIKey))
	b.WriteString("; Ablauf beim Spielstart (1 = ja): Spielzeit übernehmen, Spiel zurücksetzen, Hotkey auslösen\r\n")
	fmt.Fprintf(&b, "set_half=%s\r\n", b01(c.SetHalf))
	fmt.Fprintf(&b, "game_reset=%s\r\n", b01(c.GameReset))
	fmt.Fprintf(&b, "start_hotkey_on=%s\r\n", b01(c.HotkeyOn))
	b.WriteString("; Hotkey (Template), der nach dem Spielstart ausgelöst wird (nur API-Modus)\r\n")
	fmt.Fprintf(&b, "start_hotkey_id=%s\r\n", c.HotkeyID)
	fmt.Fprintf(&b, "start_hotkey=%s\r\n", c.HotkeyName)
	b.WriteString("; Beim Spielstart Black-Out ausschalten: ScoreIn-Ausgaben / LED-Wand (Novastar VX400)\r\n")
	fmt.Fprintf(&b, "clear_blackout=%s\r\n", b01(c.ClearBlackout))
	fmt.Fprintf(&b, "led_unblack=%s\r\n", b01(c.LedUnblack))
	fmt.Fprintf(&b, "novastar=%s\r\n", c.NovaURL)
	fmt.Fprintf(&b, "led_start_preset=%d\r\n", c.StartPreset)
	fmt.Fprintf(&b, "led_start_preset_name=%s\r\n", c.StartPresetName)
	fmt.Fprintf(&b, "notify=%s\r\n", NotifyMode(c))
	fmt.Fprintf(&b, "led_auto_black=%s\r\n", b01(c.AutoBlack))
	fmt.Fprintf(&b, "led_auto_black_min=%d\r\n", c.AutoBlackMin)
	b.WriteString("; Hallen-TV (Handball Display System): Adresse und Token (verschlüsselt)\r\n")
	fmt.Fprintf(&b, "halltv_url=%s\r\n", c.HallURL)
	fmt.Fprintf(&b, "halltv_token=%s\r\n", protectSecret(c.HallToken))
	b.WriteString("; Für Tablet-App und ESP: eigene Spielzeit, ScoreIn-Webseiten (Schlüssel verschlüsselt), NuLiga\r\n")
	fmt.Fprintf(&b, "custom_min=%d\r\n", c.CustomMin)
	fmt.Fprintf(&b, "scorein_web_port=%d\r\n", c.SIPort)
	fmt.Fprintf(&b, "scorein_studio_token=%s\r\n", protectSecret(c.SIStudioToken))
	fmt.Fprintf(&b, "scorein_deck_token=%s\r\n", protectSecret(c.SIDeckToken))
	fmt.Fprintf(&b, "nuliga_url=%s\r\n", c.NuligaURL)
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
	if c.GameID == "" && (strings.TrimSpace(c.GameHome) == "" || strings.TrimSpace(c.GameAway) == "") {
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

// ScoreInForm: Angaben des Bereichs „ScoreIn-Steuerung“ im Einstellungsfenster
type ScoreInForm struct {
	Mode            string
	APIURL          string
	APIKey          string // leer = gespeicherten behalten
	GameID          string
	GameLabel       string
	Home, Away      string
	HotkeyID        string
	HotkeyName      string
	SetHalf         bool
	GameReset       bool
	HotkeyOn        bool
	ClearBlackout   bool
	LedUnblack      bool
	NovaURL         string
	StartPreset     int
	StartPresetName string
	AutoBlack       bool
	AutoBlackMin    int
}

// ApplyScoreIn übernimmt die Angaben in die Einstellungen und prüft sie
func ApplyScoreIn(c Config, w ScoreInForm) (Config, error) {
	c.Mode = "api"
	c.APIURL = strings.TrimSpace(w.APIURL)
	if c.APIURL == "" {
		c.APIURL = DefaultAPIURL
	}
	if k := strings.TrimSpace(w.APIKey); k != "" {
		c.APIKey = k
	}
	c.GameID, c.GameLabel = strings.TrimSpace(w.GameID), strings.TrimSpace(w.GameLabel)
	if h := strings.TrimSpace(w.Home); h != "" {
		c.GameHome = h
	}
	if a := strings.TrimSpace(w.Away); a != "" {
		c.GameAway = a
	}
	c.HotkeyID, c.HotkeyName = strings.TrimSpace(w.HotkeyID), strings.TrimSpace(w.HotkeyName)
	if c.HotkeyID == "" {
		c.HotkeyName = ""
	}
	c.SetHalf, c.GameReset, c.HotkeyOn = w.SetHalf, w.GameReset, w.HotkeyOn
	c.ClearBlackout, c.LedUnblack, c.NovaURL = w.ClearBlackout, w.LedUnblack, strings.TrimSpace(w.NovaURL)
	c.StartPreset, c.StartPresetName = w.StartPreset, w.StartPresetName
	c.AutoBlack = w.AutoBlack
	if w.AutoBlackMin != 0 || w.AutoBlack {
		if w.AutoBlackMin < 1 || w.AutoBlackMin > 240 {
			return c, errors.New("LED-Wand automatisch schwarz: bitte 1 bis 240 Minuten eintragen.")
		}
		c.AutoBlackMin = w.AutoBlackMin
	}
	if c.AutoBlack && c.NovaURL == "" {
		return c, errors.New("Für „LED-Wand automatisch schwarz“ bitte die Adresse der LED-Wand (VX400) eintragen.")
	}
	if c.StartPreset > 0 && c.NovaURL == "" {
		return c, errors.New("Für das Preset beim Start bitte die Adresse der LED-Wand (VX400) eintragen.")
	}
	{
		if c.APIKey == "" {
			return c, errors.New("Für die Studio-API bitte den API-Schlüssel aus ScoreIn eintragen.")
		}
		if c.GameID == "" {
			return c, errors.New("Bitte das ScoreIn-Spiel wählen („Spiele und Hotkeys laden“).")
		}
		if c.HotkeyOn && c.HotkeyID == "" {
			return c, errors.New("Bitte den Hotkey wählen – oder den Haken bei „Hotkey auslösen“ entfernen.")
		}
	}
	if c.LedUnblack && c.NovaURL == "" {
		return c, errors.New("Für die LED-Wand bitte die Adresse des VX400 eintragen.")
	}
	return c, nil
}

// NotifyMode: gültiger Wert für „Meldungen neben der Uhr“ (leer/unbekannt = alle)
func NotifyMode(c Config) string {
	switch c.Notify {
	case "warn", "off":
		return c.Notify
	}
	return "all"
}

// NotifyAllowed: Meldung dieser Art (warning = Warnung/Fehler) anzeigen?
func NotifyAllowed(c Config, warning bool) bool {
	switch NotifyMode(c) {
	case "off":
		return false
	case "warn":
		return warning
	}
	return true
}
