Synthetic annotation-cache fixture.

input.pdf: 3 pages (612x792), each with 270 annotations (810 total) and one
body-text line ("alpha page body text", "bravo page body text",
"charlie page body text"):
  100 Text, 60 Square, 50 FreeText, 30 Link (URI), 10 Popup, 10 Widget,
  10 Highlight (with a shared normal appearance) annots per page.
Text, Square and FreeText annots have no appearance stream. SVG generates
appearances for Text and Square only; FreeText is the AP-less control that
stays undrawn. Link and Popup annots are excluded from appearance passes.

output.txt: PdfToText.text(input.pdf) golden output.

AnnotCacheTest asserts that one enumeration per page and one normal-appearance
resolution per candidate annotation serve every extract pass (glyphs, graphics,
widgets, links) and every SVG pass over the same document, and that the text
output above is unchanged.
