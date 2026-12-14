Glyph-width sync synth fixture (PDF/A-2b, veraPDF rule 6.2.11.5-1)

input.pdf
  One page showing "AB" in a simple embedded TrueType font built in code by
  GlyphWidthSyncTest.writeSimple (256 units per em, built with the project's
  TrueTypeWriter). hmtx advances: A = 128 (= 500 glyph-space units) and
  B = 154 (= 601.5625). The font dictionary /Widths deliberately disagree:
  A = 500 (matches rounded) and B = 600 (off by 1.5625, more than the
  unit PDF/A allows). The glyphs are plain squares; the advances are the point.

output.pdf
  input.pdf converted to PDF/A-2b with the branch CLI jar:
    JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :cli:shrunkJar
    JAVA_TOOL_OPTIONS=-Djava.awt.headless=true java -jar \
        cli/build/libs/stirling-office-convert-cli.jar input.pdf \
        --pdfa 2b -o output.pdf --overwrite
  The converter reports "Synchronized glyph widths in the font dictionaries
  with the embedded font programs" and rewrites B's width to 602
  (round(601.5625)); A's width is already consistent and is left alone.

Expected results (veraPDF 1.30.0, /opt/homebrew/bin/verapdf -f 2b)
  input.pdf:        fails 6.2.11.5-1 (1 check, B: 601.5625 vs 600)
  origin/main out:  fails only 6.2.11.5-1 (1 check, same message)
  this output.pdf:  compliant, 144 passed rules / 0 failed, 302 passed checks

Regression test: GlyphWidthSyncTest (simple TrueType and CIDFontType2 cases
of the same quantisation at 256 units per em; both fail on origin/main with
{6.2.11.5-1=1} and pass here). This mirrors filed 049 in the Kura
head-to-head, where a rebuilt CID font kept /DW 600 against a program
width of 601.5625.
