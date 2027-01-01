package main

import "testing"

func TestApplyScoreIn(t *testing.T) {
	c := DefaultConfig()
	c.Key = "abcd"
	if _, err := ApplyScoreIn(c, ScoreInForm{Mode: "api"}); err == nil {
		t.Fatal("ohne Schlüssel")
	}
	if _, err := ApplyScoreIn(c, ScoreInForm{Mode: "api", APIKey: "k"}); err == nil {
		t.Fatal("ohne Spiel")
	}
	n, err := ApplyScoreIn(c, ScoreInForm{Mode: "api", APIKey: "k", GameID: "g", GameLabel: "A gegen B", Home: "A", Away: "B", HotkeyID: "h", HotkeyName: "H", HotkeyOn: true, LedUnblack: true, NovaURL: "1.2.3.4"})
	if err != nil || n.APIKey != "k" || n.GameHome != "A" || n.HotkeyName != "H" || n.APIURL != DefaultAPIURL {
		t.Fatal(err, n)
	}
	if _, err := ApplyScoreIn(n, ScoreInForm{Mode: "api", GameID: "g", HotkeyOn: true}); err == nil {
		t.Fatal("Hotkey angehakt, aber keiner gewählt")
	}
	n2, err := ApplyScoreIn(n, ScoreInForm{Mode: "api", GameID: "g", GameLabel: "A gegen B", NovaURL: "x"})
	if err != nil || n2.APIKey != "k" || n2.HotkeyName != "" {
		t.Fatal("Schlüssel behalten / Hotkey leeren", err, n2)
	}
	if _, err := ApplyScoreIn(c, ScoreInForm{APIKey: "k", GameID: "g", LedUnblack: true}); err == nil {
		t.Fatal("LED ohne Adresse")
	}
}
