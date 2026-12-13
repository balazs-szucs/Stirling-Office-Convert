Synthesized ActualText expansion specimen (FD519).

One page, five marked-content cases (all glyphs deliberately differ from
the replacement text):

  1. /Span <</ActualText ()>> BDC (GhostWord) EMC
       empty replacement deletes the glyphs it covers
  2. /Span <</ActualText (Replacement)>> BDC over two lines
       (FirstLine / SecondLine): replacement stands as one run
  3. (Hello) /Span <</ActualText ( )>> BDC (X) EMC (World)
       whitespace-only replacement becomes the word space
  4. (An ) /Span <</ActualText (example)>> BDC (exam-) EMC, next line (ple)
       hyphenated word split across lines takes its replacement in place
  5. nested: outer /ActualText (AA BB CC) around an inner
     /ActualText (INNER): the outer replacement covers the whole sequence

Oracles on input.pdf:
  MuPDF 1.28.5 `mutool draw -F txt` and Poppler `pdftotext -layout` both
  delete GhostWord, insert the space, and replace in cases 2 and 4
  (MuPDF additionally splits the replacements across lines and repeats
  case 5's outer text around the inner one; Poppler keeps INNER and the
  drawn "cc" in case 5 instead of the outer replacement).

SOC fixed build (OfficeConvert TXT, output.txt):
  Before / Replacement / Hello World / An example / AA BB CC

Pre-fix SOC kept GhostWord, X and exam-/ple, and lost the Replacement
and example replacements: GlyphCollector.merge rejected spans whose
glyphs were blank-replaced, on other baselines, or not uniform, and
returned the drawn glyphs instead.
