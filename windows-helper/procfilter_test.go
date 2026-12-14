package main

import "testing"

func TestScoreInPIDsSkipsNuLiga(t *testing.T) {
	tab := map[uint32]procInfo{
		4:   {0, "System"},
		100: {4, "explorer.exe"},
		200: {100, "ScoreIn Studio.exe"}, // ScoreIn (Hauptprozess)
		201: {200, "ScoreIn Studio.exe"}, // GPU/Renderer
		202: {200, "ScoreIn Studio.exe"},
		300: {100, "ScoreIn-nuLiga.exe"},
		301: {300, "ScoreIn Studio.exe"}, // nuLiga-Server (Wächter)
		302: {301, "ScoreIn Studio.exe"}, // nuLiga-Server (Arbeiter)
		400: {999, "ScoreIn Studio.exe"}, // Eltern unbekannt -> gehört zu ScoreIn
		500: {500, "ScoreIn Studio.exe"}, // Schleife
	}
	got := scoreInPIDsFrom(tab)
	for _, pid := range []uint32{200, 201, 202, 400, 500} {
		if !got[pid] {
			t.Errorf("PID %d fehlt", pid)
		}
	}
	for _, pid := range []uint32{301, 302} {
		if got[pid] {
			t.Errorf("PID %d (nuLiga) darf nicht dabei sein", pid)
		}
	}
}
