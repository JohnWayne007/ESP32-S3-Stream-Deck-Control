// Einstellungen für Tablet-App und ESP – gespeichert nur im Helper.
//
//	GET /config      -> {"ok":true,"config":{"gameMin":25,"siPort":5174,"studioToken":"…","deckToken":"…","nuligaUrl":"",
//	                     "novaUrl":"…","hallConfigured":true,"apiConfigured":true}}
//	GET /config/set?gameMin=14&studioToken=…&deckToken=…&siPort=5174&nuligaUrl=…&novaUrl=…&autoBlack=1&autoBlackMin=15
//	                 (autoBlackLeft in /config: Sekunden bis „automatisch schwarz“, -1 = aus, 0 = geschaltet)
//	                 nur die angegebenen Werte werden geändert (leerer Wert = löschen)
package main

import (
	"encoding/json"
	"errors"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var tokenRe = regexp.MustCompile(`^[A-Za-z0-9_-]{8,128}$`)

func configJSON(c Config) string {
	b, _ := json.Marshal(map[string]any{
		"gameMin": c.CustomMin, "siPort": c.SIPort, "studioToken": c.SIStudioToken, "deckToken": c.SIDeckToken,
		"nuligaUrl": c.NuligaURL, "novaUrl": c.NovaURL, "startPreset": c.StartPreset, "startPresetName": c.StartPresetName,
		"autoBlack": c.AutoBlack, "autoBlackMin": c.AutoBlackMin, "autoBlackLeft": autoBlackLeft(c, time.Now()),
		"hallConfigured": c.HallURL != "" && c.HallToken != "", "apiConfigured": c.APIKey != "" && c.GameID != "",
	})
	return string(b)
}

// ApplyRemoteConfig übernimmt Werte aus /config/set (nur die übergebenen Schlüssel)
func ApplyRemoteConfig(c Config, q url.Values) (Config, []string, error) {
	var changed []string
	if q.Has("gameMin") {
		n, err := strconv.Atoi(strings.TrimSpace(q.Get("gameMin")))
		if err != nil || n < 1 || n > 99 {
			return c, nil, errors.New("gameMin muss 1 bis 99 sein")
		}
		c.CustomMin = n
		changed = append(changed, "eigene Spielzeit")
	}
	if q.Has("siPort") {
		n, err := strconv.Atoi(strings.TrimSpace(q.Get("siPort")))
		if err != nil || n < 1 || n > 65535 {
			return c, nil, errors.New("siPort ist kein gültiger Port")
		}
		c.SIPort = n
		changed = append(changed, "Port der ScoreIn-Webseiten")
	}
	for _, k := range []struct {
		key, name string
		dst       *string
	}{{"studioToken", "Schlüssel der Fernbedienung", &c.SIStudioToken}, {"deckToken", "Schlüssel der Spielsteuerung", &c.SIDeckToken}} {
		if !q.Has(k.key) {
			continue
		}
		v := strings.TrimSpace(q.Get(k.key))
		if v != "" && !tokenRe.MatchString(v) {
			return c, nil, errors.New(k.key + " hat ein ungültiges Format")
		}
		*k.dst = v
		changed = append(changed, k.name)
	}
	if q.Has("nuligaUrl") {
		v := strings.TrimSpace(q.Get("nuligaUrl"))
		if v != "" && !regexp.MustCompile(`^https?://\S+$`).MatchString(v) {
			return c, nil, errors.New("nuligaUrl muss mit http:// oder https:// beginnen")
		}
		c.NuligaURL = v
		changed = append(changed, "NuLiga-Adresse")
	}
	if q.Has("startPreset") {
		n, err := strconv.Atoi(strings.TrimSpace(q.Get("startPreset")))
		if err != nil || n < 0 {
			return c, nil, errors.New("startPreset ist keine gültige Nummer")
		}
		c.StartPreset, c.StartPresetName = n, strings.TrimSpace(q.Get("startPresetName"))
		changed = append(changed, "LED-Preset beim Spielstart")
	}
	if q.Has("autoBlack") {
		switch strings.TrimSpace(q.Get("autoBlack")) {
		case "1", "true", "on":
			c.AutoBlack = true
		case "0", "false", "off":
			c.AutoBlack = false
		default:
			return c, nil, errors.New("autoBlack muss 0 oder 1 sein")
		}
		changed = append(changed, "LED-Wand automatisch schwarz")
	}
	if q.Has("autoBlackMin") {
		n, err := strconv.Atoi(strings.TrimSpace(q.Get("autoBlackMin")))
		if err != nil || n < 1 || n > 240 {
			return c, nil, errors.New("autoBlackMin muss 1 bis 240 sein")
		}
		c.AutoBlackMin = n
		changed = append(changed, "Zeit für automatisch schwarz")
	}
	if q.Has("novaUrl") {
		v := strings.TrimSpace(q.Get("novaUrl"))
		if v != "" {
			if _, err := NewNovastar(v); err != nil {
				return c, nil, err
			}
		}
		c.NovaURL = v
		changed = append(changed, "Adresse der LED-Wand")
	}
	return c, changed, nil
}

func (s *Server) configCommand(path string, q url.Values, c Config, peer string) (string, string) {
	switch path {
	case "config":
		return "200 OK", `{"ok":true,"config":` + configJSON(c) + `}`
	case "config/set":
		n, changed, err := ApplyRemoteConfig(c, q)
		if err != nil {
			return "400 Bad Request", jsonErr(err.Error())
		}
		if len(changed) > 0 {
			if s.Save != nil {
				if err := s.Save(n); err != nil {
					return "500 Internal Server Error", jsonErr("Speichern fehlgeschlagen: " + err.Error())
				}
			} else {
				s.mu.Lock()
				s.cfg = n
				s.mu.Unlock()
			}
			s.Log("Einstellungen von %s geändert: %s", peer, strings.Join(changed, ", "))
		}
		return "200 OK", `{"ok":true,"config":` + configJSON(n) + `}`
	}
	return "404 Not Found", jsonErr("unbekannter Befehl")
}
