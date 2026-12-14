# FD77 synth formula fixture

`input.pdf` is built in code by `gen_input.py` (which imports the component
generator `gen_components.py`): per-glyph text runs at TeX geometry, no corpus
PDF. Fonts are claimed by `/BaseFont` name (`CMMI10`, `CMR10`, `CMR7`,
`CMSY10`) with WinAnsi encoding so ASCII glyphs stay themselves; the radical
is the Symbol-font glyph that extracts as `√`.

Lines, top to bottom:

1. Standalone TeX fraction `1/N` with a stroked fraction rule (the geometry
   the detector's glyph-level tests use; a fraction with surrounding main-line
   glyphs, or multi-token numerator/denominator rows, currently degrades to
   per-row formulas — see FD77 report).
2. TeX stacked scripts `x^2_i + y`.
3. TeX radical `= √(x+1)` with an overline rule.
4. Helvetica control with the line-1 fraction geometry (no TeX font names).

Regenerate: `python3 gen_input.py input.pdf` in this directory (the component
probe PDFs are rewritten alongside; only `input.pdf` is the fixture).

Expectations are in `expected.txt`; `FormulaPdfMathMlTest` asserts them.
