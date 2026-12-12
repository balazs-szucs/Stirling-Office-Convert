# xref generation-number lies (trailer /Root and /Encrypt)

Synthesized by the xrefexpert generator (`scripts/gen.py`, ops
`trailer_root_gen_lie` / `enc_encrypt_ref_gen_lie` on an encrypted
3-page seed, empty user password). The only damage is one generation
number in the trailer: `/Root 1 9 R` (resp. `/Encrypt 11 9 R`) where
the xref holds generation 0. MuPDF and PDFium resolve the reference
by object number and read all three pages; PDFBox resolved the exact
(number, generation) key, missed, and the document failed to open
(salvage cannot scan encrypted bodies for a catalog).

| object | role |
|---|---|
| 1 | Catalog |
| 2 | Info (also 3..5 pages, 6..8 content streams, 9 font) |
| 11 | Encrypt dict |

Pages and text of the intact document (see `fixed-root-gen-lie.pdf`,
the same seed before the lie was applied, decrypted by qpdf):
page 1 `P1ALPHAone`, page 2 `P2BRAVOtwo`, page 3 `P3CHARLIEthree`.

Fix: `KeyedPdfParser` canonicalizes a requested (number, generation)
key to the generation the xref actually holds for that number when
the exact key is absent (`parseObjectDynamically` + `key()` fallback).
Covered in-code by `XrefGenFallbackTest` (encrypted variants cannot be
built by the byte-level `DamagedPdf` helper, so the test encrypts with
PDFBox and then lies about the generation).
