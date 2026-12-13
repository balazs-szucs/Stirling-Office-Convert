Synthetic /PieceInfo application-data fixture for FD545 (pieceinfo-out).

input.pdf (2 pages, hand-written raw PDF, see gen in the FD545 report) carries
the kind of application data Illustrator and similar producers leave behind:

- catalog:  /PieceInfo << /Editor << /LastModified (D:20260103000000Z)
                        /Desk (Proofing) >> >>
- page 1:   /PieceInfo << /Illustrator 5 0 R
                        /CustomApp << /LastModified (D:20260102030405Z)
                                      /Region (EU) /Private (app-secret) >> >>
  object 5 is the Illustrator dict (indirect, as in real Illustrator files):
                        << /LastModified (D:20251213120000Z) /Private 6 0 R >>
- page 2:   /PieceInfo << /Illustrator << /LastModified (D:20251214090000Z)
                                      /Private (page-two-blob) >>
                        /InDesign << /LastModified (D:20260101000000Z) >> >>

Each page shows one visible line ("PieceInfo probe page one/two") so the
converters have body text. Document info: Title "PieceInfo Probe",
Author "FD545".

Expected conversion behaviour (PieceInfoOutTest):

- DOCX: every named scalar PieceInfo entry becomes a docProps/custom.xml
  custom property named PieceInfo.<App>.<Entry>, aggregated over the pages/
  catalog it appears on (repeated values joined with ", "), plus
  PieceInfo.<App>.Pages for page-level apps. output.txt lists those
  properties exactly (name=value per line, compared as a map).
  The /Private entries are arbitrary application data with no office
  counterpart: they are left out with a warning, and the conversion is
  reported partial. Core properties (title/author) are unaffected.
- EPUB: there is no custom-properties part, so PieceInfo is left out
  entirely — with the warning, not silently.
- A PDF without /PieceInfo gets no custom.xml part and no warning.
