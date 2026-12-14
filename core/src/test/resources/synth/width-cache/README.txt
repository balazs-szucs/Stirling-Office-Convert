Synthetic dense-text fixture for the font width caches (FD108).

input.pdf (generated with PDFBox, 3 pages):
- Page 1: Base14 Helvetica, 40 runs alternating sizes 8.5/10.5/12/18pt;
  every third run is a TJ array with kerning adjustments. The same two
  strings repeat across all runs.
- Page 2: Base14 Times-Roman and Courier alternating, same strings/sizes.
- Page 3: embedded Liberation Sans (Type0, Identity-H) with ToUnicode,
  same strings/sizes (subset-font control).

output.txt is the PdfToText extraction of input.pdf produced by the
pre-cache code (origin/main 386b68f87). The width caches must reproduce
it byte for byte: extraction and layout values are output-identical.
