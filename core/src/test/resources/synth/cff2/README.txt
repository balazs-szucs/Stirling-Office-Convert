Synthetic CFF2-flavoured OpenType case (FD458).

input.pdf: one page, Type0 (Identity-H) with a CIDFontType0 descendant whose
FontFile3 stream has /Subtype /OpenType and carries an OTTO program with a CFF2
outline table (1332 decoded bytes, 9 glyphs: .notdef space two C F H e l o).
The page shows "Hello CFF2" (content codes are glyph ids; ToUnicode maps them
back to the text; /W carries the hmtx widths at 1000 units per em).

The font was generated with fontTools: STIXGeneral.otf subset to the shown
glyphs, then its CFF table converted to CFF2 (fontTools.cffLib.CFFToCFF2).
subagents/fd458-cff2/work/make_synth.py regenerates input.pdf and
ProbeCFF2.otf deterministically from that system font.

output.pdf: optimize's PdfOptimizer (alwaysRewrite) applied to input.pdf.
The CFF2 program cannot be glyf-subset or CFF1-hollowed by the optimizer's
rewriters, so it is kept whole, byte for byte: FontFile3 /OpenType and the
CIDFontType0 descendant subtype are unchanged in the raw objects, and text
extraction still reads "Hello CFF2". (PDFBox loads such a font as a damaged
CIDFontType2 with its own substitute TrueType program, because it cannot draw
CFF2 outlines; that renaming exists only in PDFBox's in-memory model.)

Coverage:
- optimize Cff2FontTest: input optimizes to a byte-identical CFF2 program.
- pdfa Cff2EmbeddedFontTest: FontCheck rebuilds the font from its own
  converted outlines at PDF/A-1b and PDF/A-2b (veraPDF pass, no substitution).
- core html Cff2SynthTest (this trio): extraction, rendering, and the web-font
  path returning the embedded program whole instead of a substitute subset.
