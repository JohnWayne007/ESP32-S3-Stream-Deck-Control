#pragma once
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>

// Kodiert ein RGB888-Bild (Breite/Höhe Vielfache von 8) als Baseline-JPEG.
// Rückgabe: Länge in Bytes, 0 bei Fehler (Puffer zu klein).
size_t jpeg_encode_rgb(const uint8_t *rgb, int width, int height, int quality, uint8_t *out, size_t cap);
