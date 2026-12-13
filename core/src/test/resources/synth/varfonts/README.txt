FD456 synth variable-font trio
===============================

input.pdf   One A6 page showing "AB A" in a fully embedded variable
            TrueType font (simple PDTrueTypeFont, WinAnsi).
output.pdf  input.pdf after PdfOptimizer.optimize (alwaysRewrite):
            the variable font program is kept whole, byte for byte.
README.txt  This file.

The variable font (SynthVar.ttf, 1428 bytes, not committed separately)
was generated with fontTools 4.69.1 varLib from two FontBuilder masters
sharing one point structure:

  glyphs   .notdef, space, A, B, Z   cmap: space=32 A=65 B=66 Z=90
  master 1 wght=400 (default)  A advance 700, outline (0,0)(500,0)(250,700)
                               B advance 650, Z advance 700
  master 2 wght=900            A advance 900, outline (0,0)(620,0)(310,760)
                               B advance 820, Z advance 880
  axis     wght 100..900, default 400
  instances Regular=400, Bold=700 (fvar named instances)

varLib.build_many over a designspace with those masters produces fvar,
gvar (A/B/Z point deltas plus phantom points) and HVAR advance deltas,
plus STAT. Instancing the result with fontTools at wght=700 gives
A=820/B=752/Z=808 and at wght=900 A=900/B=820/Z=880, which is how the
default-coordinate expectations in VarFontsSynthTest were derived.

"Z" is deliberately never shown. A subsetter that instances the font at
its default coordinates hollows Z (and drops fvar/gvar/HVAR/STAT);
keeping the variable font whole leaves Z outlined. That is the
observable difference this fixture pins: before the fix the optimizer
output program had neither fvar/gvar/HVAR/STAT nor a Z outline.

Both PDFs were written with PDFBox (PDTrueTypeFont.load with
subset=false), text "AB A" at 12pt. Dates/IDs in the files are whatever
PDFBox wrote at generation time; tests compare the decoded font
program, extracted text and rendered pixels, not file bytes.

Related tests (self-contained, no fixture font needed):
  optimize VariableFontsTest        injected minimal fvar/gvar/HVAR
                                    tables on LiberationSans
  pdfa     VariableFontCompactionTest  same injection, PDF/A keep-whole
  core     VarFontsSynthTest        this trio
