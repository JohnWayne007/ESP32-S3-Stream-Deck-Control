//go:build !windows

package main

import (
	"encoding/base64"
	"errors"
	"strings"
)

// Außerhalb von Windows (nur Tests): Base64 statt DPAPI
func protectSecret(s string) string {
	if s == "" {
		return ""
	}
	return "b64:" + base64.StdEncoding.EncodeToString([]byte(s))
}

func unprotectSecret(v string) (string, error) {
	if v == "" {
		return "", nil
	}
	if !strings.HasPrefix(v, "b64:") {
		return "", errors.New("unbekanntes Format")
	}
	b, err := base64.StdEncoding.DecodeString(v[4:])
	return string(b), err
}
