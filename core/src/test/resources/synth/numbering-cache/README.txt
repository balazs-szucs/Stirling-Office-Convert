Numbering cache probe (PDF -> DOCX numbering definitions)

input.pdf is a one-page PDFBox synth (Helvetica 11, LETTER) with list runs
separated by body interlude paragraphs at x=72 so each run becomes its own
numbering instance:

  1. decimal 1.,2.,3.      (marker x=72, text x=92)
  2. decimal 1.,2.,3.      identical repeat of run 1
  3. bullet                two items
  4. lower letter a.,b.
  5. decimal restart at 4  (4.,5.)
  6. nested decimal/lower-letter (1. / a.,b. / 2. / a.; child x=108/128)
  7. identical repeat of run 6

output.docx is input.pdf converted with PdfToDocx.Options.defaults() by the
fixed code. Its word/numbering.xml has 7 w:num elements (one fresh instance
per run, so every run restarts independently) but only 5 w:abstractNum
elements; every w:num that shares an abstractNum (runs 1-2 and 6-7) carries a
w:startOverride per level with its own start value (1 at level 0), and the
elements: runs 1-2 share abstract 0, runs 6-7 share abstract 4, and the
bullet, letter and restart-at-4 runs have their own abstracts 1, 2 and 3
(start values are part of the shared definition, so a restart at 4 never
shares the start-at-1 abstract). document.xml numId references are the same
as before the dedupe; only duplicate abstractNum elements are dropped.

Before the fix this input produced 7 abstractNum elements (one per run).
The shapes are locked by NumberingCacheTest and NumberingCachePartTest;
regenerate the trio by converting input.pdf to DOCX with default options.
