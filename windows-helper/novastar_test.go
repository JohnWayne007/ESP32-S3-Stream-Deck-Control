package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// fakeVX400: Weboberflächen-Schnittstelle des VX400 (Aufbau wie am Gerät gelesen)
func fakeVX400(t *testing.T, mode string) (*httptest.Server, *map[string]int, *[]string) {
	ftb := map[string]int{"wall": 1, "mvr": 0}
	var log []string
	tok := novaJWT("SN1", "1796982440206")
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("port") != "8088" || r.Header.Get("protocol") != "http" || r.Header.Get("ip") == "" {
			io.WriteString(w, `{"code":500,"message":"fehlende Kopfzeilen"}`)
			return
		}
		log = append(log, r.Method+" "+r.URL.Path)
		if r.URL.Path == "/unico/v1/node/open-detail" {
			io.WriteString(w, `{"code":0,"data":{"sn":"SN1","startTime":"1796982440206"}}`)
			return
		}
		if r.Header.Get("Authorization") != tok {
			io.WriteString(w, `{"code":8273,"message":": token is not correct"}`)
			return
		}
		switch r.URL.Path {
		case "/unico/v1/preset":
			io.WriteString(w, `{"code":0,"data":{"list":[{"guid":"p1","serial":2,"name":"HDMI IN","screens":[{"guid":"wall"}]}]}}`)
		case "/unico/v1/preset/apply":
			var b struct {
				Serial   int    `json:"serial"`
				PresetID string `json:"presetId"`
			}
			json.NewDecoder(r.Body).Decode(&b)
			log = append(log, "apply "+b.PresetID)
			io.WriteString(w, `{"code":0}`)
		case "/unico/v1/screen/list-detail":
			b, _ := json.Marshal(map[string]any{"code": 0, "data": map[string]any{"list": []any{
				map[string]any{"screenIdObj": map[string]any{"guid": "mvr", "type": 8}, "name": "MVR ", "ftb": map[string]any{"enable": ftb["mvr"], "time": 500}},
				map[string]any{"screenIdObj": map[string]any{"guid": "wall", "type": 32}, "name": "Anzeigetafel", "ftb": map[string]any{"enable": ftb["wall"], "time": 1000}},
			}}})
			w.Write(b)
		case "/unico/v1/ucenter/screen/ftb":
			if mode == "put" {
				w.WriteHeader(404)
				return
			}
			fallthrough
		case "/unico/v1/screen/ftb":
			var b struct {
				ScreenGuidList []string `json:"screenGuidList"`
				Ftb            struct{ Enable, Time int }
			}
			json.NewDecoder(r.Body).Decode(&b)
			if len(b.ScreenGuidList) != 1 || b.ScreenGuidList[0] != "wall" || b.Ftb.Time != 1000 {
				t.Errorf("falscher Befehl: %+v", b)
			}
			ftb["wall"] = b.Ftb.Enable
			io.WriteString(w, `{"code":0}`)
		default:
			w.WriteHeader(404)
		}
	}))
	return srv, &ftb, &log
}

func TestNovastarUnblack(t *testing.T) {
	for _, mode := range []string{"ucenter", "put"} {
		srv, ftb, log := fakeVX400(t, mode)
		n, err := NewNovastar(srv.URL + "/web/unico/unicos/index.html")
		if err != nil {
			t.Fatal(err)
		}
		changed, err := n.Unblack()
		if err != nil || !changed || (*ftb)["wall"] != 0 || (*ftb)["mvr"] != 0 {
			t.Fatalf("%s: changed=%v err=%v ftb=%v log=%v", mode, changed, err, *ftb, *log)
		}
		changed, err = n.Unblack()
		if err != nil || changed {
			t.Fatalf("%s: schon hell, trotzdem geschaltet: %v %v", mode, changed, err)
		}
		srv.Close()
	}
}

func TestNovastarAddress(t *testing.T) {
	n, err := NewNovastar("10.20.10.76")
	if err != nil || n.Host != "10.20.10.76" || n.WebPort != 19999 {
		t.Fatal(n, err)
	}
	if _, err := NewNovastar(""); err == nil {
		t.Fatal("leere Adresse")
	}
	n, _ = NewNovastar("http://127.0.0.1:1")
	if _, err := n.Unblack(); err == nil || !strings.Contains(err.Error(), "nicht erreichbar") {
		t.Fatal(err)
	}
}
