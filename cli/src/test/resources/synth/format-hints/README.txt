FD442 format hints: targeted refusals for unknown output formats.

input.pdf is a valid one-page PDF ("Hello FD442 format hints"), generated
byte-by-byte for this fixture so the refusal tests exercise a readable PDF
rather than a placeholder file.

The tests (MainTest.formatHintsRefuseEachKind...) drive the CLI with this
input and an unknown output format per hint class:

  mobi             -> suggests azw3 (Kindle retired MOBI send in 2022)
  fb2, kepub       -> suggests epub
  txtz             -> suggests txt
  htmlz            -> suggests html or epub
  pdb, pmlz, snb, tcr, lrf, lit, rb, oeb, zip
                   -> legacy/dead-format reason (zip: input package, not an
                      output) plus the nearest supported alternative
  anything else    -> generic control: the full supported-formats list

Each refusal must exit 2 and create no output file. The dormant path
(Main.pdfToOffice -> UnsupportedFormatException) carries the same refusal
text; OutputFormatTest pins it directly.

output.pdf is not stored: it is the control conversion. The same input
through --optimize must succeed and write a non-empty PDF, proving the
fixture itself is sound and only the unknown formats are refused.
