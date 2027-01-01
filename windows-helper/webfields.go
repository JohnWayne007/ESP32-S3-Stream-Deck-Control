package main

import (
	"errors"
	"regexp"
	"strconv"
	"strings"
)

var (
	studioRe = regexp.MustCompile(`[?&]studioToken=([A-Za-z0-9_-]{8,128})`)
	deckRe   = regexp.MustCompile(`deck[^\s]*?[?&]token=([A-Za-z0-9_-]{8,128})`)
	portRe   = regexp.MustCompile(`^https?://[A-Za-z0-9.-]+:(\d{1,5})`)
)

// parseWebToken: aus einem eingefügten ScoreIn-Link oder einem reinen Token den Token (und ggf. Port) lesen.
// "" = Feld leer (behalten), "-" = löschen.
func parseWebToken(in string, deck bool) (tok string, port int, del bool, err error) {
	in = strings.TrimSpace(in)
	if in == "" {
		return "", 0, false, nil
	}
	if in == "-" {
		return "", 0, true, nil
	}
	if strings.Contains(in, "://") {
		if m := portRe.FindStringSubmatch(in); m != nil {
			port, _ = strconv.Atoi(m[1])
		}
		re := studioRe
		if deck {
			re = deckRe
		}
		if m := re.FindStringSubmatch(in); m != nil {
			return m[1], port, false, nil
		}
		if deck {
			return "", 0, false, errors.New("Spielsteuerung: im Link fehlt „#/deck?token=…“")
		}
		return "", 0, false, errors.New("Fernbedienung: im Link fehlt „?studioToken=…“")
	}
	if !tokenRe.MatchString(in) {
		return "", 0, false, errors.New("Token ungültig (8–128 Zeichen: Buchstaben, Ziffern, - _)")
	}
	return in, 0, false, nil
}

// applyWebFields übernimmt die Felder „ScoreIn-Webseiten“ aus dem Einstellungsfenster
func applyWebFields(c Config, studio, deck, nuliga string) (Config, error) {
	t, p, del, err := parseWebToken(studio, false)
	if err != nil {
		return c, err
	}
	if del {
		c.SIStudioToken = ""
	} else if t != "" {
		c.SIStudioToken = t
	}
	if p > 0 {
		c.SIPort = p
	}
	t, p, del, err = parseWebToken(deck, true)
	if err != nil {
		return c, err
	}
	if del {
		c.SIDeckToken = ""
	} else if t != "" {
		c.SIDeckToken = t
	}
	if p > 0 {
		c.SIPort = p
	}
	nuliga = strings.TrimSpace(nuliga)
	if nuliga != "" && !regexp.MustCompile(`^https?://\S+$`).MatchString(nuliga) {
		return c, errors.New("NuLiga-Adresse muss mit http:// oder https:// beginnen")
	}
	c.NuligaURL = nuliga
	return c, nil
}
