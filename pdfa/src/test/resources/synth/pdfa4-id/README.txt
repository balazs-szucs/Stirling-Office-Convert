FD541 synth trio: PDF/A-4 file identifier (/ID in the trailer)
================================================================

input.pdf
  A one-page PDF 1.4 file (RawPdf Helvetica page) whose trailer carries
  /ID[<><>] - an array of two empty byte strings. Converting it to
  PDF/A-4 used to preserve that empty ID verbatim, and veraPDF failed the
  result with ISO 19005-4 clause 6.1.3 test 1 ("Missing or empty ID in
  the document trailer"; the rule is lastID != null && lastID.length() > 0
  over the concatenated ID strings).
  Generated from RawPdf.page(RawPdf.helvetica(), ...) with
  trailerExtra = "/ID[<><>]".

output.pdf
  Control conversion: the same page carrying a usable ID
  /ID[<0123456789ABCDEF0123456789ABCDEF><0123456789ABCDEF0123456789ABCDEF>]
  converted with --pdfa 4 by this converter. The ID is preserved verbatim
  (both elements equal to the control pair) and the file is PDF/A-4
  compliant.

Expected behaviour checked by PdfA4FileIdTest
  - --pdfa 4 on input.pdf: a fresh 16-byte ID pair (both elements equal,
    non-empty) is generated, the file is PDF/A-4 compliant, and the XMP
    carries pdfaid:part 4 and pdfaid:rev 2020 with no pdfaid:conformance.
  - --pdfa 4 on output.pdf: the existing usable ID is preserved verbatim.
  - An ID with only one empty element, and a missing ID, are likewise
    regenerated; differing permanent/changing identifiers are preserved.
    ISO 32000-2 clause 14.4 prescribes no length for the byte strings, so
    non-empty IDs of other lengths are also preserved.
