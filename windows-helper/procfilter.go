// Welche „ScoreIn Studio.exe“-Prozesse gehören wirklich zu ScoreIn?
package main

import "strings"

const scoreInExeName = "ScoreIn Studio.exe"

type procInfo struct {
	ppid uint32
	name string
}

// isNuLigaTool: Der nuLiga-Import (ScoreIn-nuLiga.exe) startet seinen Server mit
// „ScoreIn Studio.exe“ im Node-Modus. Diese Prozesse tragen denselben Namen wie
// ScoreIn, dürfen beim Neustart von ScoreIn aber nicht beendet werden.
// Erkennung: irgendwo in der Elternkette steht ScoreIn-nuLiga.exe.
func isNuLigaTool(t map[uint32]procInfo, pid uint32) bool {
	cur := pid
	for i := 0; i < 12; i++ {
		p, ok := t[cur]
		if !ok || p.ppid == 0 || p.ppid == cur {
			return false
		}
		parent, ok := t[p.ppid]
		if !ok {
			return false
		}
		if strings.HasPrefix(strings.ToLower(parent.name), "scorein-nuliga") {
			return true
		}
		cur = p.ppid
	}
	return false
}

// scoreInPIDsFrom: alle ScoreIn-Prozesse außer denen des nuLiga-Imports
func scoreInPIDsFrom(t map[uint32]procInfo) map[uint32]bool {
	pids := map[uint32]bool{}
	for pid, p := range t {
		if strings.EqualFold(p.name, scoreInExeName) && !isNuLigaTool(t, pid) {
			pids[pid] = true
		}
	}
	return pids
}
