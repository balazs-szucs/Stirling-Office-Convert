Hostile PDF: the PAGE object's /Metadata stream is well-formed XMP with 150,000 flat property elements, over the 100,000-node bound every other XMP parse enforces (XmpBounds).
Attack: unbounded DOM growth kept verbatim on PDF/A-1 (object metadata was only checked for well-formedness there).
Expected: --pdfa 1b conversion succeeds and the page /Metadata is removed. Ordinary page metadata (a few properties) is kept.
`output.pdf` - produced by the branch CLI (`--pdfa 1b`) from `page-xmp-nodes.pdf`.
