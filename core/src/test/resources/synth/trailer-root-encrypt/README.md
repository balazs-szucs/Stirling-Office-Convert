# trailer-root-encrypt

Minimal repro for an encrypted PDF whose trailer loses its `/Root` entry
(`/Root` renamed to `/RooX`) with the xref offset also broken, as in the
mutation-fuzz recipe where a duplicated object shifted every later offset.

- `input.pdf` - one-page PDF (empty user password, 128-bit encryption)
  drawing "Hello PDF-world!", with the trailer `/Root` renamed and
  `startxref` zeroed. Open it in any viewer: the page shows the text.
- `out.txt` - MuPDF text extraction (`mutool draw -F txt`, page 1):
  "Hello PDF-world!".

Before the fix, PDFBox rebuilt the trailer by scanning for the catalog and
dropped `/Encrypt` and `/ID` in the process (its brute-force trailer search
only copies the encryption entries when it finds a usable `/Root`), so the
encrypted content stream came back as ciphertext and the converted text was
empty. The loader now rebuilds the trailer from the scanned objects while
carrying the original `/Encrypt` and `/ID` entries over, gated to the case
where the parsed trailer lost its encryption.

Found by PDF mutation fuzzing (seed corpus PDF: `/Root` rename + unbalanced
dictionary + object duplication gave empty converter output while MuPDF
recovered the full text). Regression test:
`DamagedPdfLoadingTest.aTrailerWithoutRootKeepsItsEncryption`.
