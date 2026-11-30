#pragma once
#include <stdint.h>
#include <stdbool.h>

// Füllt rgb (px*px*3 Byte) mit Hintergrundfarbe bg und zentriertem Text
// (bis zu 3 Zeilen, UTF-8, Zeile 1 größer). Farben als 0xRRGGBB.
// flip = Bild um 180° drehen (Stream Deck MK.2 / XL erwarten das).
void tile_render(uint8_t *rgb, int px, uint32_t bg, uint32_t fg,
                 const char *line1, const char *line2, const char *line3, bool flip);
