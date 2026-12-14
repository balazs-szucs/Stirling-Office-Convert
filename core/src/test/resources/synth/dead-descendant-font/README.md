# dead-descendant-font

Minimal repro for a Type0 font whose descendant (CIDFont) object was
deleted: every byte of the descendant object is blanked to spaces, as in
the mutation-fuzz recipe (`object_delete` on a 17 KB `/BaseFont` CIDFont
object). The Type0 dictionary survives with `/Encoding /Identity-H` and a
`/ToUnicode` CMap mapping codes 1, 2, 3 to "A", "B", "C".

- `input.pdf` - one-page PDF showing "ABC" through that font, with the
  descendant object blanked. Open it in any viewer: the page renders
  (MuPDF reports "unknown cid font type" and repairs the file).
- `out.txt` - the text recovered from the file: "ABC". MuPDF's own text
  extraction of this fixture comes out empty, because it also cannot build
  the font without its descendant; the `/ToUnicode` map on the surviving
  Type0 dictionary is what makes the codes readable.

Before the fix, PDFBox refused to build the font at all ("Missing
descendant font dictionary"), so the text-select operator was skipped and
the glyphs were shown with the wrong font, splitting their two-byte codes
into garbage (on the original fuzz seed: recall 0.94 → 0.20 against MuPDF,
and 0 against the seed's true text). The loader now substitutes a stand-in
descendant (default width 1000) in memory, gated to Type0 fonts that have
a `/ToUnicode` but no usable descendant, so the codes keep their width and
map through `ToUnicode` exactly as stored.

Regression test:
`DamagedPdfLoadingTest.aType0FontWhoseDescendantWasDeletedKeepsItsText`
(which also checks that a dead descendant without `ToUnicode` is left
alone).
