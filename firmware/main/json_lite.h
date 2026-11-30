// Minimaler JSON-Tokenizer (ähnlich jsmn): zerlegt einen Text in Tokens mit
// Start-/Endposition, ohne Speicher zu kopieren. Dazu Helfer zum Suchen.
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef enum { JT_UNDEF = 0, JT_OBJECT, JT_ARRAY, JT_STRING, JT_PRIMITIVE } jtype_t;

typedef struct {
    jtype_t type;
    int start;      // Position im Text (bei Strings ohne Anführungszeichen)
    int end;        // exklusiv
    int size;       // Anzahl Kinder (Objekt: Schlüssel, Array: Elemente)
    int next;       // Index des nächsten Geschwister-Tokens (nach dem ganzen Teilbaum)
} jtok_t;

// Zerlegt js[0..len). Liefert Anzahl Tokens oder <0 bei Fehler
// (-1 zu wenige Tokens, -2 ungültig).
int json_parse(const char *js, size_t len, jtok_t *tok, int max_tok);

// Wert zu Schlüssel key im Objekt an Index obj, sonst -1
int json_obj_get(const char *js, const jtok_t *t, int obj, const char *key);
// i-tes Element im Array an Index arr, sonst -1
int json_arr_get(const jtok_t *t, int arr, int i);
// Vergleicht String-Token mit s
bool json_eq(const char *js, const jtok_t *t, int i, const char *s);
// Kopiert String (Escapes aufgelöst, \uXXXX -> UTF-8) nach out; "" wenn kein String
void json_str(const char *js, const jtok_t *t, int i, char *out, size_t n);
// Zahl/Boolean; def bei Fehlen
long json_int(const char *js, const jtok_t *t, int i, long def);
bool json_is_null(const char *js, const jtok_t *t, int i);
// Rohtext des Tokens (bei Strings inklusive Anführungszeichen) – zum Weiterreichen
void json_raw(const char *js, const jtok_t *t, int i, const char **p, int *len);

// Schreibt s als JSON-String (mit Anführungszeichen) in out; liefert Länge
size_t json_escape(const char *s, char *out, size_t n);
