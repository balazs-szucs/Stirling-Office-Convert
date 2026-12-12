# Salvage keeps /Info, /ID and /Encrypt

`input.pdf` is a one-page PDF ("Hello PDF-world!") whose document catalog object
has been overwritten with NUL bytes (same length, so no offsets move) and whose
file has no usable xref section. Every page object is intact. A byte-scan
rebuild (`Salvage`) can therefore recover the page, but the trailer it used to
synthesise contained only `/Size` and `/Root`: the document information
(`/Info`, here Title `SALVAGETITLE`), the document identity (`/ID`), and - for
an encrypted file - the `/Encrypt` reference decryption needs were silently
dropped. An encrypted file in this state was either refused outright (any
`/Encrypt` substring, even page text, blocked the rebuild) or, when the
parser's own brute-force recovery ran without a security handler, read as
ciphertext and reported as an empty-but-successful conversion.

`output.pdf` is the same input passed through the fixed `--optimize`, which
repairs damaged PDFs on the way. It opens cleanly (`qpdf --check`: no errors),
shows the page text, and keeps Title `SALVAGETITLE` and the original `/ID`.

Regression tests: `SalvageTrailerTest` (unit) covers this fixture's shape plus
the encrypted variants (zeroed catalog recovered with password; stripped
trailer fails distinctly instead of returning empty text).

Background (GitHub issues describing the same failure shapes in other readers):

- CloudRaker/libpdf-core#16 - brute-force recovery loses `/Encrypt`, `/ID` and `/Info`
- LaurenzV/hayro#1818 - a damaged `/Catalog` object fails the whole load although every page is intact
- awslabs/ferret-scan#944 - a damaged document-level stream must not silently skip or empty a readable document
- Jalalidin/sullam#609 - damaged/encrypted failures should be told apart and said plainly
