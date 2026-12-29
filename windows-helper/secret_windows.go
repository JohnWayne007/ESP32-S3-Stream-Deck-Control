// API-Schlüssel verschlüsselt speichern: Windows-DPAPI (CryptProtectData), nur unter dem
// angemeldeten Windows-Benutzer auf diesem PC wieder lesbar.
package main

import (
	"encoding/base64"
	"errors"
	"strings"
	"syscall"
	"unsafe"
)

var (
	crypt32             = syscall.NewLazyDLL("crypt32.dll")
	pCryptProtectData   = crypt32.NewProc("CryptProtectData")
	pCryptUnprotectData = crypt32.NewProc("CryptUnprotectData")
	pLocalFree          = kernel32.NewProc("LocalFree")
	secretEntropy       = []byte("StreamDeck-Helper ScoreIn-API")
)

type dataBlob struct {
	n uint32
	p *byte
}

func blob(b []byte) dataBlob {
	if len(b) == 0 {
		return dataBlob{}
	}
	return dataBlob{n: uint32(len(b)), p: &b[0]}
}

func (d dataBlob) bytes() []byte {
	if d.p == nil || d.n == 0 {
		return nil
	}
	out := make([]byte, d.n)
	copy(out, unsafe.Slice(d.p, d.n))
	return out
}

const cryptUIForbidden = 0x1

func protectSecret(s string) string {
	if s == "" {
		return ""
	}
	in, ent := blob([]byte(s)), blob(secretEntropy)
	var out dataBlob
	r, _, _ := pCryptProtectData.Call(uintptr(unsafe.Pointer(&in)), 0, uintptr(unsafe.Pointer(&ent)), 0, 0, cryptUIForbidden, uintptr(unsafe.Pointer(&out)))
	if r == 0 {
		return ""
	}
	defer pLocalFree.Call(uintptr(unsafe.Pointer(out.p)))
	return "dpapi:" + base64.StdEncoding.EncodeToString(out.bytes())
}

func unprotectSecret(v string) (string, error) {
	if v == "" {
		return "", nil
	}
	if !strings.HasPrefix(v, "dpapi:") {
		return "", errors.New("unbekanntes Format")
	}
	raw, err := base64.StdEncoding.DecodeString(v[6:])
	if err != nil {
		return "", err
	}
	in, ent := blob(raw), blob(secretEntropy)
	var out dataBlob
	r, _, e := pCryptUnprotectData.Call(uintptr(unsafe.Pointer(&in)), 0, uintptr(unsafe.Pointer(&ent)), 0, 0, cryptUIForbidden, uintptr(unsafe.Pointer(&out)))
	if r == 0 {
		return "", e
	}
	defer pLocalFree.Call(uintptr(unsafe.Pointer(out.p)))
	return string(out.bytes()), nil
}
