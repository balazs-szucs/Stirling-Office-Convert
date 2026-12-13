Synthetic fixture for the SVG form XObject cache (SvgFormCacheTest).

input.pdf is hand-built (stored, uncompressed streams) with:
- /Inner: blue-rect form, own empty resources, placed by /Leaf.
- /Leaf: green rect + (FORMTEXT) in its own /F1 Helvetica, then /Inner Do.
  The page binds /F1 to Times-Roman, so resolving text against the page
  resources instead of the leaf's changes every glyph position.
- /Mid: places /Leaf three times; the page places /Mid twice.
Page placements of /Leaf: 12 flat, 6 via /Mid, and 1 scaled x2 inside a
clip rectangle -- 19 FORMTEXT occurrences in all.
output.svg is the stock (per-placement parse) PdfToSvg output for page 1;
the cached render must reproduce it byte for byte.
