# Filter-alias fixture (FD765)

A one-page PDF whose page content stream is named `/Filter /Flatedecode`
(lowercase `d`) while its bytes are a valid zlib stream — the same defect as
the veraPDF fail fixture `6-1-6-2-t01-fail-b.pdf` traced in FD764.

- `input.pdf` — the misspelled input. `qpdf --check input.pdf` exits 2
  ("errors while decoding content stream"); the zlib payload itself decodes
  cleanly under `FlateDecode`.
- `output.pdf` — `PdfOptimizer.optimize` with `alwaysRewrite(true)` applied
  to `input.pdf`. The content stream's filter is the canonical
  `/FlateDecode`, the decoded content is unchanged, and
  `qpdf --check output.pdf` exits 0 ("No syntax or stream encoding errors
  found").

`FilterAliasTest` optimizes `input.pdf` and asserts the canonical filter
name and unchanged decoded content, asserts the same for this reference
`output.pdf`, and covers the two neighbouring cases: a misspelled filter
whose data does not decode under the canonical name is refused with
`PdfOptimizer.InvalidFilter` and no output file, while a truly unknown
filter name is still copied verbatim.
