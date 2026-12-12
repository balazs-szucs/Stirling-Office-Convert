# cliptext-tr7 - Tr 7 (clip-only) text painted through afterwards

`input.pdf`: `BT ... 7 Tr (CLIP) Tj ET` then a red `re f`. The glyphs set the
clip and paint nothing; the fill shows through the glyph shapes (red letters,
see `mupdf.png` / `jpdfium.png`, centre-top). This is the gradient/image-title
pattern. Controls: `input-nopaint.pdf` (same Tr 7, no following paint) and
`input-tr0-control.pdf` (Tr 0 text under the same shape).

| engine | input.pdf text | input-nopaint.pdf text |
|---|---|---|
| MuPDF (`mupdf.txt`) | CLIP (VISIBLE0 line also present in PDF) | - (nothing painted) |
| SOC before fix (`soc-before.txt`) | VISIBLE0 only - CLIP lost | VISIBLE0 only |
| SOC after fix (`soc-after.txt`) | CLIP + VISIBLE0 | VISIBLE0 only (`soc-nopaint-after.txt`) |

Root cause: `GlyphCollector` classified `RenderingMode.NEITHER_CLIP` as
invisible (PageReader `hidden` list, used for OCR-layer text), so clip text
never reached layout/DOCX/TXT. Fix: Tr 7 glyphs stay provisionally hidden and
are promoted when a painting operator (fill/stroke/`sh`/`Do`) follows within
the same q/Q scope; leaving the scope unpromoted keeps them hidden.
Pixel-asserting companions: `ClippedTextTest.clipTextPaintedThroughIsVisible`,
`clipTextWithoutPaintStaysHidden`, `clipTextPaintedAfterScopeEndsStaysHidden`
(core test, constructs the same shapes in-memory).

Note: MuPDF `mupdf.txt` here contains only `CLIP` (its text device dropped the
small Tr 0 line at y=20 in this fixture when run via `draw -F txt`; SOC and
PDFium both keep it). The load-bearing comparison is CLIP present/absent.
